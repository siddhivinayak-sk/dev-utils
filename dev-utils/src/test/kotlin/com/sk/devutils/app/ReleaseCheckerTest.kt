package com.sk.devutils.app

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReleaseCheckerTest {
    @Test
    fun `compares stable and prerelease versions according to semver`() {
        assertTrue(ReleaseVersion.parse("1.2.0") > ReleaseVersion.parse("1.2.0-rc.2"))
        assertTrue(ReleaseVersion.parse("1.2.0-rc.10") > ReleaseVersion.parse("1.2.0-rc.2"))
        assertEquals(0, ReleaseVersion.parse("1.2.0+build.1").compareTo(ReleaseVersion.parse("1.2.0+build.2")))
        assertFailsWith<IllegalArgumentException> { ReleaseVersion.parse("1.2.0-rc.02") }
    }

    @Test
    fun `returns official validated release and identifies new versions`() {
        val result = ReleaseChecker("1.0.0") { """{"tag_name":"dev-utils-v1.1.0"}""" }.check()
        assertTrue(result.updateAvailable)
        assertEquals("1.1.0", result.latest)
        assertEquals("https://github.com/siddhivinayak-sk/dev-utils/releases/tag/dev-utils-v1.1.0", result.releaseUrl)
        assertFalse(ReleaseChecker("1.1.0") { """{"tag_name":"dev-utils-v1.1.0"}""" }.check().updateAvailable)
    }

    @Test
    fun `rejects invalid responses and unrelated tags`() {
        assertFailsWith<IOException> { ReleaseChecker("1.0.0") { "not-json" }.check() }
        assertFailsWith<IOException> { ReleaseChecker("1.0.0") { """{"tag_name":"other-v2.0.0"}""" }.check() }
        assertFailsWith<IOException> { ReleaseChecker("1.0.0") { """{"tag_name":"dev-utils-v2.0.0/evil"}""" }.check() }
    }

    @Test
    fun `http fetch accepts successful responses and rejects failures redirects and oversized responses`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val response = """{"tag_name":"dev-utils-v1.1.0"}"""
        server.createContext("/success") { exchange ->
            val body = response.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/failure") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/success")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/large") { exchange ->
            val body = ByteArray(1_048_577) { 'x'.code.toByte() }
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.address.port}"
            assertEquals(response, ReleaseChecker.fetchLatest(URI.create("$root/success")))
            assertFailsWith<IOException> { ReleaseChecker.fetchLatest(URI.create("$root/failure")) }
            assertFailsWith<IOException> { ReleaseChecker.fetchLatest(URI.create("$root/redirect")) }
            assertFailsWith<IOException> { ReleaseChecker.fetchLatest(URI.create("$root/large")) }
        } finally {
            server.stop(0)
        }
    }
}
