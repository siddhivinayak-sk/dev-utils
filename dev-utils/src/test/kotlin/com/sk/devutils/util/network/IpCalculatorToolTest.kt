package com.sk.devutils.util.network

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IpCalculatorToolTest {
    private val tool = IpCalculatorTool()

    private fun request(input: String, action: String = IpCalculatorTool.CALCULATE, family: String = IpCalculatorTool.IPV4) =
        UtilityRequest(input.toByteArray(), null, mapOf(IpCalculatorTool.ACTION to action, IpCalculatorTool.FAMILY to family),
            Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    @Test
    fun `calculates ipv4 and ipv6 boundaries`() {
        val ipv4 = IpSubnet.parse("192.0.2.7/24")
        assertEquals("192.0.2.0", ipv4.first.format())
        assertEquals("192.0.2.255", ipv4.last.format())
        assertEquals("255.255.255.0", ipv4.mask.format())
        assertEquals(BigInteger.valueOf(256), ipv4.count)
        val ipv6 = IpSubnet.parse("2001:db8::1/64")
        assertEquals("2001:db8::", ipv6.first.format())
        assertEquals("2001:db8::ffff:ffff:ffff:ffff", ipv6.last.format())
        assertEquals(BigInteger.ONE.shiftLeft(64), ipv6.count)
        assertEquals("::", IpSubnet.parse("::1/0").first.format())
        assertEquals("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff", IpSubnet.parse("::1/0").last.format())
        assertEquals("::1", IpSubnet.parse("::1/128").last.format())
    }

    @Test
    fun `reports usable ipv4 endpoints for slash 31 and slash 32`() {
        val pointToPoint = tool.run(request("192.0.2.4/31")).output.toString(Charsets.UTF_8)
        val host = tool.run(request("192.0.2.4/32")).output.toString(Charsets.UTF_8)
        assertTrue(pointToPoint.contains("192.0.2.4 - 192.0.2.5"))
        assertTrue(host.contains("192.0.2.4 - 192.0.2.4"))
    }

    @Test
    fun `converts numeric and embedded ipv4 addresses`() {
        assertEquals("192.0.2.1", IpAddress.numeric("0xc0000201", 32).format())
        assertEquals("::1", IpAddress.numeric("1", 128).format())
        assertEquals("0.0.0.1", IpAddress.numeric("0x0000000000000000000000000000000001", 32).format())
        assertEquals("::ffff:192.0.2.1", IpAddress.parse("::FFFF:192.0.2.1").format())
        assertTrue(tool.run(request("0x100", IpCalculatorTool.CONVERT)).output.toString(Charsets.UTF_8).contains("0.0.1.0"))
    }

    @Test
    fun `rejects invalid addresses and unordered or oversized ranges`() {
        val invalid = listOf("localhost", "127.00.0.1", "256.0.0.1", "1::2::3", "1:2:3", "fe80::1%1", "192.0.2.1/33")
        invalid.forEach { assertTrue(tool.validate(request(it)).isNotEmpty(), it) }
        assertTrue(tool.validate(request("192.0.2.0/19", IpCalculatorTool.EXPAND)).isNotEmpty())
        assertTrue(tool.validate(request("192.0.2.2-192.0.2.1", IpCalculatorTool.EXPAND)).isNotEmpty())
        assertTrue(tool.validate(request("::1-192.0.2.1", IpCalculatorTool.EXPAND)).isNotEmpty())
        assertFalse(tool.validate(request("192.0.0.0/20", IpCalculatorTool.EXPAND)).isNotEmpty())
        assertTrue(tool.validate(request("4294967296", IpCalculatorTool.CONVERT)).isNotEmpty())
    }

    @Test
    fun `expands both address families with inclusive endpoints`() {
        assertEquals(
            "192.0.2.0\n192.0.2.1\n192.0.2.2\n192.0.2.3",
            tool.run(request("192.0.2.0/30", IpCalculatorTool.EXPAND)).output.toString(Charsets.UTF_8)
        )
        assertEquals(
            "2001:db8::1\n2001:db8::2",
            tool.run(request("2001:db8::1 - 2001:db8::2", IpCalculatorTool.EXPAND)).output.toString(Charsets.UTF_8)
        )
        val maximum = tool.run(request("192.0.0.0/20", IpCalculatorTool.EXPAND)).output.toString(Charsets.UTF_8).lines()
        assertEquals(4096, maximum.size)
        assertEquals("192.0.0.0", maximum.first())
        assertEquals("192.0.15.255", maximum.last())
    }
}
