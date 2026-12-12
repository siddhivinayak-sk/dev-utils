package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.UtilityRequest
import java.io.StringWriter
import java.util.concurrent.CancellationException
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamWriter
import org.w3c.dom.Element
import org.w3c.dom.Node
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory

internal object ConventionalXmlMapping {
    private const val MAX_DEPTH = 64
    private const val MAX_VALUES = 5000
    private const val MAX_OUTPUT = 1024 * 1024
    private val nodes = JsonNodeFactory.instance

    fun fromXml(input: String, request: UtilityRequest): JsonNode {
        val document = XmlXPathTool.parseDataDocument(input, request)
        val count = intArrayOf(0)
        val outside = nodes.arrayNode()
        var hasOutsideNodes = false
        val preserveComments = request.options[JsonYamlTool.PRESERVE_XML_COMMENTS] == "true"
        var top = document.firstChild
        while (top != null) {
            when (top.nodeType) {
                Node.PROCESSING_INSTRUCTION_NODE -> {
                    hasOutsideNodes = true
                    outside.add(readInstruction(top, 0, count, request))
                }
                Node.ELEMENT_NODE -> {
                    val root = top as Element
                    outside.add(nodes.objectNode().also { it.set(root.tagName, readElement(root, 0, count, request)) })
                }
                Node.COMMENT_NODE -> if (preserveComments) {
                    hasOutsideNodes = true
                    outside.add(readComment(top, 0, count, request))
                }
                else -> throw IllegalArgumentException(text("mapping"))
            }
            top = top.nextSibling
        }
        return if (hasOutsideNodes) nodes.objectNode().also { it.set("#document", outside) } else outside.get(0)
    }

