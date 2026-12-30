package com.sk.devutils.util.http

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HttpClientCoreTest {

    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/ok") { ex ->
            val body = "hello".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/big") { ex ->
            val body = ByteArray(BIG_SIZE)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/loop") { ex ->
            ex.responseHeaders.add("Location", "/loop")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/hop") { ex ->
            ex.responseHeaders.add("Location", "/ok")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/slow") { ex ->
            ex.sendResponseHeaders(200, 0)
            Thread.sleep(SLOW_MILLIS)
            ex.close()
        }
        server.start()
    }

    @AfterEach
    fun stop() {
        server.stop(0)
    }

    private fun core(settings: HttpClientSettings = HttpClientSettings()) =
        HttpClientCore(settings.copy(version = HttpClient.Version.HTTP_1_1))

    @Test
    fun `private address requires confirmation and is refused when denied`() {
        val error = assertThrows<HttpCoreException> {
            core().fetch(CoreRequest(URI.create("$base/ok")), HttpSafetyHook.DENY)
        }
        assertEquals(HttpCoreException.Kind.REFUSED, error.kind)
    }

    @Test
    fun `confirmed request streams the body and follows a redirect`() {
        val seen = mutableListOf<HttpWarning>()
        val result = core().fetch(CoreRequest(URI.create("$base/hop"))) { seen += it; true }
        assertArrayEquals("hello".toByteArray(), result.body)
        assertEquals(1, result.response.redirects.size)
        assertTrue(seen.single() is HttpWarning.PrivateAddress)
    }

    @Test
    fun `a request can disable redirects without overriding the client redirect policy`() {
        val client = core()
        val request = CoreRequest(URI.create("$base/hop"), followRedirects = false)
        val response = client.fetch(request, HttpSafetyHook.ALLOW)
        assertEquals(302, response.response.status)
        assertTrue(response.response.redirects.isEmpty())
        assertEquals(200, client.fetch(request.copy(followRedirects = true), HttpSafetyHook.ALLOW).response.status)
        assertEquals(302, core(HttpClientSettings(followRedirects = false))
            .fetch(request.copy(followRedirects = true), HttpSafetyHook.ALLOW).response.status)
    }

    @Test
    fun `plain http with credentials asks for confirmation`() {
        val seen = mutableListOf<HttpWarning>()
        core(HttpClientSettings(guardPrivateAddresses = false))
            .fetch(CoreRequest(URI.create("$base/ok"), hasCredentials = true)) { seen += it; true }
        assertTrue(seen.single() is HttpWarning.PlainHttpCredentials)
        val error = assertThrows<HttpCoreException> {
            core(HttpClientSettings(guardPrivateAddresses = false))
                .fetch(CoreRequest(URI.create("$base/ok"), hasCredentials = true), HttpSafetyHook.DENY)
        }
        assertEquals(HttpCoreException.Kind.REFUSED, error.kind)
    }

    @Test
    fun `response larger than the cap is rejected`() {
        val error = assertThrows<HttpCoreException> {
            core(HttpClientSettings(maxBodyBytes = BIG_SIZE / 2L)).fetch(CoreRequest(URI.create("$base/big")), HttpSafetyHook.ALLOW)
        }
        assertEquals(HttpCoreException.Kind.SIZE, error.kind)
        val sink = ByteArrayOutputStream()
        val response = core().execute(CoreRequest(URI.create("$base/big")), sink, HttpSafetyHook.ALLOW)
        assertEquals(BIG_SIZE.toLong(), response.bytesRead)
    }

    @Test
    fun `redirect loop stops at the maximum redirect count`() {
        val error = assertThrows<HttpCoreException> {
            core(HttpClientSettings(maxRedirects = 3)).fetch(CoreRequest(URI.create("$base/loop")), HttpSafetyHook.ALLOW)
        }
        assertEquals(HttpCoreException.Kind.REDIRECT, error.kind)
    }

    @Test
    fun `redirect to http is refused when redirects must stay on https`() {
        val error = assertThrows<HttpCoreException> {
            core(HttpClientSettings(httpsOnlyRedirects = true)).fetch(CoreRequest(URI.create("$base/hop")), HttpSafetyHook.ALLOW)
        }
        assertEquals(HttpCoreException.Kind.REDIRECT, error.kind)
    }

    @Test
    fun `body that outlasts the total timeout fails with a timeout`() {
        val error = assertThrows<HttpCoreException> {
            core(HttpClientSettings(totalTimeout = Duration.ofMillis(TIMEOUT_MILLIS)))
                .fetch(CoreRequest(URI.create("$base/slow")), HttpSafetyHook.ALLOW)
        }
        assertEquals(HttpCoreException.Kind.TIMEOUT, error.kind)
    }

    private companion object {
        const val BIG_SIZE = 200_000
        const val SLOW_MILLIS = 3000L
        const val TIMEOUT_MILLIS = 500L
    }
}
