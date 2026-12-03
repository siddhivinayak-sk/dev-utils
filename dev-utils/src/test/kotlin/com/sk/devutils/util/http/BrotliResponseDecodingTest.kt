package com.sk.devutils.util.http

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BrotliResponseDecodingTest {
    private lateinit var server: HttpServer
    private val acceptEncoding = AtomicReference<String?>()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/br") { exchange ->
            acceptEncoding.set(exchange.requestHeaders.getFirst("Accept-Encoding"))
            exchange.responseHeaders.add("Content-Encoding", "br")
            exchange.sendResponseHeaders(200, JSON_BROTLI.size.toLong())
            exchange.responseBody.use { it.write(JSON_BROTLI) }
        }
        server.createContext("/bomb") { exchange ->
            exchange.responseHeaders.add("Content-Encoding", "br")
            exchange.sendResponseHeaders(200, BOMB_BROTLI.size.toLong())
            exchange.responseBody.use { it.write(BOMB_BROTLI) }
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `decodes a Brotli body and leaves no undecoded encoding`() {
        val decoded = ContentDecoder.decode(JSON_BROTLI, listOf("br"), MAX_BYTES)
        assertEquals(JSON_TEXT, decoded.bytes.toString(Charsets.UTF_8))
        assertTrue(decoded.undecoded.isEmpty())
    }

    @Test
    fun `decodes stacked gzip then Brotli encodings`() {
        val decoded = ContentDecoder.decode(STACKED_BROTLI, listOf("gzip", "br"), MAX_BYTES)
        assertEquals("stacked body", decoded.bytes.toString(Charsets.UTF_8))
        assertTrue(decoded.undecoded.isEmpty())
    }

    @Test
    fun `rejects a Brotli decompression bomb above the size cap`() {
        val error = assertThrows<HttpCoreException> { ContentDecoder.decode(BOMB_BROTLI, listOf("br"), MAX_BYTES) }
        assertEquals(HttpCoreException.Kind.SIZE, error.kind)
        assertTrue(BOMB_BROTLI.size < BOMB_DECODED_SIZE / BOMB_MIN_RATIO)
    }

    @Test
    fun `accepts a Brotli body exactly at the size cap`() {
        val decoded = ContentDecoder.decode(BOMB_BROTLI, listOf("br"), BOMB_DECODED_SIZE)
        assertArrayEquals(ByteArray(BOMB_DECODED_SIZE.toInt()), decoded.bytes)
    }

    @Test
    fun `reports corrupt Brotli data as an I O failure`() {
        val corrupt = ByteArray(JSON_BROTLI.size) { 0x55 }
        val error = assertThrows<HttpCoreException> { ContentDecoder.decode(corrupt, listOf("br"), MAX_BYTES) }
        assertEquals(HttpCoreException.Kind.IO, error.kind)
    }

    @Test
    fun `advertises br and decodes the response through the executor`() {
        val executor = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
        val outcome = executor.execute(HttpRequestModel(url = "$base/br"), emptyMap(), HttpSafetyHook.ALLOW)
        val result = (outcome as HttpOutcome.Success).result
        assertEquals("gzip, deflate, br", acceptEncoding.get())
        assertEquals(JSON_TEXT, result.bodyText())
        assertArrayEquals(JSON_BROTLI, result.rawBody)
        assertTrue(result.undecodedEncodings.isEmpty())
    }

    @Test
    fun `fails the executor request when the decoded response exceeds the body limit`() {
        val executor = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
        val model = HttpRequestModel(url = "$base/bomb", options = HttpRequestOptions(maxBodyBytes = MAX_BYTES))
        val outcome = executor.execute(model, emptyMap(), HttpSafetyHook.ALLOW)
        assertTrue(outcome is HttpOutcome.Failure)
    }

    private companion object {
        const val MAX_BYTES = 1L shl 20
        const val BOMB_DECODED_SIZE = 4L shl 20
        const val BOMB_MIN_RATIO = 1000
        const val JSON_TEXT = """{"message":"Brotli response body","items":[1,2,3],"ok":true}"""
        val JSON_BROTLI: ByteArray = Base64.getDecoder().decode(
            "ix2AeyJtZXNzYWdlIjoiQnJvdGxpIHJlc3BvbnNlIGJvZHkiLCJpdGVtcyI6WzEsMiwzXSwib2siOnRydWV9Aw=="
        )
        val STACKED_BROTLI: ByteArray = Base64.getDecoder().decode("iw+AH4sIAAAAAAAACisuSUzOTk1RSMpPqQQAfA92wQwAAAAD")
        val BOMB_BROTLI: ByteArray = Base64.getDecoder().decode("m///P/gnAOKxQCD3/gc=")
    }
}
