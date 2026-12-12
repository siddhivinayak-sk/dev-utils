package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UlidToolTest {
    private fun request(count: String = "1", cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(ByteArray(0), null, mapOf(UlidTool.COUNT to count), Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun tool(timestamp: Long, byte: Byte): UlidTool {
        val random = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) = bytes.fill(byte)
        }
        return UlidTool(random, Clock.fixed(Instant.ofEpochMilli(timestamp), ZoneOffset.UTC))
    }

    @Test
    fun `encodes timestamp and entropy in canonical format`() {
        val output = tool(1469922850259, 0).run(request("2")).output.toString(Charsets.UTF_8)
        assertEquals(listOf("01ARZ3NDEK0000000000000000", "01ARZ3NDEK0000000000000000"), output.lines())
        val largest = tool(0xFFFFFFFFFFFFL, 0xFF.toByte()).run(request()).output.toString(Charsets.UTF_8)
        assertEquals("7ZZZZZZZZZZZZZZZZZZZZZZZZZ", largest)
    }

    @Test
    fun `rejects invalid counts and out of range clock values`() {
        val generator = tool(0, 0)
        for (invalid in listOf("0", "1001", "abc", "")) {
            assertEquals(UlidTool.COUNT, generator.validate(request(invalid)).single().optionKey)
            assertFailsWith<IllegalArgumentException> { generator.run(request(invalid)) }
        }
        assertEquals(1000, generator.run(request("1000")).output.toString(Charsets.UTF_8).lines().size)
        assertFailsWith<IllegalArgumentException> { tool(-1, 0).run(request()) }
        assertFailsWith<IllegalArgumentException> { tool(0x1000000000000L, 0).run(request()) }
    }

    @Test
    fun `cancellation stops generation`() {
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool(0, 0).run(request(cancellation = cancelled)) }
    }

    @Test
    fun `secure random generation produces distinct canonical identifiers`() {
        val generator = UlidTool(clock = Clock.fixed(Instant.ofEpochMilli(1469922850259), ZoneOffset.UTC))
        val ids = generator.run(request("100")).output.toString(Charsets.UTF_8).lines()
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("01ARZ3NDEK[0-9A-HJKMNP-TV-Z]{16}")) })
    }
}
