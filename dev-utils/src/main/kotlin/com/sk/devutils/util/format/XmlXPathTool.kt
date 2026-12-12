package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.StringReader
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.namespace.NamespaceContext
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathConstants
import javax.xml.xpath.XPathExpression
import javax.xml.xpath.XPathExpressionException
import javax.xml.xpath.XPathFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import tools.jackson.databind.json.JsonMapper

internal object XmlXPathTool {
    private const val MAX_INPUT_BYTES = 1024 * 1024
    private const val MAX_DOCUMENT_NODES = 10_000
    internal const val MAX_RESULTS = 200
    private const val MAX_VALUE_CHARS = 1024
    private const val MAX_EXPRESSION_CHARS = 2048
    private val prefixPattern = Regex("[A-Za-z_][A-Za-z0-9._-]*")
    private val mapper = JsonMapper()

    fun validate(text: String, mode: String, request: UtilityRequest): List<UtilityFinding> =
        try {
            val prepared = prepare(text, mode, request)
            if (mode == XmlFormatterTool.MODE_XSD) XmlSchemaGenerator.generate(prepared.document, request)
            emptyList()
        } catch (failure: PathFailure) {
            listOf(UtilityFinding(failure.option, failure.message.orEmpty(), emptyList(), failure.position))
        } catch (failure: XmlSchemaGenerator.Invalid) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
        }

    fun run(text: String, mode: String, request: UtilityRequest): UtilityResult =
        try {
            val prepared = prepare(text, mode, request)
            when (mode) {
                XmlFormatterTool.MODE_PATHS -> paths(prepared.document, request)
                XmlFormatterTool.MODE_XSD -> XmlSchemaGenerator.generate(prepared.document, request)
                else -> evaluate(prepared.document, checkNotNull(prepared.expression), request)
            }
        } catch (failure: PathFailure) {
            throw IllegalArgumentException(failure.message, failure)
        }

    fun parseDataDocument(text: String, request: UtilityRequest): Document =
        try {
            prepare(text, XmlFormatterTool.MODE_PATHS, request).document
        } catch (failure: PathFailure) {
            throw IllegalArgumentException(failure.message, failure)
        }

    private fun prepare(text: String, mode: String, request: UtilityRequest): Prepared {
        checkCancelled(request)
        if (request.input.size > MAX_INPUT_BYTES) fail(null, "xpath.error.size")
        val expression = if (mode == XmlFormatterTool.MODE_XPATH) compile(request) else null
        val document = parse(text)
        checkDocumentSize(document, request)
        checkCancelled(request)
        return Prepared(document, expression)
    }

    private fun checkDocumentSize(document: Document, request: UtilityRequest) {
        var current: Node? = document
        var count = 0
        while (current != null) {
            checkCancelled(request)
            count += 1 + (current.attributes?.length ?: 0)
            if (count > MAX_DOCUMENT_NODES) fail(null, "xpath.error.nodes")
            if (current.firstChild != null) {
                current = current.firstChild
            } else {
                while (current != null && current !== document && current.nextSibling == null) current = current.parentNode
                current = if (current === document) null else current?.nextSibling
            }
        }
    }

    private fun parse(text: String): Document {
        val factory = DocumentBuilderFactory.newDefaultInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", "128")
        }
        val builder = factory.newDocumentBuilder().apply {
            setErrorHandler(object : ErrorHandler {
                override fun warning(exception: SAXParseException): Nothing = throw exception
                override fun error(exception: SAXParseException): Nothing = throw exception
                override fun fatalError(exception: SAXParseException): Nothing = throw exception
            })
        }
        return try {
            builder.parse(InputSource(StringReader(text.removePrefix("\uFEFF"))))
        } catch (failure: SAXParseException) {
            val position = if (failure.lineNumber > 0) TextPosition(failure.lineNumber, failure.columnNumber.coerceAtLeast(1)) else null
            throw PathFailure(null, failure.message ?: text("xpath.error.xml"), position, failure)
        } catch (failure: SAXException) {
            throw PathFailure(null, failure.message ?: text("xpath.error.xml"), null, failure)
        }
    }

    private fun compile(request: UtilityRequest): XPathExpression {
        val expression = request.options[XmlFormatterTool.OPTION_XPATH] ?: "//*"
        if (expression.isBlank() || expression.length > MAX_EXPRESSION_CHARS) {
            fail(XmlFormatterTool.OPTION_XPATH, "xpath.error.expression")
        }
        val namespaces = namespaces(request.options[XmlFormatterTool.OPTION_NAMESPACES].orEmpty())
        val factory = XPathFactory.newDefaultInstance().apply { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        val xpath = factory.newXPath().apply { namespaceContext = Prefixes(namespaces) }
        return try {
            xpath.compile(expression)
        } catch (failure: XPathExpressionException) {
            throw PathFailure(XmlFormatterTool.OPTION_XPATH, text("xpath.error.compile", failure.message.orEmpty()), null, failure)
        }
    }

    private fun namespaces(input: String): Map<String, String> {
        val values = linkedMapOf("xml" to XMLConstants.XML_NS_URI)
        for (line in input.lineSequence()) {
            if (line.isBlank()) continue
            val index = line.indexOf('=')
            if (index < 1) fail(XmlFormatterTool.OPTION_NAMESPACES, "xpath.error.namespaces")
            val prefix = line.substring(0, index).trim()
            val uri = line.substring(index + 1).trim()
            if (!prefixPattern.matches(prefix) || prefix == "xmlns" || uri.isEmpty() || values.containsKey(prefix)) {
                fail(XmlFormatterTool.OPTION_NAMESPACES, "xpath.error.namespaces")
            }
            values[prefix] = uri
        }
        return values
    }

    private fun evaluate(document: Document, expression: XPathExpression, request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val type = request.options[XmlFormatterTool.OPTION_XPATH_RESULT]?.trim()?.uppercase(Locale.ROOT) ?: "NODES"
        val warnings = mutableListOf<String>()
        val result: Any = try {
            when (type) {
                "NODES" -> {
                    val nodes = expression.evaluate(document, XPathConstants.NODESET) as NodeList
                    if (nodes.length > MAX_RESULTS) warnings += text("xpath.warning.nodes", MAX_RESULTS.toString(), nodes.length.toString())
                    val rows = (0 until minOf(nodes.length, MAX_RESULTS)).map { index ->
                        checkCancelled(request)
                        val node = nodes.item(index)
                        val value = if (node is Document) node.documentElement.textContent.orEmpty() else node.textContent.orEmpty()
                        if (value.length > MAX_VALUE_CHARS && warnings.none { it == text("xpath.warning.values") }) {
                            warnings += text("xpath.warning.values")
                        }
                        linkedMapOf<String, Any>(
                            "type" to nodeType(node),
                            "name" to node.nodeName,
                            "value" to limitedValue(value),
                            "valueTruncated" to (value.length > MAX_VALUE_CHARS)
                        ).apply { if (node is Element) put("path", elementPath(node, request)) }
                    }
                    mapOf("total" to nodes.length, "nodes" to rows)
                }
                "STRING" -> {
                    val value = expression.evaluate(document, XPathConstants.STRING) as String
                    if (value.length > MAX_VALUE_CHARS) warnings += text("xpath.warning.values")
                    mapOf("value" to limitedValue(value), "valueTruncated" to (value.length > MAX_VALUE_CHARS))
                }
                "NUMBER" -> {
                    val value = expression.evaluate(document, XPathConstants.NUMBER) as Double
                    mapOf("value" to if (value.isFinite()) value else value.toString())
                }
                "BOOLEAN" -> mapOf("value" to (expression.evaluate(document, XPathConstants.BOOLEAN) as Boolean))
                else -> fail(XmlFormatterTool.OPTION_XPATH_RESULT, "xpath.error.expression")
            }
        } catch (failure: XPathExpressionException) {
            throw PathFailure(XmlFormatterTool.OPTION_XPATH, text("xpath.error.evaluate", failure.message.orEmpty()), null, failure)
        }
        return result(type, result, warnings, request)
    }

    private fun paths(document: Document, request: UtilityRequest): UtilityResult {
        val pending = ArrayDeque<Element>()
        pending.add(document.documentElement)
        val paths = mutableListOf<String>()
        while (pending.isNotEmpty() && paths.size < MAX_RESULTS) {
            checkCancelled(request)
            val element = pending.removeLast()
            paths += elementPath(element, request)
            var child = element.lastChild
            while (child != null) {
                if (child is Element) pending.add(child)
                child = child.previousSibling
            }
        }
        val warnings = if (pending.isNotEmpty()) listOf(text("xpath.warning.paths", MAX_RESULTS.toString())) else emptyList()
        return result("PATHS", mapOf("paths" to paths, "truncated" to pending.isNotEmpty()), warnings, request)
    }

    private fun elementPath(element: Element, request: UtilityRequest): String {
        val segments = ArrayDeque<String>()
        var current: Element? = element
        var length = 0
        while (current != null) {
            checkCancelled(request)
            var position = 1
            var sibling = current.previousSibling
            while (sibling != null) {
                checkCancelled(request)
                if (sibling is Element && sibling.localName == current.localName && sibling.namespaceURI == current.namespaceURI) position++
                sibling = sibling.previousSibling
            }
            val namespace = current.namespaceURI.orEmpty()
            if (current.localName.length > MAX_EXPRESSION_CHARS || namespace.length > MAX_EXPRESSION_CHARS) {
                fail(null, "xpath.error.pathLength")
            }
            val local = literal(current.localName)
            val uri = literal(namespace)
            val segment = "*[local-name()=$local and namespace-uri()=$uri][$position]"
            length += segment.length + 1
            if (length > MAX_EXPRESSION_CHARS) fail(null, "xpath.error.pathLength")
            segments.addFirst(segment)
            current = current.parentNode as? Element
        }
        return "/" + segments.joinToString("/")
    }

    private fun literal(value: String): String = when {
        '\'' !in value -> "'$value'"
        '"' !in value -> "\"$value\""
        else -> "concat(" + value.split("'").joinToString(",\"'\",") { "'$it'" } + ")"
    }

    private fun limitedValue(value: String): String {
        if (value.length <= MAX_VALUE_CHARS) return value
        val boundary = if (Character.isHighSurrogate(value[MAX_VALUE_CHARS - 1]) &&
            Character.isLowSurrogate(value[MAX_VALUE_CHARS])) MAX_VALUE_CHARS - 1 else MAX_VALUE_CHARS
        return value.substring(0, boundary)
    }

    private fun nodeType(node: Node): String = when (node.nodeType) {
        Node.ELEMENT_NODE -> "element"
        Node.ATTRIBUTE_NODE -> "attribute"
        Node.TEXT_NODE -> "text"
        Node.COMMENT_NODE -> "comment"
        Node.PROCESSING_INSTRUCTION_NODE -> "processing-instruction"
        Node.DOCUMENT_NODE -> "document"
        else -> "node"
    }

    private fun result(type: String, value: Any, warnings: List<String>, request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
            mapOf("resultType" to type, "result" to value, "warnings" to warnings)
        )
        val encoded = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return UtilityResult(bytes, SyntaxStyle.JSON, mapOf("mode" to type), warnings,
            PreviewModel.KeyValueTable(listOf(text("xpath.row.resultType") to type)))
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw XmlFormatterCancelled()
    }

    private fun fail(option: String?, key: String): Nothing = throw PathFailure(option, text(key), null, null)

    private fun text(key: String, vararg args: String): String = Messages.text("utility.xml-format.$key", *args)

    private data class Prepared(val document: Document, val expression: XPathExpression?)

    private class PathFailure(val option: String?, message: String, val position: TextPosition?, cause: Throwable?) :
        Exception(message, cause)

    private class Prefixes(private val values: Map<String, String>) : NamespaceContext {
        override fun getNamespaceURI(prefix: String): String = when (prefix) {
            "xmlns" -> XMLConstants.XMLNS_ATTRIBUTE_NS_URI
            else -> values[prefix] ?: XMLConstants.NULL_NS_URI
        }

        override fun getPrefix(namespaceURI: String): String? = values.entries.firstOrNull { it.value == namespaceURI }?.key

        override fun getPrefixes(namespaceURI: String): MutableIterator<String> =
            values.entries.filter { it.value == namespaceURI }.map { it.key }.toMutableList().iterator()
    }
}