    private fun readElement(element: Element, depth: Int, count: IntArray, request: UtilityRequest): JsonNode {
        budget(depth, count, request)
        val result = nodes.objectNode()
        for (index in 0 until element.attributes.length) {
            budget(depth, count, request)
            val attribute = element.attributes.item(index)
            result.put("@${attribute.nodeName}", attribute.nodeValue)
        }
        if (requiresOrderedContent(element, request)) {
            val ordered = nodes.arrayNode()
            var child = element.firstChild
            while (child != null) {
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        budget(depth + 1, count, request)
                        val name = if (child.nodeType == Node.CDATA_SECTION_NODE &&
                            request.options[JsonYamlTool.PRESERVE_XML_CDATA] == "true") "#cdata" else "#text"
                        ordered.add(nodes.objectNode().put(name, child.nodeValue))
                    }
                    Node.COMMENT_NODE -> if (request.options[JsonYamlTool.PRESERVE_XML_COMMENTS] == "true") {
                        ordered.add(readComment(child, depth + 1, count, request))
                    }
                    Node.PROCESSING_INSTRUCTION_NODE -> ordered.add(readInstruction(child, depth + 1, count, request))
                    Node.ELEMENT_NODE -> {
                        budget(depth + 1, count, request)
                        val elementChild = child as Element
                        ordered.add(nodes.objectNode().also {
                            it.set(elementChild.tagName, readElement(elementChild, depth + 1, count, request))
                        })
                    }
                    else -> throw IllegalArgumentException(text("mapping"))
                }
                child = child.nextSibling
            }
            result.set("#content", ordered)
            return result
        }
        val content = StringBuilder()
        var child = element.firstChild
        var previousName: String? = null
        val seen = mutableSetOf<String>()
        var hasElements = false
        while (child != null) {
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> content.append(child.nodeValue)
                Node.COMMENT_NODE -> Unit
                Node.ELEMENT_NODE -> {
                    hasElements = true
                    val elementChild = child as Element
                    val name = elementChild.tagName
                    val value = readElement(elementChild, depth + 1, count, request)
                    if (name == previousName) {
                        val existing = result.get(name)
                        if (existing.isArray) {
                            (existing as tools.jackson.databind.node.ArrayNode).add(value)
                        } else {
                            result.set(name, nodes.arrayNode().add(existing).add(value))
                        }
                    } else {
                        require(seen.add(name)) { text("mixed") }
                        result.set(name, value)
                        previousName = name
                    }
                }
                else -> throw IllegalArgumentException(text("mapping"))
            }
            child = child.nextSibling
        }
        if (hasElements) {
            require(content.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) { text("mixed") }
        } else if (element.attributes.length == 0) {
            return nodes.stringNode(content.toString())
        } else if (content.isNotEmpty()) {
            result.put("#text", content.toString())
        }
        return result
    }

    private fun requiresOrderedContent(element: Element, request: UtilityRequest): Boolean {
        var child = element.firstChild
        var previousName: String? = null
        val seen = mutableSetOf<String>()
        var hasElements = false
        var hasText = false
        var repeated = false
        var hasInstructions = false
        while (child != null) {
            if (request.cancellation.cancelled) throw CancellationException(JsonYamlTool.ID)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE ->
                    if (child.nodeValue.any { it != ' ' && it != '\t' && it != '\n' && it != '\r' }) hasText = true
                Node.ELEMENT_NODE -> {
                    hasElements = true
                    if (child.nodeName != previousName && !seen.add(child.nodeName)) repeated = true
                    previousName = child.nodeName
                }
                Node.PROCESSING_INSTRUCTION_NODE -> hasInstructions = true
                Node.COMMENT_NODE -> if (request.options[JsonYamlTool.PRESERVE_XML_COMMENTS] == "true") hasInstructions = true
            }
            if (child.nodeType == Node.CDATA_SECTION_NODE && request.options[JsonYamlTool.PRESERVE_XML_CDATA] == "true") {
                hasInstructions = true
            }
            child = child.nextSibling
        }
        return hasInstructions || (hasElements && (hasText || repeated))
    }

    fun toXml(root: JsonNode, request: UtilityRequest): String {
        require(root.isObject && root.size() == 1) { text("mapping") }
        val (name, value) = root.properties().first()
        val output = StringWriter()
        try {
            val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(output)
            writer.writeStartDocument(request.charset.name(), "1.0")
            val count = intArrayOf(0)
            if (name == "#document") {
                require(value.isArray && !value.isEmpty) { text("mapping") }
                var roots = 0
                value.forEach { entry ->
                    budget(0, count, request)
                    require(entry.isObject && entry.size() == 1) { text("mapping") }
                    val (entryName, entryValue) = entry.properties().first()
                    when (entryName) {
                        "#pi" -> writeInstruction(writer, entryValue, 0, count, request)
                        "#comment" -> writeComment(writer, entryValue, 0, count, request)
                        else -> {
                            require(++roots == 1 && !entryValue.isArray) { text("mapping") }
                            writeElement(writer, entryName, entryValue, 0, count, request)
                        }
                    }
                }
                require(roots == 1) { text("mapping") }
            } else {
                require(!name.startsWith("@") && name != "#text" && !value.isArray) { text("mapping") }
                writeElement(writer, name, value, 0, count, request)
            }
            writer.writeEndDocument()
            writer.close()
        } catch (failure: XMLStreamException) {
            throw IllegalArgumentException(text("mapping"), failure)
        }
        val result = output.toString()
        val bytes = result.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_OUTPUT) { text("complexity") }
        XmlXPathTool.parseDataDocument(result, request.copy(input = bytes, charset = Charsets.UTF_8))
        return result
    }

    private fun writeElement(
        writer: XMLStreamWriter, name: String, value: JsonNode, depth: Int, count: IntArray, request: UtilityRequest
    ) {
        budget(depth, count, request)
        require(validQName(name)) { text("mapping") }
        writer.writeStartElement(name)
        if (value.isObject) {
            val properties = value.properties().toList()
            for ((key, attribute) in properties.filter { it.key.startsWith("@") }) {
                budget(depth, count, request)
                val attributeName = key.drop(1)
                val attributeValue = scalar(attribute)
                require(validQName(attributeName) && attributeValue.none { it == '\t' || it == '\r' || it == '\n' }) { text("mapping") }
                when {
                    attributeName == "xmlns" -> writer.writeDefaultNamespace(attributeValue)
                    attributeName.startsWith("xmlns:") -> writer.writeNamespace(attributeName.removePrefix("xmlns:"), attributeValue)
                    else -> writer.writeAttribute(attributeName, attributeValue)
                }
            }
            val children = properties.filterNot { it.key.startsWith("@") || it.key == "#text" || it.key == "#content" }
            val textNode = value.get("#text")
            val ordered = value.get("#content")
            require((textNode == null || children.isEmpty()) &&
                (ordered == null || (textNode == null && children.isEmpty()))) { text("mixed") }
            if (ordered != null) {
                require(ordered.isArray && !ordered.isEmpty) { text("mapping") }
                ordered.forEach { entry ->
                    budget(depth + 1, count, request)
                    require(entry.isObject && entry.size() == 1) { text("mapping") }
                    val (entryName, entryValue) = entry.properties().first()
                    if (entryName == "#text") {
                        writeText(writer, scalar(entryValue))
                    } else if (entryName == "#cdata") {
                        require(entryValue.isString) { text("mapping") }
                        val cdata = entryValue.stringValue()
                        require("]]>" !in cdata && '\r' !in cdata) { text("mapping") }
                        writer.writeCData(cdata)
                    } else if (entryName == "#pi") {
                        writeInstruction(writer, entryValue, depth + 1, count, request)
                    } else if (entryName == "#comment") {
                        writeComment(writer, entryValue, depth + 1, count, request)
                    } else {
                        require(!entryValue.isArray) { text("mapping") }
                        writeElement(writer, entryName, entryValue, depth + 1, count, request)
                    }
                }
            } else {
                if (textNode != null) writeText(writer, scalar(textNode))
                for ((childName, childValue) in children) {
                    if (childValue.isArray) {
                        require(!childValue.isEmpty) { text("mapping") }
                        childValue.forEach {
                            require(!it.isArray) { text("mapping") }
                            writeElement(writer, childName, it, depth + 1, count, request)
                        }
                    } else {
                        writeElement(writer, childName, childValue, depth + 1, count, request)
                    }
                }
            }
        } else {
            writeText(writer, scalar(value))
        }
        writer.writeEndElement()
    }

    private fun readInstruction(node: Node, depth: Int, count: IntArray, request: UtilityRequest): JsonNode {
        repeat(3) { budget(depth, count, request) }
        val instruction = nodes.objectNode().put("target", node.nodeName).put("data", node.nodeValue.orEmpty())
        return nodes.objectNode().also { it.set("#pi", instruction) }
    }

    private fun readComment(node: Node, depth: Int, count: IntArray, request: UtilityRequest): JsonNode {
        repeat(2) { budget(depth, count, request) }
        return nodes.objectNode().put("#comment", node.nodeValue)
    }

    private fun writeComment(
        writer: XMLStreamWriter, value: JsonNode, depth: Int, count: IntArray, request: UtilityRequest
    ) {
        budget(depth, count, request)
        require(value.isString) { text("mapping") }
        val comment = value.stringValue()
        require("--" !in comment && !comment.endsWith('-') && '\r' !in comment) { text("mapping") }
        writer.writeComment(comment)
    }

    private fun writeInstruction(
        writer: XMLStreamWriter, value: JsonNode, depth: Int, count: IntArray, request: UtilityRequest
    ) {
        repeat(2) { budget(depth, count, request) }
        require(value.isObject && value.size() == 2 && value.get("target")?.isString == true &&
            value.get("data")?.isString == true) { text("mapping") }
        val target = value.get("target").stringValue()
        val data = value.get("data").stringValue()
        require(validName(target) && !target.equals("xml", ignoreCase = true) && "?>" !in data && '\r' !in data &&
            (data.isEmpty() || data.first() !in " \t\n")) {
            text("mapping")
        }
        writer.writeProcessingInstruction(target, data)
    }

    private fun scalar(value: JsonNode): String = when {
        value.isString -> value.stringValue()
        value.isBoolean || value.isNumber -> value.toString()
        else -> throw IllegalArgumentException(text("mapping"))
    }

    private fun writeText(writer: XMLStreamWriter, value: String) {
        value.split('\r').forEachIndexed { index, segment ->
            if (index > 0) writer.writeEntityRef("#xD")
            writer.writeCharacters(segment)
        }
    }

    private fun validQName(value: String): Boolean {
        val parts = value.split(':')
        return parts.size in 1..2 && parts.all { part -> validName(part) && ':' !in part }
    }

    private fun validName(value: String): Boolean {
        val points = value.codePoints().toArray()
        return points.isNotEmpty() && (nameStart(points[0]) || points[0] == ':'.code) &&
            points.drop(1).all { point ->
                nameStart(point) || point == ':'.code || point in 0x30..0x39 || point == 0x2d || point == 0x2e ||
                    point == 0xb7 || point in 0x300..0x36f || point in 0x203f..0x2040
            }
    }

    private fun nameStart(point: Int): Boolean =
        point == 0x5f || point in 0x41..0x5a || point in 0x61..0x7a ||
            point in 0xc0..0xd6 || point in 0xd8..0xf6 || point in 0xf8..0x2ff ||
            point in 0x370..0x37d || point in 0x37f..0x1fff || point in 0x200c..0x200d ||
            point in 0x2070..0x218f || point in 0x2c00..0x2fef || point in 0x3001..0xd7ff ||
            point in 0xf900..0xfdcf || point in 0xfdf0..0xfffd || point in 0x10000..0xeffff

    private fun budget(depth: Int, count: IntArray, request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(JsonYamlTool.ID)
        require(depth <= MAX_DEPTH && ++count[0] <= MAX_VALUES) { text("complexity") }
    }

    private fun text(key: String) = Messages.text("utility.json-yaml.conventional.error.$key")
}
