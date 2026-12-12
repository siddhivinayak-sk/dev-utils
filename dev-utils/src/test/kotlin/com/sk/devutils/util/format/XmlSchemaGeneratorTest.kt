package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.StringReader
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.xml.sax.SAXException
import org.junit.jupiter.api.io.TempDir

class XmlSchemaGeneratorTest {
    private val tool = XmlFormatterTool()

    @Test
    fun generatesSchemaForRepeatedShapesAndValidatesOriginalSample() {
        val xml = """<orders><order id="1" note="first"><item>Pen</item><qty>2</qty></order><order id="2"><item><name>Ink</name></item></order></orders>"""
        val result = tool.run(request(xml))
        assertEquals("XSD", result.details["mode"])
        assertEquals("xsd", result.fileExtension)
        assertTrue(result.warnings.single().contains("one sample"))
        val schema = SchemaFactory.newDefaultInstance().apply {
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }.newSchema(StreamSource(StringReader(result.output.toString(Charsets.UTF_8))))
        schema.newValidator().validate(StreamSource(StringReader(xml)))
        schema.newValidator().validate(StreamSource(StringReader("""<orders><order id="3"><item>Simple</item><item><name>x</name></item></order></orders>""")))
        assertFailsWith<SAXException> {
            schema.newValidator().validate(StreamSource(StringReader("""<orders><order><unknown/></order></orders>""")))
        }
        assertFailsWith<SAXException> {
            schema.newValidator().validate(StreamSource(StringReader("""<orders><order><item>x</item></order></orders>""")))
        }
    }

    @Test
    fun supportsRootNamespaceAndDistinctQualifiedAndUnqualifiedNames() {
        val xml = """<r:root xmlns:r="urn:orders" r:id="1" id="local"><r:item>A</r:item><item>B</item><r:item r:code="x"/></r:root>"""
        val result = tool.run(request(xml))
        val schemaText = result.output.toString(Charsets.UTF_8)
        assertTrue(schemaText.contains("targetNamespace=\"urn:orders\""))
        val schema = SchemaFactory.newDefaultInstance().apply {
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }.newSchema(StreamSource(StringReader(schemaText)))
        schema.newValidator().validate(StreamSource(StringReader(xml)))
        schema.newValidator().validate(StreamSource(StringReader(
            """<p:root xmlns:p="urn:orders" p:id="2" id="x"><item>A</item><p:item>B</p:item></p:root>"""
        )))
        assertFailsWith<SAXException> {
            schema.newValidator().validate(StreamSource(StringReader(
                """<root xmlns="urn:other" id="x"><item/></root>"""
            )))
        }
    }

    @Test
    fun rejectsDtdOversizedInputAndTooManyNamespaces() {
        val invalid = listOf(
            "<root " + (1..16).joinToString(" ") { """xmlns:n$it="urn:$it" n$it:a="x"""" } + "/>",
            """<!DOCTYPE root [<!ENTITY x SYSTEM "file:///missing">]><root>&x;</root>""",
            "<r>" + "<i/>".repeat(10_001) + "</r>",
            "x".repeat(1024 * 1024 + 1)
        )
        invalid.forEach { input ->
            assertTrue(tool.validate(request(input)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request(input)) }
        }
        assertTrue(tool.validate(request("""<root xmlns:a="urn:unused"><item/></root>""")).isEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<XmlFormatterCancelled> { tool.run(request("<root/>", cancelled)) }
    }

    @Test
    fun generatesOfflineSchemaBundleForCrossNamespaceElementsAndAttributes(@TempDir temp: Path) {
        val xml = """<r:root xmlns:r="urn:root" xmlns:a="urn:a" xmlns:b="urn:b" a:id="1"><a:item><b:box r:code="x"><a:item>text</a:item></b:box></a:item><local b:flag="y"/></r:root>"""
        val result = tool.run(request(xml))
        assertEquals("zip", result.fileExtension)
        assertEquals("3", result.details["schemas"])
        val files = linkedSetOf<String>()
        ZipInputStream(ByteArrayInputStream(result.output)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                assertTrue(entry.name.matches(Regex("schema-[0-9]+\\.xsd")))
                files += entry.name
                Files.copy(zip, temp.resolve(entry.name))
            }
        }
        assertEquals(setOf("schema-0.xsd", "schema-1.xsd", "schema-2.xsd"), files)
        val factory = SchemaFactory.newDefaultInstance().apply {
            setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "file")
        }
        val schema = factory.newSchema(temp.resolve("schema-0.xsd").toFile())
        schema.newValidator().validate(StreamSource(StringReader(xml)))
        assertFailsWith<SAXException> {
            schema.newValidator().validate(StreamSource(StringReader("""<r:root xmlns:r="urn:root"/>""")))
        }
    }

    @Test
    fun supportsUnqualifiedRootAndXmlNamespaceInBundle() {
        val result = tool.run(request("""<root xmlns:a="urn:a" a:id="1"><a:item xml:lang="en">text</a:item></root>"""))
        assertEquals("zip", result.fileExtension)
        assertEquals("3", result.details["schemas"])
    }

    @Test
    fun schemaBytesDeclareTheirSelectedEncoding() {
        val charset = StandardCharsets.UTF_16LE
        val input = "<root>é</root>"
        val request = UtilityRequest(input.toByteArray(charset), null, mapOf("mode" to "XSD"), charset,
            CancellationToken.NEVER, ProgressSink.IGNORED)
        val result = tool.run(request)
        SchemaFactory.newDefaultInstance().newSchema(StreamSource(ByteArrayInputStream(result.output)))
            .newValidator().validate(StreamSource(StringReader(input)))
    }

    private fun request(xml: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(xml.toByteArray(Charsets.UTF_8), null, mapOf("mode" to "XSD"), Charsets.UTF_8,
            cancellation, ProgressSink.IGNORED)
}
