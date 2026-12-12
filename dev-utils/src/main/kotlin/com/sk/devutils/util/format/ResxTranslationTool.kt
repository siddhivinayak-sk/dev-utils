package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import javax.xml.XMLConstants
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Element
import org.w3c.dom.Node
import tools.jackson.databind.json.JsonMapper

class ResxTranslationTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID, displayName = text("name"), category = UtilityCategory.FORMATTING,
        summary = text("summary"), inputKind = InputKind.DUAL_TEXT,
        options = listOf(UtilityOption.Choice(ACTION, text("option.action"), listOf(EXTRACT, APPLY), EXTRACT)),
        syntaxStyle = SyntaxStyle.XML, isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID), secondaryInputOptional = true, autoRunSupported = false,
        keywords = listOf("resx", "resource translation", "localization", "localisation", "translation map"),
        examples = listOf(
            UtilityExample("apply", "utility.resx-translation.example.apply.title", SAMPLE,
                """{"Greeting":"Bonjour, {0} !"}""", mapOf(ACTION to APPLY))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: EXTRACT
        if (action !in listOf(EXTRACT, APPLY)) {
            return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), listOf(EXTRACT, APPLY), null))
        }
        if (request.input.isEmpty()) return listOf(finding("error.input"))
        if (request.input.size > MAX_INPUT || (request.secondaryInput?.size ?: 0) > MAX_INPUT) {
            return listOf(finding("error.size"))
        }
        if (action == APPLY && (request.secondaryInput == null || request.secondaryInput.isEmpty())) {
            return listOf(finding("error.translations"))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        BoundedJsonDocument.checkCancelled(request)
        val document = XmlXPathTool.parseDataDocument(decode(request.input, request), request)
        val root = document.documentElement
        require(root.namespaceURI.isNullOrEmpty() && root.localName == "root") { text("error.root") }
        val entries = linkedMapOf<String, Element?>()
        var child = root.firstChild
        while (child != null) {
            BoundedJsonDocument.checkCancelled(request)
            if (child is Element && child.namespaceURI.isNullOrEmpty() && child.localName == "data") {
                val name = child.getAttribute("name")
                require(name.isNotEmpty() && !entries.containsKey(name)) { text("error.name") }
                entries[name] = if (child.hasAttribute("type") || child.hasAttribute("mimetype")) null else valueElement(child)
            }
            child = child.nextSibling
        }
        val strings = entries.filterValues { it != null }.mapValues { it.value!!.textContent }
        val skipped = entries.size - strings.size
        val action = request.options[ACTION] ?: EXTRACT
        val output: String
        val syntax: SyntaxStyle
        val extension: String
        val mediaType: String
        var changed = 0
        val placeholderWarnings = mutableListOf<String>()
        var placeholderMismatches = 0
        if (action == EXTRACT) {
            output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(strings)
            syntax = SyntaxStyle.JSON
            extension = "json"
            mediaType = "application/json"
        } else {
            val secondary = requireNotNull(request.secondaryInput)
            val translations = translations(decode(secondary, request), request.copy(input = secondary))
            for ((key, value) in translations) {
                BoundedJsonDocument.checkCancelled(request)
                val element = entries[key] ?: throw IllegalArgumentException(text("error.target", key))
                require(xmlCharacters(value)) { text("error.character", key) }
                if (compositeIndexes(element.textContent) != compositeIndexes(value)) {
                    placeholderMismatches++
                    if (placeholderWarnings.size < MAX_PLACEHOLDER_WARNINGS) {
                        val display = if (key.length > 100) key.take(100) + "..." else key
                        placeholderWarnings += text("warning.placeholder", mapper.writeValueAsString(display))
                    }
                }
                element.textContent = value
                (element.parentNode as Element).setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve")
                changed++
            }
            val writer = StringWriter()
            val factory = TransformerFactory.newDefaultInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
                setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "")
            }
            factory.newTransformer().apply {
                setOutputProperty(OutputKeys.ENCODING, request.charset.name())
                setOutputProperty(OutputKeys.INDENT, "no")
            }.transform(DOMSource(document), StreamResult(writer))
            output = writer.toString()
            syntax = SyntaxStyle.XML
            extension = "resx"
            mediaType = "application/xml"
        }
        val encoded = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(output))
        require(encoded.remaining() <= MAX_OUTPUT) { text("error.output") }
        BoundedJsonDocument.checkCancelled(request)
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        val details = mapOf("action" to action, "strings" to strings.size.toString(),
            "changed" to changed.toString(), "skippedTyped" to skipped.toString())
        val warnings = if (action == APPLY) {
            listOf(text("warning.review"), text("warning.xml")) + placeholderWarnings +
                if (placeholderMismatches > placeholderWarnings.size) {
                    listOf(text("warning.placeholderMore", (placeholderMismatches - placeholderWarnings.size).toString()))
                } else emptyList()
        } else listOf(text("warning.manual"))
        return UtilityResult(bytes, syntax, details, warnings, null, fileExtension = extension, mediaType = mediaType)
    }

    override fun supportsStreaming(): Boolean = false

    private fun valueElement(data: Element): Element {
        val values = mutableListOf<Element>()
        var child = data.firstChild
        while (child != null) {
            if (child is Element && child.namespaceURI.isNullOrEmpty() && child.localName == "value") values += child
            child = child.nextSibling
        }
        require(values.size == 1) { text("error.value", data.getAttribute("name")) }
        val value = values.single()
        var part = value.firstChild
        while (part != null) {
            require(part.nodeType == Node.TEXT_NODE || part.nodeType == Node.CDATA_SECTION_NODE) {
                text("error.value", data.getAttribute("name"))
            }
            part = part.nextSibling
        }
        return value
    }

    private fun translations(input: String, request: UtilityRequest): Map<String, String> {
        val node = try {
            BoundedJsonDocument.parse(input.removePrefix("\uFEFF"), request)
        } catch (failure: BoundedJsonDocument.Failure) {
            throw IllegalArgumentException(failure.message, failure)
        }
        require(node.isObject && node.size() > 0) { text("error.translations") }
        return node.properties().associate { (key, value) ->
            require(value.isString) { text("error.translationValue", key) }
            key to value.stringValue()
        }
    }

    private fun decode(bytes: ByteArray, request: UtilityRequest): String =
        request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()

    private fun xmlCharacters(value: String): Boolean = value.codePoints().allMatch {
        it == 0x9 || it == 0xA || it == 0xD || it in 0x20..0xD7FF ||
            it in 0xE000..0xFFFD || it in 0x10000..0x10FFFF
    }

    private fun compositeIndexes(value: String): Set<String> {
        val indexes = mutableSetOf<String>()
        var i = 0
        while (i < value.length) {
            val char = value[i]
            if ((char == '{' || char == '}') && i + 1 < value.length && value[i + 1] == char) {
                i += 2
                continue
            }
            if (char != '{') {
                i++
                continue
            }
            var end = i + 1
            val start = end
            while (end < value.length && value[end] in '0'..'9') end++
            if (end == start) {
                i++
                continue
            }
            val index = value.substring(start, end).trimStart('0').ifEmpty { "0" }
            while (end < value.length && value[end] == ' ') end++
            if (end < value.length && value[end] == ',') {
                end++
                while (end < value.length && value[end] == ' ') end++
                if (end < value.length && value[end] == '-') end++
                val widthStart = end
                while (end < value.length && value[end] in '0'..'9') end++
                if (end == widthStart) {
                    i++
                    continue
                }
                while (end < value.length && value[end] == ' ') end++
            }
            if (end < value.length && value[end] == ':') {
                end++
                while (end < value.length && value[end] != '{' && value[end] != '}') end++
            }
            if (end < value.length && value[end] == '}') {
                indexes += index
                i = end + 1
            } else {
                i++
            }
        }
        return indexes
    }

    private fun finding(key: String) = UtilityFinding(null, text(key), emptyList(), null)

    companion object {
        const val ID = "resx-translation"
        private const val ACTION = "action"
        private const val EXTRACT = "EXTRACT"
        private const val APPLY = "APPLY"
        private const val MAX_INPUT = 1024 * 1024
        private const val MAX_OUTPUT = 4 * 1024 * 1024
        private const val MAX_PLACEHOLDER_WARNINGS = 10
        private const val SAMPLE = """<?xml version="1.0" encoding="UTF-8"?>
<root>
  <resheader name="resmimetype"><value>text/microsoft-resx</value></resheader>
  <resheader name="version"><value>2.0</value></resheader>
  <resheader name="reader"><value>System.Resources.ResXResourceReader, System.Windows.Forms, Version=4.0.0.0, Culture=neutral, PublicKeyToken=b77a5c561934e089</value></resheader>
  <resheader name="writer"><value>System.Resources.ResXResourceWriter, System.Windows.Forms, Version=4.0.0.0, Culture=neutral, PublicKeyToken=b77a5c561934e089</value></resheader>
  <data name="Greeting" xml:space="preserve"><value>Hello, {0}!</value><comment>Welcome message</comment></data>
</root>"""
        private val mapper = JsonMapper()
        private fun text(key: String, vararg args: String) = Messages.text("utility.$ID.$key", *args)
    }
}
