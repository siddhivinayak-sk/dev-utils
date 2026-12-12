package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class JsonPathBuilderTest {
    private val tool = JsonFormatterTool()

    @Test
    fun `generated paths select every value including escaped object keys`() {
        val input = """{"":0,"a.b":{"quote\"slash\\":true},"q'":[null,{},[]],"line\nbreak":"ok","unicode\uD83D\uDE00":2}"""
        val report = mapper.readTree(tool.run(request(input, "GENERATE_PATHS")).output)
        val paths = report.get("paths")
        assertEquals(10, paths.size())
        assertEquals("$", paths[0].asString())
        val expected = listOf(input, "0", """{"quote\"slash\\":true}""", "true", "[null,{},[]]", "null", "{}", "[]", "\"ok\"", "2")
        for (index in expected.indices) {
            val expression = paths[index].asString()
            val result = tool.run(request(input, "JSONPATH", expression))
            assertEquals("1", result.details["matchCount"], expression)
            assertEquals(mapper.readTree(expected[index]), mapper.readTree(result.output), expression)
        }
    }

    @Test
    fun `root null is a definite match rather than a missing value`() {
        val result = tool.run(request("null", "JSONPATH", "$"))
        assertEquals("null", result.output.toString(Charsets.UTF_8))
        assertEquals("1", result.details["matchCount"])
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `rejects duplicate keys invalid Unicode excessive depth and oversized documents`() {
        val bad = listOf(
            """{"a":1,"a":2}""",
            """{"outer":{"x":1,"x":2}}""",
            """{"\uD800":1}""",
            (0..10_000).joinToString(",", "[", "]"),
            "[".repeat(130) + "0" + "]".repeat(130),
            " ".repeat(1024 * 1024 + 1)
        )
        for (input in bad) {
            val request = request(input, "GENERATE_PATHS")
            assertTrue(tool.validate(request).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request) }
        }
    }

    @Test
    fun `bounds output and preserves explicit truncation`() {
        val input = (0..200).joinToString(",", "[", "]")
        val result = tool.run(request(input, "GENERATE_PATHS"))
        val report = mapper.readTree(result.output)
        assertEquals(200, report.get("paths").size())
        assertTrue(report.get("truncated").asBoolean())
        assertTrue(result.warnings.isNotEmpty())
        val longKey = "{\"" + "k".repeat(2048) + "\":1}"
        assertFailsWith<IllegalArgumentException> { tool.run(request(longKey, "GENERATE_PATHS")) }
    }

    @Test
    fun `honors cancellation`() {
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("{}", "GENERATE_PATHS", cancellation = token)) }
    }

    private fun request(
        input: String, mode: String, path: String = "$", cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input.toByteArray(), null, mapOf("mode" to mode, "jsonPath" to path), Charsets.UTF_8,
        cancellation, ProgressSink.IGNORED)

    companion object {
        private val mapper = JsonMapper()
    }
}
