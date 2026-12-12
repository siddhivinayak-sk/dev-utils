package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.StringWriter
import java.io.StringReader
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import javax.xml.XMLConstants
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamWriter
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.SAXException

internal object XmlSchemaGenerator {
    private const val MAX_OUTPUT_CHARS = 4 * 1024 * 1024
    private const val XSD = XMLConstants.W3C_XML_SCHEMA_NS_URI

    class Invalid(message: String) : IllegalArgumentException(message)

    private data class Name(val namespace: String, val local: String)

    fun generate(document: Document, request: UtilityRequest): UtilityResult {
        if (MultiNamespaceXsdGenerator.isNeeded(document)) return MultiNamespaceXsdGenerator.generate(document, request)
        val out = StringWriter()
        val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(out)
        val targetNamespace = document.documentElement.namespaceURI.orEmpty()
        writer.writeStartDocument(request.charset.name(), "1.0")
        writer.writeStartElement("xs", "schema", XSD)
        writer.writeNamespace("xs", XSD)
        if (targetNamespace.isNotEmpty()) writer.writeAttribute("targetNamespace", targetNamespace)
        element(writer, listOf(document.documentElement), 1, targetNamespace, request)
        newline(writer, 0)
        writer.writeEndElement()
        writer.writeCharacters("\n")
        writer.writeEndDocument()
        writer.flush()
        val schema = out.toString()
        if (schema.length > MAX_OUTPUT_CHARS) throw Invalid(text("error.size"))
        checkCancelled(request)
        try {
            val factory = SchemaFactory.newDefaultInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
                setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            }
            val validator = factory.newSchema(StreamSource(StringReader(schema))).newValidator()
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            validator.validate(DOMSource(document))
        } catch (failure: SAXException) {
            throw Invalid(text("error.validation", failure.message.orEmpty()))
        }
        checkCancelled(request)
        val buffer = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(schema))
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return UtilityResult(bytes, SyntaxStyle.XML, mapOf("mode" to "XSD"),
            listOf(text("warning")), null, fileExtension = "xsd", mediaType = "application/xml")
    }

    private fun element(
        writer: XMLStreamWriter,
        samples: List<Element>,
        depth: Int,
        targetNamespace: String,
        request: UtilityRequest
    ) {
        checkCancelled(request)
        val children = linkedMapOf<Name, MutableList<Element>>()
        val attributeCounts = linkedMapOf<Name, Int>()
        samples.forEach { sample ->
            checkCancelled(request)
            checkNamespace(sample, targetNamespace)
            for (index in 0 until sample.attributes.length) {
                val attribute = sample.attributes.item(index)
                if (attribute.namespaceURI == XMLConstants.XMLNS_ATTRIBUTE_NS_URI) continue
                checkNamespace(attribute, targetNamespace)
                val name = nameOf(attribute)
                attributeCounts[name] = (attributeCounts[name] ?: 0) + 1
            }
            var child = sample.firstChild
            while (child != null) {
                if (child is Element) {
                    checkNamespace(child, targetNamespace)
                    children.getOrPut(nameOf(child)) { mutableListOf() }.add(child)
                }
                child = child.nextSibling
            }
        }
        newline(writer, depth)
        writer.writeStartElement("xs", "element", XSD)
        val name = nameOf(samples.first())
        writer.writeAttribute("name", name.local)
        if (depth > 1 && name.namespace.isNotEmpty()) writer.writeAttribute("form", "qualified")
        if (children.isEmpty() && attributeCounts.isEmpty()) {
            writer.writeAttribute("type", "xs:string")
        } else {
            newline(writer, depth + 1)
            writer.writeStartElement("xs", "complexType", XSD)
            writer.writeAttribute("mixed", "true")
            if (children.isNotEmpty()) {
                newline(writer, depth + 2)
                writer.writeStartElement("xs", "choice", XSD)
                writer.writeAttribute("minOccurs", "0")
                writer.writeAttribute("maxOccurs", "unbounded")
                children.values.forEach { element(writer, it, depth + 3, targetNamespace, request) }
                newline(writer, depth + 2)
                writer.writeEndElement()
            }
            attributeCounts.forEach { (name, count) ->
                newline(writer, depth + 2)
                writer.writeEmptyElement("xs", "attribute", XSD)
                writer.writeAttribute("name", name.local)
                writer.writeAttribute("type", "xs:string")
                if (name.namespace.isNotEmpty()) writer.writeAttribute("form", "qualified")
                if (count == samples.size) writer.writeAttribute("use", "required")
            }
            newline(writer, depth + 1)
            writer.writeEndElement()
            newline(writer, depth)
        }
        writer.writeEndElement()
    }

    private fun newline(writer: XMLStreamWriter, depth: Int) = writer.writeCharacters("\n" + "  ".repeat(depth))

    private fun nameOf(node: Node) = Name(node.namespaceURI.orEmpty(), node.localName ?: node.nodeName)

    private fun checkNamespace(node: Node, targetNamespace: String) {
        val namespace = node.namespaceURI.orEmpty()
        if (namespace.isNotEmpty() && namespace != targetNamespace) throw Invalid(text("error.namespaces"))
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw XmlFormatterCancelled()
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.xml-format.xsd.$key", *args)
}
