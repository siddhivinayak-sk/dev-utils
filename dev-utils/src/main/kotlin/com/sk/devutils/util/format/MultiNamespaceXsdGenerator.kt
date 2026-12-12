package com.sk.devutils.util.format

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.io.StringWriter
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamWriter
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.ls.DOMImplementationLS
import org.xml.sax.SAXException

internal object MultiNamespaceXsdGenerator {
    private const val XSD = XMLConstants.W3C_XML_SCHEMA_NS_URI
    private const val MAX_NAMESPACES = 16
    private const val MAX_CHARS = 4 * 1024 * 1024
    private data class Name(val namespace: String, val local: String)

    fun isNeeded(document: Document): Boolean {
        val target = document.documentElement.namespaceURI.orEmpty()
        return nodes(document).any { node ->
            node.namespaceURI.orEmpty().let { it.isNotEmpty() && it != target && it != XMLConstants.XMLNS_ATTRIBUTE_NS_URI }
        }
    }

    fun generate(document: Document, request: UtilityRequest): UtilityResult {
        val root = document.documentElement
        val rootNamespace = root.namespaceURI.orEmpty()
        val elements = linkedMapOf<Name, MutableList<Element>>()
        val attributes = linkedSetOf<Name>()
        val namespaces = linkedSetOf(rootNamespace)
        nodes(document).forEach { node ->
            checkCancelled(request)
            when {
                node is Element -> {
                    val name = nameOf(node)
                    if (name.namespace.isNotEmpty()) namespaces += name.namespace
                    if (name.namespace.isNotEmpty() || node === root) {
                        elements.getOrPut(name) { mutableListOf() }.add(node)
                    }
                }
                node.nodeType == Node.ATTRIBUTE_NODE && node.namespaceURI != XMLConstants.XMLNS_ATTRIBUTE_NS_URI -> {
                    val name = nameOf(node)
                    if (name.namespace.isNotEmpty()) {
                        namespaces += name.namespace
                        attributes += name
                    }
                }
            }
            if (namespaces.size > MAX_NAMESPACES) throw invalid("error.namespaceLimit")
        }
        val ordered = namespaces.toList()
        val indexes = ordered.withIndex().associate { it.value to it.index }
        val schemas = linkedMapOf<String, String>()
        var total = 0
        ordered.forEachIndexed { index, namespace ->
            checkCancelled(request)
            val limited = LimitedWriter(MAX_CHARS - total)
            try {
                val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(limited)
                writer.writeStartDocument("UTF-8", "1.0")
                writer.writeStartElement("xs", "schema", XSD)
                writer.writeNamespace("xs", XSD)
                ordered.filter { it.isNotEmpty() }.forEach { ns ->
                    if (ns != XMLConstants.XML_NS_URI) writer.writeNamespace(prefix(ns, indexes), ns)
                }
                if (namespace.isNotEmpty()) writer.writeAttribute("targetNamespace", namespace)
                ordered.filter { it.isNotEmpty() && it != namespace }.forEach { imported ->
                    line(writer, 1)
                    writer.writeEmptyElement("xs", "import", XSD)
                    writer.writeAttribute("namespace", imported)
                    writer.writeAttribute("schemaLocation", fileName(indexes.getValue(imported)))
                }
                attributes.filter { it.namespace == namespace }.forEach { name ->
                    line(writer, 1)
                    writer.writeEmptyElement("xs", "attribute", XSD)
                    writer.writeAttribute("name", name.local)
                    writer.writeAttribute("type", "xs:string")
                }
                elements.filterKeys { it.namespace == namespace }.values.forEach { samples ->
                    element(writer, samples, namespace, indexes, 1, request)
                }
                line(writer, 0)
                writer.writeEndElement()
                writer.writeEndDocument()
                writer.flush()
            } catch (failure: XMLStreamException) {
                if (limited.exceeded) throw invalid("error.size")
                throw IllegalStateException("Could not write generated XSD", failure)
            }
            val schema = limited.toString()
            total += schema.length
            schemas[fileName(index)] = schema
        }
        validate(document, schemas, request)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            schemas.forEach { (name, schema) ->
                checkCancelled(request)
                zip.putNextEntry(ZipEntry(name))
                zip.write(schema.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return UtilityResult(
            bytes.toByteArray(), SyntaxStyle.NONE, mapOf("mode" to "XSD", "schemas" to schemas.size.toString()),
            listOf(text("warning.multi")), null, OutputKind.BINARY, "zip", "application/zip"
        )
    }

    private fun element(
        writer: XMLStreamWriter, samples: List<Element>, target: String, indexes: Map<String, Int>,
        depth: Int, request: UtilityRequest
    ) {
        checkCancelled(request)
        val children = linkedMapOf<Name, MutableList<Element>>()
        val attributes = linkedMapOf<Name, Int>()
        samples.forEach { sample ->
            checkCancelled(request)
            for (i in 0 until sample.attributes.length) {
                val attribute = sample.attributes.item(i)
                if (attribute.namespaceURI != XMLConstants.XMLNS_ATTRIBUTE_NS_URI) {
                    val name = nameOf(attribute)
                    attributes[name] = (attributes[name] ?: 0) + 1
                }
            }
            var child = sample.firstChild
            while (child != null) {
                if (child is Element) children.getOrPut(nameOf(child)) { mutableListOf() }.add(child)
                child = child.nextSibling
            }
        }
        line(writer, depth)
        writer.writeStartElement("xs", "element", XSD)
        writer.writeAttribute("name", nameOf(samples.first()).local)
        if (children.isEmpty() && attributes.isEmpty()) {
            writer.writeAttribute("type", "xs:string")
        } else {
            line(writer, depth + 1)
            writer.writeStartElement("xs", "complexType", XSD)
            writer.writeAttribute("mixed", "true")
            if (children.isNotEmpty()) {
                line(writer, depth + 2)
                writer.writeStartElement("xs", "choice", XSD)
                writer.writeAttribute("minOccurs", "0")
                writer.writeAttribute("maxOccurs", "unbounded")
                children.forEach { (name, values) ->
                    if (name.namespace.isEmpty()) {
                        element(writer, values, target, indexes, depth + 3, request)
                    } else {
                        line(writer, depth + 3)
                        writer.writeEmptyElement("xs", "element", XSD)
                        writer.writeAttribute("ref", "${prefix(name.namespace, indexes)}:${name.local}")
                    }
                }
                line(writer, depth + 2)
                writer.writeEndElement()
            }
            attributes.forEach { (name, count) ->
                line(writer, depth + 2)
                writer.writeEmptyElement("xs", "attribute", XSD)
                if (name.namespace.isNotEmpty() && name.namespace != target) {
                    writer.writeAttribute("ref", "${prefix(name.namespace, indexes)}:${name.local}")
                } else {
                    writer.writeAttribute("name", name.local)
                    writer.writeAttribute("type", "xs:string")
                    if (name.namespace.isNotEmpty()) writer.writeAttribute("form", "qualified")
                }
                if (count == samples.size) writer.writeAttribute("use", "required")
            }
            line(writer, depth + 1)
            writer.writeEndElement()
            line(writer, depth)
        }
        writer.writeEndElement()
    }

    private fun validate(document: Document, schemas: Map<String, String>, request: UtilityRequest) {
        checkCancelled(request)
        val impl = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
            .domImplementation.getFeature("LS", "3.0") as DOMImplementationLS
        val factory = SchemaFactory.newDefaultInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            resourceResolver = org.w3c.dom.ls.LSResourceResolver { _, _, _, systemId, _ ->
                val schema = schemas[systemId] ?: throw invalid("error.import")
                impl.createLSInput().apply {
                    this.systemId = systemId
                    stringData = schema
                }
            }
        }
        try {
            val source = StreamSource(StringReader(schemas.getValue(fileName(0)))).apply { systemId = fileName(0) }
            val validator = factory.newSchema(source).newValidator()
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            validator.validate(DOMSource(document))
        } catch (failure: SAXException) {
            throw XmlSchemaGenerator.Invalid(text("error.validation", failure.message.orEmpty()))
        }
        checkCancelled(request)
    }

    private fun nodes(document: Document): Sequence<Node> = sequence {
        val pending = ArrayDeque<Node>()
        pending.add(document.documentElement)
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            yield(node)
            val attrs = node.attributes
            if (attrs != null) for (i in 0 until attrs.length) yield(attrs.item(i))
            var child = node.lastChild
            while (child != null) {
                if (child is Element) pending.add(child)
                child = child.previousSibling
            }
        }
    }

    private fun prefix(namespace: String, indexes: Map<String, Int>): String =
        if (namespace == XMLConstants.XML_NS_URI) "xml" else "n${indexes.getValue(namespace)}"

    private fun nameOf(node: Node) = Name(node.namespaceURI.orEmpty(), node.localName ?: node.nodeName)
    private fun line(writer: XMLStreamWriter, depth: Int) = writer.writeCharacters("\n" + "  ".repeat(depth))
    private fun fileName(index: Int) = "schema-$index.xsd"
    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw XmlFormatterCancelled()
    }
    private fun text(key: String, vararg args: String) = Messages.text("utility.xml-format.xsd.$key", *args)
    private fun invalid(key: String) = XmlSchemaGenerator.Invalid(text(key))

    private class LimitedWriter(private val limit: Int) : Writer() {
        private val buffer = StringWriter()
        var exceeded = false
            private set
        override fun write(chars: CharArray, offset: Int, length: Int) {
            if (length > limit - buffer.buffer.length) {
                exceeded = true
                throw invalid("error.size")
            }
            buffer.write(chars, offset, length)
        }
        override fun flush() = Unit
        override fun close() = Unit
        override fun toString() = buffer.toString()
    }
}
