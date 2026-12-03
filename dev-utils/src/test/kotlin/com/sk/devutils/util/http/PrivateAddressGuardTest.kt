package com.sk.devutils.util.http

import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class PrivateAddressGuardTest {

    private val guard = PrivateAddressGuard { host ->
        when (host) {
            "internal.example" -> listOf(InetAddress.getByName("203.0.113.5"), InetAddress.getByName("10.1.2.3"))
            "public.example" -> listOf(InetAddress.getByName("203.0.113.5"))
            else -> throw java.net.UnknownHostException(host)
        }
    }

    @Test
    fun `literal addresses of every private class are private`() {
        listOf(
            "127.0.0.1", "169.254.1.1", "10.0.0.1", "172.16.5.5", "192.168.1.1", "0.0.0.0",
            "::1", "fe80::1", "fc00::1", "fd12:3456::1", "::", "[::1]", "::ffff:10.0.0.1"
        ).forEach { assertTrue(guard.isPrivateHost(it), it) }
    }

    @Test
    fun `public literals and unresolvable names are not private`() {
        listOf("8.8.8.8", "2001:4860:4860::8888", "public.example", "missing.example", "").forEach {
            assertFalse(guard.isPrivateHost(it), it)
        }
    }

    @Test
    fun `a host name is private when any resolved address is private`() {
        assertTrue(guard.isPrivateHost("internal.example"))
    }

    @Test
    @DisplayName("Feature: devutils-v1-1-expansion, private IPv4 ranges (Validates: Requirements 9.21, 16.24)")
    fun everyAddressInPrivateIpv4RangesIsPrivate(): Unit = runBlocking {
        val octet = Arb.int(0..255)
        checkAll(PropTestConfig(seed = 1L, iterations = 200), octet, octet, octet, Arb.int(16..31)) { a, b, c, second ->
            assertTrue(guard.isPrivateHost("10.$a.$b.$c"))
            assertTrue(guard.isPrivateHost("172.$second.$b.$c"))
            assertTrue(guard.isPrivateHost("192.168.$b.$c"))
            assertTrue(guard.isPrivateHost("127.$a.$b.$c"))
            assertTrue(guard.isPrivateHost("169.254.$b.$c"))
        }
    }
}
