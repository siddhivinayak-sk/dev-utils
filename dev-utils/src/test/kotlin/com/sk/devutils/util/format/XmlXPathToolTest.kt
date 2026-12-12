package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class XmlXPathToolTest {
    private val tool = XmlFormatterTool()

    @Test
    fun `evaluates namespace-aware node sets and scalar types`() {
        val xml = """<orders xmlns="urn:orders"><item id="1">Pen</item><item id="2">Ink</item></orders>"""
        val options = mapOf("mode" to "XPATH", "xpath" to "//o:item/@id", "namespaces" to "o=urn:orders")
        val nodes = json(tool.run(request(xml, options)).output).get("result")
        assertEquals(2, nodes.get("total").asInt())
        assertEquals("attribute", nodes.get("nodes")[0].get("type").asString())
        assertEquals("1", nodes.get("nodes")[0].get("value").asString())
        val number = json(tool.run(request(xml, options + mapOf("xpath" to "count(//o:item)", "xpathResult" to "NUMBER"))).output)
        assertEquals(2.0, number.get("result").get("value").asDouble())
        val boolean = json(tool.run(request(xml, options + mapOf("xpath" to "boolean(//o:missing)", "xpathResult" to "BOOLEAN"))).output)
        assertFalse(boolean.get("result").get("value").asBoolean())
        val string = json(tool.run(request(xml, options + mapOf("xpath" to "string(//o:item[1])", "xpathResult" to "STRING"))).output)
        assertEquals("Pen", string.get("result").get("value").asString())
    }

    @Test
    fun `generated paths select exactly one intended namespaced element`() {
        val xml = """<root xmlns="urn:base" xmlns:x="urn:other"><item>A</item><item>B</item><x:item>C</x:item></root>"""
        val generated = json(tool.run(request(xml, mapOf("mode" to "PATHS"))).output).get("result").get("paths")
        assertEquals(4, generated.size())
        val expected = listOf("ABC", "A", "B", "C")
        for (index in expected.indices) {
            val xpath = generated[index].asString()
            val selected = json(tool.run(request(xml, mapOf("mode" to "XPATH", "xpath" to xpath))).output).get("result")
            assertEquals(1, selected.get("total").asInt(), xpath)
            assertEquals(expected[index], selected.get("nodes")[0].get("value").asString())
        }

        @Test
        fun `generated paths for nested elements are accepted by the tester`() {
            val xml = "<n>".repeat(40) + "value" + "</n>".repeat(40)
            val paths = json(tool.run(request(xml, mapOf("mode" to "PATHS"))).output).get("result").get("paths")
            val path = paths[paths.size() - 1].asString()
            val request = request(xml, mapOf("mode" to "XPATH", "xpath" to path))
            assertTrue(tool.validate(request).isEmpty())
            assertEquals(1, json(tool.run(request).output).get("result").get("total").asInt())
        }

        @Test
        fun `generated namespace paths escape both quote styles`() {
            val xml = """<root xmlns="urn:one'&quot;two"><child>ok</child></root>"""
            val paths = json(tool.run(request(xml, mapOf("mode" to "PATHS"))).output).get("result").get("paths")
            val path = paths[1].asString()
            val selected = json(tool.run(request(xml, mapOf("mode" to "XPATH", "xpath" to path))).output).get("result")
            assertEquals(1, selected.get("total").asInt())
            assertEquals("ok", selected.get("nodes")[0].get("value").asString())
        }
    }

    @Test
    fun `rejects invalid mappings expressions and DTD documents`() {
        val xml = "<root/>"
        val badOptions = listOf(
            mapOf("mode" to "XPATH", "xpath" to "//*["),
            mapOf("mode" to "XPATH", "xpath" to "//*", "namespaces" to "x=one\nx=two"),
            mapOf("mode" to "XPATH", "xpath" to "//*", "namespaces" to "xml=urn:wrong")
        )
        for (options in badOptions) assertTrue(tool.validate(request(xml, options)).isNotEmpty())
        val dtd = """<!DOCTYPE root [<!ENTITY xxe SYSTEM "file:///missing-secret">]><root>&xxe;</root>"""
        val request = request(dtd, mapOf("mode" to "PATHS"))
        assertTrue(tool.validate(request).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request) }
    }

    @Test
    fun `reports output bounds and keeps Unicode boundaries intact`() {
        val xml = "<r>" + "<i/>".repeat(XmlXPathTool.MAX_RESULTS + 1) + "</r>"
        val paths = tool.run(request(xml, mapOf("mode" to "PATHS")))
        assertTrue(json(paths.output).get("result").get("truncated").asBoolean())
        assertTrue(paths.warnings.isNotEmpty())
        val nodes = tool.run(request(xml, mapOf("mode" to "XPATH", "xpath" to "//i")))
        assertEquals(201, json(nodes.output).get("result").get("total").asInt())
        assertEquals(200, json(nodes.output).get("result").get("nodes").size())
        assertTrue(nodes.warnings.isNotEmpty())
        val text = "a".repeat(1023) + "\uD83D\uDE00" + "tail"
        val limited = tool.run(request("<r>$text</r>", mapOf("mode" to "XPATH", "xpath" to "string(/r)", "xpathResult" to "STRING")))
        val value = json(limited.output).get("result")
        assertTrue(value.get("valueTruncated").asBoolean())
        assertEquals("a".repeat(1023), value.get("value").asString())
    }

    @Test
    fun `rejects oversized input and honors cancellation`() {
        assertTrue(tool.validate(request("x".repeat(1024 * 1024 + 1), mapOf("mode" to "PATHS"))).isNotEmpty())
        assertTrue(tool.validate(request("<r>" + "<i/>".repeat(10_001) + "</r>", mapOf("mode" to "PATHS"))).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<XmlFormatterCancelled> { tool.run(request("<r/>", mapOf("mode" to "PATHS"), cancelled)) }
    }

    private fun request(xml: String, options: Map<String, String>, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(xml.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun json(bytes: ByteArray) = mapper.readTree(bytes)

    companion object {
        private val mapper = JsonMapper()
    }
}
