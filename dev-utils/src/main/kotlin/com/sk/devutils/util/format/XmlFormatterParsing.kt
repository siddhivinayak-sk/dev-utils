package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLResolver
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

internal sealed interface XmlFormatterNode {
    class Element(
        val name: String,
        val attributes: List<Pair<String, String>>,
        val preserveSpace: Boolean
    ) : XmlFormatterNode {
        val children: MutableList<XmlFormatterNode> = mutableListOf()
        var block: Boolean = false
    }

    class Text(val value: String) : XmlFormatterNode

    class CData(val value: String) : XmlFormatterNode

    class Comment(val value: String) : XmlFormatterNode

    class Instruction(val target: String, val data: String) : XmlFormatterNode

    class EntityReference(val name: String) : XmlFormatterNode

    class Doctype(val declaration: String) : XmlFormatterNode
}

internal class XmlFormatterDocument(
    val declaration: String?,
    val prolog: List<XmlFormatterNode>,
    val root: XmlFormatterNode.Element,
    val epilog: List<XmlFormatterNode>,
    val elementCount: Int
)

internal object XmlFormatterParsing {
    private const val REPORT_CDATA_EVENT = "http://java.sun.com/xml/stream/properties/report-cdata-event"
    private const val BYTE_ORDER_MARK = "\uFEFF"
    private const val DECLARATION_START = "<?xml"
    private const val INSTRUCTION_END = "?>"
    private const val MESSAGE_MARKER = "Message:"
    private const val MAX_ELEMENT_DEPTH = "jdk.xml.maxElementDepth"
    private const val MAX_ELEMENT_DEPTH_LIMIT = "1000"

    fun newInputFactory(): XMLInputFactory = XMLInputFactory.newDefaultFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false)
        setProperty(XMLInputFactory.IS_COALESCING, false)
        setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false)
        setProperty(REPORT_CDATA_EVENT, true)
        setProperty(MAX_ELEMENT_DEPTH, MAX_ELEMENT_DEPTH_LIMIT)
        xmlResolver = XMLResolver { _, systemId, _, _ ->
            throw XMLStreamException("Loading the external resource $systemId is not allowed")
        }
    }

    fun parse(text: String, cancellation: CancellationToken): XmlFormatterDocument {
        val source = text.removePrefix(BYTE_ORDER_MARK)
        try {
            val reader = newInputFactory().createXMLStreamReader(StringReader(source))
            try {
                return XmlFormatterTreeBuilder(declarationOf(source), cancellation).build(reader)
            } finally {
                reader.close()
            }
        } catch (failure: XMLStreamException) {
            throw XmlFormatterParseFailure(reasonOf(failure), positionOf(failure), failure)
        }
    }

    fun positionOf(failure: XMLStreamException): TextPosition? {
        val location = failure.location ?: return null
        if (location.lineNumber < 1) return null
        return TextPosition(location.lineNumber, location.columnNumber.coerceAtLeast(1))
    }

    fun reasonOf(failure: XMLStreamException): String {
        val message = failure.message.orEmpty()
        val detail = message.substringAfter(MESSAGE_MARKER, message).trim()
        return detail.ifEmpty { Messages.text("utility.xml-format.reason.unknown") }
    }

    fun isXmlWhitespace(text: CharSequence): Boolean =
        text.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }

    private fun declarationOf(source: String): String? {
        if (!source.startsWith(DECLARATION_START) || source.length <= DECLARATION_START.length) return null
        if (!isXmlWhitespace(source[DECLARATION_START.length].toString())) return null
        val end = source.indexOf(INSTRUCTION_END)
        return if (end < 0) null else source.substring(0, end + INSTRUCTION_END.length)
    }
}

private class XmlFormatterTreeBuilder(
    private val declaration: String?,
    private val cancellation: CancellationToken
) {
    private val prolog = mutableListOf<XmlFormatterNode>()
    private val epilog = mutableListOf<XmlFormatterNode>()
    private val open = ArrayDeque<XmlFormatterNode.Element>()
    private val pending = StringBuilder()
    private var pendingCdata = false
    private var root: XmlFormatterNode.Element? = null
    private var elementCount = 0

    fun build(reader: XMLStreamReader): XmlFormatterDocument {
        while (reader.hasNext()) {
            if (cancellation.cancelled) throw XmlFormatterCancelled()
            accept(reader, reader.next())
        }
        val element = checkNotNull(root) { "The document has no root element" }
        return XmlFormatterDocument(declaration, prolog, element, epilog, elementCount)
    }

    private fun accept(reader: XMLStreamReader, event: Int) {
        when (event) {
            XMLStreamConstants.START_ELEMENT -> startElement(reader)
            XMLStreamConstants.END_ELEMENT -> endElement()
            XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> appendText(reader.text, false)
            XMLStreamConstants.CDATA -> appendText(reader.text, true)
            XMLStreamConstants.COMMENT -> add(XmlFormatterNode.Comment(reader.text))
            XMLStreamConstants.PROCESSING_INSTRUCTION ->
                add(XmlFormatterNode.Instruction(reader.piTarget, reader.piData.orEmpty()))
            XMLStreamConstants.ENTITY_REFERENCE -> add(XmlFormatterNode.EntityReference(reader.localName))
            XMLStreamConstants.DTD -> add(XmlFormatterNode.Doctype(reader.text))
            else -> Unit
        }
    }

    private fun startElement(reader: XMLStreamReader) {
        val attributes = (0 until reader.attributeCount).map { index ->
            val prefix = reader.getAttributePrefix(index).orEmpty()
            val local = reader.getAttributeLocalName(index)
            val name = if (prefix.isEmpty()) local else "$prefix:$local"
            name to reader.getAttributeValue(index)
        }
        val inherited = open.lastOrNull()?.preserveSpace ?: false
        val preserve = when (attributes.lastOrNull { it.first == XML_SPACE }?.second) {
            XML_SPACE_PRESERVE -> true
            XML_SPACE_DEFAULT -> false
            else -> inherited
        }
        val element = XmlFormatterNode.Element(reader.localName, attributes, preserve)
        if (open.isEmpty()) root = element else add(element)
        open.addLast(element)
        elementCount++
    }

    private fun endElement() {
        flush()
        val element = open.removeLast()
        val structured = element.children.any {
            it is XmlFormatterNode.Element || it is XmlFormatterNode.Comment || it is XmlFormatterNode.Instruction
        }
        val significant = element.children.any {
            it is XmlFormatterNode.CData ||
                it is XmlFormatterNode.EntityReference ||
                (it is XmlFormatterNode.Text && !XmlFormatterParsing.isXmlWhitespace(it.value))
        }
        element.block = structured && !significant && !element.preserveSpace
    }

    private fun appendText(text: String, cdata: Boolean) {
        if (open.isEmpty()) return
        if (pending.isNotEmpty() && pendingCdata != cdata) flush()
        pendingCdata = cdata
        pending.append(text)
    }

    private fun flush() {
        if (pending.isEmpty()) return
        val value = pending.toString()
        pending.setLength(0)
        val node = if (pendingCdata) XmlFormatterNode.CData(value) else XmlFormatterNode.Text(value)
        open.last().children.add(node)
    }

    private fun add(node: XmlFormatterNode) {
        flush()
        when {
            open.isNotEmpty() -> open.last().children.add(node)
            root == null -> prolog.add(node)
            else -> epilog.add(node)
        }
    }

    private companion object {
        const val XML_SPACE = "xml:space"
        const val XML_SPACE_PRESERVE = "preserve"
        const val XML_SPACE_DEFAULT = "default"
    }
}
