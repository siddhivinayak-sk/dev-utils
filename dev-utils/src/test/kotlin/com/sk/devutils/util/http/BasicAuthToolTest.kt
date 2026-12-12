package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BasicAuthToolTest {
    private val tool = BasicAuthTool()

    private fun request(username: String, password: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(ByteArray(0), null, mapOf("username" to username, "password" to password),
            Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `generates authorization header and normalizes UTF-8 credentials`() {
        val result = tool.run(request("demo", "example"))
        assertEquals("Authorization: Basic ZGVtbzpleGFtcGxl", result.output.toString(Charsets.UTF_8))
        assertTrue(result.details.isEmpty())
        assertTrue(result.warnings.isNotEmpty())
        val unicode = tool.run(request("e\u0301", "p:ass")).output.toString(Charsets.UTF_8)
        val decoded = Base64.getDecoder().decode(unicode.removePrefix("Authorization: Basic ")).toString(Charsets.UTF_8)
        assertEquals("\u00e9:p:ass", decoded)
        assertEquals("Authorization: Basic Og==", tool.run(request("", "")).output.toString(Charsets.UTF_8))
    }

    @Test
    fun `rejects invalid credential fields without generating output`() {
        for ((username, password) in listOf(
            "a:b" to "password", "user\nname" to "password", "user" to "pass\u007fword",
            "\ud800" to "password", "user" to "x".repeat(4097)
        )) {
            assertTrue(tool.validate(request(username, password)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request(username, password)) }
        }
    }

    @Test
    fun `keeps credentials out of persisted options and honors cancellation`() {
        val options = mapOf("username" to "demo", "password" to "secret")
        val persisted = SecretOptions.persistable(tool.descriptor, options, "")
        assertFalse(persisted.values.any { it.contains("demo") || it.contains("secret") })
        assertTrue(tool.descriptor.sensitiveInput)
        assertFalse(tool.descriptor.autoRunDefault)
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("demo", "example", cancelled)) }
        assertTrue(tool.run(request("demo", "example")).output.isNotEmpty())
    }
}
