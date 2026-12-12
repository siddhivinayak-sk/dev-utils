package com.sk.devutils.util.version

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SemanticVersionToolTest {
    private val tool = SemanticVersionTool()

    private fun request(input: String, options: Map<String, String> = emptyMap(),
                        cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `compares official prerelease precedence sequence and ignores build metadata`() {
        val ordered = listOf("1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta",
            "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0")
        for ((left, right) in ordered.zipWithNext()) {
            val result = tool.run(request(left, mapOf("action" to "Compare", "other" to right)))
            assertEquals("-1", result.details["comparison"], "$left $right")
        }
        val equal = tool.run(request("1.2.3+one", mapOf("action" to "Compare", "other" to "1.2.3+two")))
        assertEquals("0", equal.details["comparison"])
        val large = tool.run(request("999999999999999999999.0.0", mapOf("action" to "Compare", "other" to "100.0.0")))
        assertEquals("1", large.details["comparison"])
    }

    @Test
    fun `increments numeric components and can release a prerelease without incrementing`() {
        val input = "1.2.3-rc.1+build.2"
        for ((component, expected) in listOf("Major" to "2.0.0", "Minor" to "1.3.0", "Patch" to "1.2.4")) {
            val result = tool.run(request(input, mapOf("action" to "Increment", "component" to component)))
            assertEquals(expected, result.output.toString(Charsets.UTF_8))
        }
        assertEquals("1.2.3", tool.run(request(input, mapOf("action" to "Release"))).output.toString(Charsets.UTF_8))
        val inspected = tool.run(request(input))
        assertEquals("rc.1", inspected.details["prerelease"])
        assertEquals("build.2", inspected.details["build"])
    }

    @Test
    fun `rejects invalid versions actions and comparison inputs`() {
        for (invalid in listOf("", "v1.2.3", "1.2", "01.2.3", "1.2.3-rc.01", "1.2.3+", "1.2.3 || 2.0.0", "1".repeat(257))) {
            assertTrue(tool.validate(request(invalid)).isNotEmpty(), invalid)
        }
        assertTrue(tool.validate(request("1.2.3", mapOf("action" to "Compare"))).isNotEmpty())
        assertTrue(tool.validate(request("1.2.3", mapOf("action" to "invalid"))).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("1.2.3", cancellation = cancelled)) }
    }
}
