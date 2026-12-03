package com.sk.devutils.live

import com.sk.devutils.util.http.FailureStage
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.TlsOptions
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.http.stream.SseConfig
import com.sk.devutils.util.http.stream.SseSession
import com.sk.devutils.util.http.stream.StreamDirection
import com.sk.devutils.util.http.stream.StreamKind
import com.sk.devutils.util.http.stream.StreamLogFilter
import com.sk.devutils.util.http.stream.StreamState
import com.sk.devutils.util.http.stream.WebSocketConfig
import com.sk.devutils.util.http.stream.WebSocketSession
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LiveTlsLocalTest {
    private val closeables = mutableListOf<() -> Unit>()
    private val temp: Path = Files.createTempDirectory("live-tls")

    @AfterTest
    fun tearDown() {
        closeables.reversed().forEach { runCatching(it) }
        temp.toFile().deleteRecursively()
    }

    private fun HttpExchange.respond(status: Int, body: String, extra: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        extra.forEach { (name, value) -> responseHeaders.add(name, value) }
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isEmpty()) close() else responseBody.use { it.write(bytes) }
    }

    private fun httpsServer(ca: InterceptionCa, configure: (HttpsServer) -> Unit): HttpsServer {
        val server = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.httpsConfigurator = HttpsConfigurator(ca.leafContext("localhost"))
        configure(server)
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    private fun plainServer(configure: (HttpServer) -> Unit): HttpServer {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        configure(server)
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    @Test
    fun `custom trust store succeeds, default trust fails with a TLS error and TLS details are recorded`() {
        val ca = LiveSupport.newCa(temp, "server-ca")
        val https = httpsServer(ca) { it.createContext("/") { exchange -> exchange.respond(200, "secure") } }
        val url = "https://localhost:${https.address.port}/"
        val session = HttpClientSession()

        val trusted = HttpRequestModel(url = url, tls = TlsOptions(trustStore = LiveSupport.trustStoreOf(ca.certificate()!!)))
        val sent = session.send(trusted, HttpSafetyHook.ALLOW)

        val result = (sent.outcome as HttpOutcome.Success).result
        assertEquals(200, result.status)
        assertEquals("secure", result.bodyText())
        val exchange = sent.exchanges.single()
        val tls = assertNotNull(exchange.tls)
        assertTrue(tls.protocol.startsWith("TLS"), tls.protocol)
        assertTrue(tls.cipherSuite.isNotBlank())
        assertContains(listOf("h2", "http/1.1"), tls.alpn)
        assertContains(tls.certificates.first().subject, "CN=localhost")
        assertContains(tls.certificates.last().subject, "Dev Utils Interception CA")
        assertEquals(tls, session.traffic.detail(exchange.id)?.tls)
        assertEquals(tls, result.tls)
        assertContains(tls.describe(), "${tls.protocol} ${tls.cipherSuite}")
        assertContains(tls.describe(), "CN=localhost")
        LiveSupport.report("https-local", "trusted request 200 over ${tls.protocol} ${tls.cipherSuite} alpn=${tls.alpn}")
        LiveSupport.report("https-local", "server chain: ${tls.certificates.joinToString(" <- ") { it.subject }}")

        val untrusted = session.send(HttpRequestModel(url = url), HttpSafetyHook.ALLOW)

        val failure = (untrusted.outcome as HttpOutcome.Failure).failure
        assertEquals(FailureStage.TLS, failure.stage)
        assertTrue(failure.message.isNotBlank())
        assertTrue(untrusted.exchanges.single().failure!!.startsWith("TLS:"))
        LiveSupport.report("https-local", "default trust refused: ${failure.stage}: ${failure.message}")
    }

    @Test
    fun `redirect from HTTPS to HTTP is refused without contacting the plain server`() {
        val ca = LiveSupport.newCa(temp, "server-ca")
        val plainHits = AtomicInteger()
        val plain = plainServer { server ->
            server.createContext("/") { exchange ->
                plainHits.incrementAndGet()
                exchange.respond(200, "plain")
            }
        }
        val https = httpsServer(ca) { server ->
            server.createContext("/downgrade") { exchange ->
                exchange.respond(302, "", mapOf("Location" to "http://127.0.0.1:${plain.address.port}/"))
            }
        }
        val model = HttpRequestModel(
            url = "https://localhost:${https.address.port}/downgrade",
            tls = TlsOptions(trustStore = LiveSupport.trustStoreOf(ca.certificate()!!))
        )

        val outcome = HttpClientSession().send(model, HttpSafetyHook.ALLOW).outcome

        val failure = (outcome as HttpOutcome.Failure).failure
        assertEquals(FailureStage.REDIRECT, failure.stage)
        assertContains(failure.message, "HTTP is refused")
        assertEquals(0, plainHits.get())
        LiveSupport.report("https-local", "https to http redirect refused: ${failure.message}")
    }

    @Test
    fun `wss echo and SSE over TLS work with a custom trust store and fail with the default trust`() {
        val ca = LiveSupport.newCa(temp, "server-ca")
        val trusting = LiveSupport.sslContextTrusting(ca.certificate()!!)
        val https = httpsServer(ca) { server ->
            server.createContext("/events") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { out ->
                    repeat(EVENT_COUNT) {
                        out.write("id: $it\nevent: tick\ndata: n$it\n\n".toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                }
            }
        }
        val websocket = SecureEchoWebSocketServer(ca.leafContext("localhost"))
        closeables += { websocket.close() }
        val settings = HttpClientSettings(version = HttpClient.Version.HTTP_1_1, guardPrivateAddresses = false)
        val trustedCore = HttpClientCore(settings.copy(sslContext = trusting))

        val sse = SseSession(trustedCore, SseConfig(URI("https://localhost:${https.address.port}/events")), HttpSafetyHook.ALLOW)
        sse.start()
        assertTrue(sse.awaitDone(WAIT_MILLIS))
        val events = sse.log.filter(StreamLogFilter(kinds = setOf(StreamKind.EVENT)))
        assertEquals(listOf("n0", "n1", "n2"), events.map { it.text() })
        assertEquals("2", sse.lastEventId)

        val socketUri = URI("wss://localhost:${websocket.port}/")
        val session = WebSocketSession(trustedCore, WebSocketConfig(socketUri), HttpSafetyHook.ALLOW)
        session.connect()
        session.sendText("hello")
        awaitTrue { session.log.snapshot().any { it.direction == StreamDirection.RECEIVED && it.text() == "echo:hello" } }
        session.disconnect()
        assertEquals(StreamState.CLOSED, session.state)

        val untrustedSession = WebSocketSession(HttpClientCore(settings), WebSocketConfig(socketUri), HttpSafetyHook.ALLOW)
        val refused = assertFailsWith<RuntimeException> { untrustedSession.connect() }
        LiveSupport.report("wss-local", "echo over TLS ok; default trust refused: ${refused.message}")
        val untrustedSse = SseSession(HttpClientCore(settings), SseConfig(URI("https://localhost:${https.address.port}/events")), HttpSafetyHook.ALLOW)
        untrustedSse.start()
        assertTrue(untrustedSse.awaitDone(WAIT_MILLIS))
        assertEquals(StreamState.FAILED, untrustedSse.state)
        LiveSupport.report("sse-local", "3 events over TLS ok; default trust refused: ${untrustedSse.failure}")
    }

    private fun awaitTrue(timeoutMillis: Long = WAIT_MILLIS, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(POLL_MILLIS)
        assertTrue(condition(), "condition not reached in time")
    }

    private class SecureEchoWebSocketServer(context: SSLContext) : AutoCloseable {
        private val server = context.serverSocketFactory.createServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    thread(isDaemon = true) { serve(socket) }
                }
            }
        }

        private fun serve(socket: Socket) {
            socket.use {
                try {
                    val input = DataInputStream(socket.getInputStream())
                    val key = readKey(input) ?: return
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray(StandardCharsets.US_ASCII))
                    )
                    val response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $accept\r\n\r\n"
                    socket.getOutputStream().write(response.toByteArray(StandardCharsets.US_ASCII))
                    socket.getOutputStream().flush()
                    echo(input, socket)
                } catch (_: IOException) {
                }
            }
        }

        private fun readKey(input: DataInputStream): String? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val next = input.read()
                if (next < 0) return null
                head.append(next.toChar())
            }
            return head.lines().firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }?.substringAfter(':')?.trim()
        }

        private fun echo(input: DataInputStream, socket: Socket) {
            val output = socket.getOutputStream()
            while (true) {
                val opcode = input.read().takeIf { it >= 0 }?.and(OPCODE_MASK) ?: return
                val second = input.read()
                var length = (second and LENGTH_MASK).toLong()
                if (length == LENGTH_16_BITS) length = input.readUnsignedShort().toLong()
                val mask = ByteArray(MASK_BYTES)
                if (second and MASKED_BIT != 0) input.readFully(mask)
                val payload = ByteArray(length.toInt())
                input.readFully(payload)
                for (index in payload.indices) payload[index] = (payload[index].toInt() xor mask[index % MASK_BYTES].toInt()).toByte()
                if (opcode == OP_CLOSE) {
                    output.write(byteArrayOf((FIN or OP_CLOSE).toByte(), payload.size.toByte()) + payload)
                    output.flush()
                    return
                }
                val reply = "echo:${String(payload, StandardCharsets.UTF_8)}".toByteArray(StandardCharsets.UTF_8)
                output.write(byteArrayOf((FIN or OP_TEXT).toByte(), reply.size.toByte()) + reply)
                output.flush()
            }
        }

        override fun close() = server.close()

        private companion object {
            const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            const val FIN = 0x80
            const val OP_TEXT = 1
            const val OP_CLOSE = 8
            const val OPCODE_MASK = 0x0f
            const val LENGTH_MASK = 0x7f
            const val LENGTH_16_BITS = 126L
            const val MASKED_BIT = 0x80
            const val MASK_BYTES = 4
        }
    }

    private companion object {
        const val EVENT_COUNT = 3
        const val WAIT_MILLIS = 10_000L
        const val POLL_MILLIS = 20L
    }
}
