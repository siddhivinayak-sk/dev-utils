package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.io.StringReader
import java.io.ByteArrayInputStream
import java.util.concurrent.CancellationException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.w3c.dom.Element
import org.xml.sax.InputSource
import tools.jackson.databind.json.JsonMapper

class ResxTranslationToolTest {
    private val tool = ResxTranslationTool()
    private val source = """<?xml version="1.0" encoding="UTF-8"?>
<root>
  <resheader name="version"><value>2.0</value></resheader>
  <!-- keep this comment -->
  <data name="greeting" xml:space="preserve"><value>Hello {0}</value><comment>context</comment></data>
  <data name="untouched"><value>original</value></data>
  <data name="binary" mimetype="application/x-microsoft.net.object.bytearray.base64"><value>AAECAw==</value></data>
</root>"""

    @Test
    fun `extracts only untyped strings without changing the source`() {
        val result = tool.run(request(source))
        val map = JsonMapper().readTree(result.output)
        assertEquals("Hello {0}", map.get("greeting").asString())
        assertEquals("original", map.get("untouched").asString())
        assertEquals(2, map.size())
        assertEquals("1", result.details["skippedTyped"])
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun `applies translations while preserving other resources and whitespace`() {
        val translation = " A<&> \r\n\uD83D\uDE00 {0} "
        val json = JsonMapper().writeValueAsString(mapOf("greeting" to translation))
        val result = tool.run(request(source, json))
        val xml = result.output.toString(Charsets.UTF_8)
        val document = parse(xml)
        val entries = document.getElementsByTagName("data")
        val first = entries.item(0) as Element
        assertEquals(translation, first.getElementsByTagName("value").item(0).textContent)
        assertEquals("preserve", first.getAttributeNS(XMLConstants.XML_NS_URI, "space"))
        assertEquals("context", first.getElementsByTagName("comment").item(0).textContent)
        assertEquals("original", (entries.item(1) as Element).getElementsByTagName("value").item(0).textContent)
        assertEquals("AAECAw==", (entries.item(2) as Element).getElementsByTagName("value").item(0).textContent)
        assertTrue(xml.contains("keep this comment"))
        assertEquals("1", result.details["changed"])
        assertTrue(result.warnings.any { it.contains("placeholders") })
    }

    @Test
    fun `rejects invalid and unsafe translation requests`() {
        val invalid = listOf(
            request(source, """{"unknown":"x"}"""),
            request(source, """{"binary":"x"}"""),
            request(source, """{"greeting":42}"""),
            request(source, """{"greeting":"a","greeting":"b"}"""),
            request(source, """{"greeting":"\u0000"}"""),
            request(source, """{"greeting":"\uD800"}"""),
            request("""<root><data name="a"><value>x</value></data><data name="a"><value>y</value></data></root>"""),
            request("""<root><data name="a"><value><nested/></value></data></root>"""),
            request("""<!DOCTYPE root [<!ENTITY x SYSTEM "file:///nonexistent">]><root><data name="x"><value>&x;</value></data></root>""")
        )
        invalid.forEach { assertFailsWith<IllegalArgumentException> { tool.run(it) } }
        assertTrue(tool.validate(request(source, "")).isNotEmpty())
        assertTrue(tool.validate(request(" ".repeat(1024 * 1024 + 1))).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(source, cancellation = cancelled)) }
    }

    @Test
    fun `emits an XML declaration matching the selected encoding`() {
        val charset = Charsets.UTF_16
        val xml = source.replace("UTF-8", "UTF-16")
        val translations = """{"greeting":" Bonjour {0} "}"""
        val request = UtilityRequest(xml.toByteArray(charset), translations.toByteArray(charset),
            mapOf("action" to "APPLY"), charset, CancellationToken.NEVER, ProgressSink.IGNORED)
        val output = tool.run(request).output
        val document = DocumentBuilderFactory.newDefaultInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(ByteArrayInputStream(output))
        val first = document.getElementsByTagName("data").item(0) as Element
        assertEquals(" Bonjour {0} ", first.getElementsByTagName("value").item(0).textContent)
        assertTrue(output.toString(charset).contains("encoding=\"UTF-16\""))
    }

    @Test
    fun `compares composite format indexes without treating escaped braces as arguments`() {
        val xml = """<root><data name="message"><value>{{0}} {0,-10:N2} {1} {0}</value></data></root>"""
        val matching = """{"message":"{1} puis {00} {{2}}"}"""
        val same = tool.run(request(xml, matching))
        assertTrue(same.warnings.none { it.contains("argument indexes differ") })
        val mismatch = """{"message":"{1} puis {2} {{0}}"}"""
        val different = tool.run(request(xml, mismatch))
        assertTrue(different.warnings.any { it.contains("argument indexes differ") && it.contains("message") })
        assertTrue(different.output.toString(Charsets.UTF_8).contains("{1} puis {2} {{0}}"))
    }

    @Test
    fun `limits placeholder mismatch warnings and reports the rest`() {
        val xml = (0 until 12).joinToString("", "<root>", "</root>") {
            """<data name="key$it"><value>{0}</value></data>"""
        }
        val translations = JsonMapper().writeValueAsString((0 until 12).associate { "key$it" to "no argument" })
        val result = tool.run(request(xml, translations))
        assertEquals(10, result.warnings.count { it.contains("argument indexes differ") })
        assertTrue(result.warnings.any { it.contains("Additional resources") && it.contains("2") })
        assertEquals("12", result.details["changed"])
    }

    private fun request(
        xml: String, translations: String? = null, cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(xml.toByteArray(Charsets.UTF_8), translations?.toByteArray(Charsets.UTF_8),
        mapOf("action" to if (translations == null) "EXTRACT" else "APPLY"),
        Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun parse(xml: String) = DocumentBuilderFactory.newDefaultInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(InputSource(StringReader(xml)))
}
