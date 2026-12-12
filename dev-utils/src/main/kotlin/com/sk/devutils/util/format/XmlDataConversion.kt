package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.UtilityRequest
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException
import javax.xml.XMLConstants
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamWriter
import org.w3c.dom.Element
import org.w3c.dom.Node
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory

internal object XmlDataConversion {
    private const val NS = "http://www.w3.org/2005/xpath-functions"
    private const val MAX_BYTES = 1024 * 1024
    private const val MAX_DEPTH = 64
    private const val MAX_VALUES = 5000
    private val nodes = JsonNodeFactory.instance
    private val numberPattern = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    fun convert(direction: JsonYamlTool.Direction, indent: Int, request: UtilityRequest): String {
        require(request.input.size <= MAX_BYTES) { text("error.size") }
        val input = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.encoding"), failure)
        }
        checkCancelled(request)
        val conventional = request.options[JsonYamlTool.XML_MAPPING] == JsonYamlTool.CONVENTIONAL_XML
        val root = when (direction) {
            JsonYamlTool.Direction.JSON_TO_XML -> JsonYamlDocuments.readJsonExact(input)
            JsonYamlTool.Direction.YAML_TO_XML -> {
                val documents = JsonYamlDocuments.readYamlExact(input, request.cancellation)
                require(documents.size == 1) { text("error.yamlDocuments") }
                documents.single()
            }
            JsonYamlTool.Direction.TOML_TO_XML -> JsonYamlDocuments.readJsonExact(
                TomlConversion.convert(input, JsonYamlTool.Direction.TOML_TO_JSON, 0, request.cancellation)
            )
            JsonYamlTool.Direction.XML_TO_JSON, JsonYamlTool.Direction.XML_TO_YAML, JsonYamlTool.Direction.XML_TO_TOML ->
                if (conventional) ConventionalXmlMapping.fromXml(input, request) else fromXml(input, request)
            else -> throw IllegalArgumentException(text("error.direction"))
        }
        checkCancelled(request)
        return when (direction) {
            JsonYamlTool.Direction.JSON_TO_XML, JsonYamlTool.Direction.YAML_TO_XML, JsonYamlTool.Direction.TOML_TO_XML ->
                if (conventional) ConventionalXmlMapping.toXml(root, request) else toXml(root, request)
            JsonYamlTool.Direction.XML_TO_JSON -> JsonYamlDocuments.writeJson(root, indent)
            JsonYamlTool.Direction.XML_TO_YAML -> JsonYamlDocuments.writeYaml(listOf(root), false, request.cancellation)
            JsonYamlTool.Direction.XML_TO_TOML -> TomlConversion.convert(
                JsonYamlDocuments.writeJson(root, 0), JsonYamlTool.Direction.JSON_TO_TOML, indent, request.cancellation
            )
        }.also {
            require(it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { text("error.outputSize") }
            val encoded = try {
                request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(it))
            } catch (failure: CharacterCodingException) {
                throw IllegalArgumentException(text("error.outputEncoding"), failure)
            }
            require(encoded.remaining() <= MAX_BYTES) { text("error.outputSize") }
            checkCancelled(request)
        }
    }

    private fun toXml(root: JsonNode, request: UtilityRequest): String {
        val output = StringWriter()
        val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(output)
        writer.writeStartDocument(request.charset.name(), "1.0")
        writeNode(writer, root, null, 0, intArrayOf(0), request)
        writer.writeCharacters("\n")
        writer.writeEndDocument()
        writer.flush()
        val result = output.toString()
        val bytes = result.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { text("error.outputSize") }
        val restored = fromXml(result, request.copy(input = bytes, charset = Charsets.UTF_8))
        require(root == restored) { text("error.roundTrip") }
        return result
    }

    private fun writeNode(
        writer: XMLStreamWriter, value: JsonNode, key: String?, depth: Int, count: IntArray, request: UtilityRequest
    ) {
        budget(depth, count, request)
        val tag = when {
            value.isObject -> "map"
            value.isArray -> "array"
            value.isString -> "string"
            value.isNumber -> "number"
            value.isBoolean -> "boolean"
            value.isNull -> "null"
            else -> throw IllegalArgumentException(text("error.value"))
        }
        writer.writeStartElement("", tag, NS)
        if (depth == 0) writer.writeDefaultNamespace(NS)
        if (key != null) {
            checkUnicode(key)
            val escaped = needsXmlEscape(key) || key.any { it == '\t' || it == '\n' || it == '\r' }
            writer.writeAttribute("key", if (escaped) jsonEscape(key) else key)
            if (escaped) writer.writeAttribute("escaped-key", "true")
        }
        val string = if (tag == "string") value.stringValue() else null
        if (string != null) {
            checkUnicode(string)
            if (needsXmlEscape(string)) writer.writeAttribute("escaped", "true")
        }
        when (tag) {
            "map" -> value.properties().forEach { (name, child) -> writeNode(writer, child, name, depth + 1, count, request) }
            "array" -> value.forEach { writeNode(writer, it, null, depth + 1, count, request) }
            "string" -> {
                val valueText = requireNotNull(string)
                writeString(writer, if (needsXmlEscape(valueText)) jsonEscape(valueText) else valueText)
            }
            "number" -> {
                val number = value.toString()
                require(numberPattern.matches(number)) { text("error.number") }
                writer.writeCharacters(number)
            }
            "boolean" -> writer.writeCharacters(value.booleanValue().toString())
        }
        writer.writeEndElement()
    }

    private fun writeString(writer: XMLStreamWriter, value: String) {
        checkCharacters(value)
        val segments = value.split('\r')
        segments.forEachIndexed { index, segment ->
            if (index > 0) writer.writeEntityRef("#xD")
            writer.writeCharacters(segment)
        }
    }

    private fun fromXml(input: String, request: UtilityRequest): JsonNode {
        val document = XmlXPathTool.parseDataDocument(input, request)
        return readNode(document.documentElement, false, 0, intArrayOf(0), request)
    }

    private fun readNode(element: Element, keyed: Boolean, depth: Int, count: IntArray, request: UtilityRequest): JsonNode {
        budget(depth, count, request)
        require(element.namespaceURI == NS) { text("error.mapping") }
        val keyPresent = element.hasAttribute("key")
        require(keyPresent == keyed) { text("error.mapping") }
        val escapedKey = escapedAttribute(element, "escaped-key", keyed)
        val escaped = escapedAttribute(element, "escaped", element.localName == "string")
        if (keyPresent) {
            if (escapedKey) checkUnicode(jsonUnescape(element.getAttribute("key")))
            else checkKey(element.getAttribute("key"))
        }
        for (index in 0 until element.attributes.length) {
            val attr = element.attributes.item(index)
            if (attr.namespaceURI == XMLConstants.XMLNS_ATTRIBUTE_NS_URI) continue
            require(attr.namespaceURI.isNullOrEmpty() &&
                ((attr.nodeName == "key" && keyed) || (attr.nodeName == "escaped-key" && keyed) ||
                    (attr.nodeName == "escaped" && element.localName == "string"))) { text("error.mapping") }
        }
        val childElements = mutableListOf<Element>()
        val content = StringBuilder()
        var child = element.firstChild
        while (child != null) {
            when (child.nodeType) {
                Node.ELEMENT_NODE -> childElements += child as Element
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> content.append(child.nodeValue)
                Node.COMMENT_NODE -> Unit
                else -> throw IllegalArgumentException(text("error.mapping"))
            }
            child = child.nextSibling
        }
        return when (element.localName) {
            "map" -> {
                require(xmlWhitespace(content)) { text("error.mapping") }
                nodes.objectNode().also { obj ->
                    childElements.forEach {
                        val value = readNode(it, true, depth + 1, count, request)
                        val key = if (escapedAttribute(it, "escaped-key", true)) jsonUnescape(it.getAttribute("key")) else it.getAttribute("key")
                        require(!obj.has(key)) { text("error.duplicate") }
                        obj.set(key, value)
                    }
                }
            }
            "array" -> {
                require(xmlWhitespace(content)) { text("error.mapping") }
                nodes.arrayNode().also { array ->
                    childElements.forEach { array.add(readNode(it, false, depth + 1, count, request)) }
                }
            }
            "string" -> {
                require(childElements.isEmpty()) { text("error.mapping") }
                val value = if (escaped) jsonUnescape(content.toString()) else content.toString()
                if (escaped) checkUnicode(value) else checkCharacters(value)
                nodes.stringNode(value)
            }
            "number" -> {
                require(childElements.isEmpty()) { text("error.mapping") }
                val number = content.toString().trim(::isXmlWhitespace)
                require(numberPattern.matches(number)) { text("error.number") }
                JsonYamlDocuments.readJsonExact(number).also { require(it.isNumber) { text("error.number") } }
            }
            "boolean" -> {
                require(childElements.isEmpty()) { text("error.mapping") }
                val value = content.toString().trim(::isXmlWhitespace)
                require(value == "true" || value == "false") { text("error.mapping") }
                nodes.booleanNode(value == "true")
            }
            "null" -> {
                require(childElements.isEmpty() && content.isEmpty()) { text("error.mapping") }
                nodes.nullNode()
            }
            else -> throw IllegalArgumentException(text("error.mapping"))
        }
    }

    private fun checkKey(value: String) {
        checkCharacters(value)
        require(value.none { it == '\t' || it == '\n' || it == '\r' }) { text("error.key") }
    }

    private fun escapedAttribute(element: Element, name: String, allowed: Boolean): Boolean {
        if (!element.hasAttribute(name)) return false
        require(allowed) { text("error.mapping") }
        return when (element.getAttribute(name).trim(::isXmlWhitespace)) {
            "true", "1" -> true
            "false", "0" -> false
            else -> throw IllegalArgumentException(text("error.mapping"))
        }
    }

    private fun jsonEscape(value: String): String {
        val json = JsonYamlDocuments.writeJson(nodes.stringNode(value), 0)
        return buildString {
            for (character in json.substring(1, json.length - 1)) {
                if (character == '\uFFFE' || character == '\uFFFF') {
                    append("\\u")
                    append(character.code.toString(16).padStart(4, '0'))
                } else append(character)
            }
        }
    }

    private fun jsonUnescape(value: String): String {
        val json = buildString {
            append('"')
            var index = 0
            while (index < value.length) {
                val character = value[index++]
                when {
                    character == '\\' -> {
                        require(index < value.length) { text("error.mapping") }
                        append(character)
                        append(value[index++])
                    }
                    character == '"' -> append("\\\"")
                    character.code < 0x20 -> {
                        append("\\u")
                        append(character.code.toString(16).padStart(4, '0'))
                    }
                    else -> append(character)
                }
            }
            append('"')
        }
        val parsed = JsonYamlDocuments.readJsonExact(json)
        require(parsed.isString) { text("error.mapping") }
        return parsed.stringValue()
    }

    private fun needsXmlEscape(value: String): Boolean =
        value.any { it.code < 0x20 && it != '\t' && it != '\n' && it != '\r' || it == '\uFFFE' || it == '\uFFFF' }

    private fun checkUnicode(value: String) {
        var index = 0
        while (index < value.length) {
            val character = value[index++]
            if (character.isHighSurrogate()) {
                require(index < value.length && value[index++].isLowSurrogate()) { text("error.character") }
            } else require(!character.isLowSurrogate()) { text("error.character") }
        }
    }

    private fun checkCharacters(value: String) {
        var index = 0
        while (index < value.length) {
            val code = value.codePointAt(index)
            require(code == 9 || code == 10 || code == 13 || code in 0x20..0xD7FF ||
                code in 0xE000..0xFFFD || code in 0x10000..0x10FFFF) { text("error.character") }
            index += Character.charCount(code)
        }
    }

    private fun budget(depth: Int, count: IntArray, request: UtilityRequest) {
        checkCancelled(request)
        require(depth <= MAX_DEPTH && ++count[0] <= MAX_VALUES) { text("error.complexity") }
    }

    private fun xmlWhitespace(value: CharSequence): Boolean =
        value.all(::isXmlWhitespace)

    private fun isXmlWhitespace(character: Char): Boolean =
        character == ' ' || character == '\t' || character == '\r' || character == '\n'

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException("XML conversion cancelled")
    }

    private fun text(key: String) = Messages.text("utility.json-yaml.xml.$key")
}
