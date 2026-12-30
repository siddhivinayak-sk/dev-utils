package com.sk.devutils.util.http.stream

import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpSafetyHook
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class StreamSessionsTest {

    private lateinit var http: HttpServer
    private lateinit var ws: MiniWebSocketServer
    private val core = HttpClientCore(
        HttpClientSettings(version = HttpClient.Version.HTTP_1_1, guardPrivateAddresses = false)
    )

    @BeforeEach
    fun start() {
        http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        http.createContext("/sse") { ex ->
            val last = ex.requestHeaders.getFirst("Last-Event-ID")
            val accept = ex.requestHeaders.getFirst("Accept")
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            val text = if (last == null) {
                "retry: 50\nid: 2\nevent: tick\ndata: a\ndata: b\n\n: comment\n\n"
            } else {
                "id: ${last.toInt() + 1}\ndata: resumed:$last accept=$accept\n\n"
            }
            ex.responseBody.use { it.write(text.toByteArray()) }
        }
        http.createContext("/plain") { ex ->
            ex.responseHeaders.add("Content-Type", "text/plain")
            val body = "nope".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        http.start()
        ws = MiniWebSocketServer()
    }

    @AfterEach
    fun stop() {
        http.stop(0)
        ws.close()
    }

    private fun httpUri(path: String) = URI("http://127.0.0.1:${http.address.port}$path")

    private fun wsUri() = URI("ws://127.0.0.1:${ws.port}/")

    private fun awaitTrue(timeoutMillis: Long = WAIT_MILLIS, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(POLL_MILLIS)
        assertTrue(condition(), "condition not reached in time")
    }

    @Test
    fun `parser handles fields, comments, line endings and split chunks`() {
        val parser = SseEventParser()
        val events = parser.feed(": hi\r\nevent: x\r\nda") + parser.feed("ta: 1\r\ndata:2\r\nid: 7\r\nretry: 99\r\n\r\ndata\n\n")
        assertEquals(2, events.size)
        assertEquals(SseEvent("x", "1\n2", "7", 99, events[0].timestampMillis), events[0])
        assertEquals("", events[1].data)
        assertEquals("7", parser.lastEventId)
        assertEquals(99L, parser.retryMillis)
    }

    @Test
    fun `formatted events parse back to equal events`() {
        val events = listOf(
            SseEvent("message", "one", null, null),
            SseEvent("update", "line1\nline2", "42", 1500),
            SseEvent("message", " leading space", "", null)
        )
        val parsed = SseEventParser.parse(SseEventFormatter.format(events)).map { it.copy(timestampMillis = 0) }
        assertEquals(events, parsed)
    }

    @Test
    fun `oversized event stops the parser`() {
        val parser = SseEventParser(maxEventChars = 10)
        org.junit.jupiter.api.assertThrows<StreamLimitException> { parser.feed("data: 0123456789abcdef") }
    }

    @Test
    fun `log is capped and filterable and exports json`() {
        val log = StreamLog(capacity = 3)
        repeat(5) { log.add(StreamDirection.SENT, StreamKind.TEXT, "m$it".toByteArray()) }
        log.add(StreamDirection.RECEIVED, StreamKind.PING, ByteArray(1), binary = true)
        assertEquals(3, log.size())
        assertEquals(1, log.filter(StreamLogFilter(kinds = setOf(StreamKind.PING))).size)
        assertEquals(listOf(0), log.search("M3"))
        assertTrue(log.export(StreamExportFormat.JSON).contains("\"type\" : \"ping\""))
        assertTrue(log.export(StreamExportFormat.TEXT).contains("sent text"))
    }

    @Test
    fun `sse session sends accept and resumes with Last-Event-ID`() {
        val session = SseSession(
            core,
            SseConfig(httpUri("/sse"), reconnect = true, maxReconnectAttempts = 1),
            HttpSafetyHook.ALLOW
        )
        session.start()
        assertTrue(session.awaitDone(WAIT_MILLIS))
        val events = session.log.filter(StreamLogFilter(kinds = setOf(StreamKind.EVENT)))
        assertEquals(2, events.size)
        assertEquals("tick", events[0].label)
        assertEquals("a\nb", events[0].text())
        assertEquals(50L, events[0].retry)
        assertEquals("resumed:2 accept=text/event-stream", events[1].text())
        assertEquals("3", session.lastEventId)
    }

    @Test
    fun `sse session accepts an initial Last-Event-ID`() {
        val session = SseSession(core, SseConfig(httpUri("/sse"), initialLastEventId = "10"), HttpSafetyHook.ALLOW)
        session.start()
        assertTrue(session.awaitDone(WAIT_MILLIS))
        assertTrue(session.log.snapshot().any { it.kind == StreamKind.EVENT && it.text().startsWith("resumed:10") })
    }

    @Test
    fun `non event stream response is shown and not treated as a stream`() {
        val session = SseSession(core, SseConfig(httpUri("/plain"), reconnect = true), HttpSafetyHook.ALLOW)
        session.start()
        assertTrue(session.awaitDone(WAIT_MILLIS))
        assertEquals(StreamState.NO_STREAM, session.state)
        assertEquals(200, session.nonStream?.status)
        assertEquals("nope", session.nonStream?.body?.asText())
        session.clearLog()
        assertEquals(null, session.nonStream)
        assertEquals(0, session.log.size())
    }

    @Test
    fun `websocket echoes with negotiated subprotocol and logs frames`() {
        val session = WebSocketSession(
            core,
            WebSocketConfig(wsUri(), subprotocols = listOf("chat", "other")),
            HttpSafetyHook.ALLOW
        )
        val handshake = session.connect()
        assertEquals("chat", handshake.subprotocol)
        session.sendText("hello")
        session.sendBinaryHex("0a ff")
        awaitTrue { session.log.snapshot().count { it.direction == StreamDirection.RECEIVED } >= 2 }
        val received = session.log.snapshot().filter { it.direction == StreamDirection.RECEIVED }
        assertEquals("echo:hello", received[0].text())
        assertEquals(StreamKind.BINARY, received[1].kind)
        assertTrue(received[1].timestampMillis > 0)
        session.disconnect()
        assertEquals(StreamState.CLOSED, session.state)
        assertEquals(WebSocketCloseInfo(1000, "Normal closure", "", true), session.closeInfo)
    }

    @Test
    fun `server ping is answered with pong and client ping measures round trip`() {
        val session = WebSocketSession(core, WebSocketConfig(wsUri()), HttpSafetyHook.ALLOW)
        session.connect()
        session.sendText("ping-me")
        awaitTrue { session.log.snapshot().any { it.kind == StreamKind.PONG && it.direction == StreamDirection.SENT } }
        assertTrue(ws.pongs.contains("hi"))
        session.sendPing("x".toByteArray())
        awaitTrue { session.lastPingMillis != null }
        session.disconnect()
    }

    @Test
    fun `server close reports code reason and completed handshake`() {
        val session = WebSocketSession(core, WebSocketConfig(wsUri()), HttpSafetyHook.ALLOW)
        session.connect()
        session.sendText("bye")
        assertTrue(session.awaitClosed(WAIT_MILLIS))
        val info = session.closeInfo!!
        assertEquals(4001, info.code)
        assertEquals("Private use", info.meaning)
        assertEquals("done", info.reason)
        assertTrue(info.handshakeCompleted)
    }

    @Test
    fun `message above the limit closes with 1009`() {
        val session = WebSocketSession(core, WebSocketConfig(wsUri(), maxMessageBytes = 1000), HttpSafetyHook.ALLOW)
        session.connect()
        session.sendText("big")
        assertTrue(session.awaitClosed(WAIT_MILLIS), "not closed")
        assertEquals(1009, session.closeInfo?.code)
        assertEquals(StreamState.CLOSED, session.state)
        assertNull(session.log.snapshot().firstOrNull { it.kind == StreamKind.TEXT && it.direction == StreamDirection.RECEIVED })
    }

    @Test
    fun `reconnect after an unexpected closure is recorded`() {
        val session = WebSocketSession(
            core,
            WebSocketConfig(wsUri(), reconnect = true, reconnectDelay = Duration.ofMillis(50), maxReconnectAttempts = 3),
            HttpSafetyHook.ALLOW
        )
        session.connect()
        session.sendText("drop")
        awaitTrue { session.log.snapshot().any { it.label == "reconnect" } }
        awaitTrue { session.state == StreamState.OPEN }
        session.disconnect()
    }

    private class MiniWebSocketServer : AutoCloseable {
        private val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort
        val pongs = CopyOnWriteArrayList<String>()
        val clientCloseCodes = CopyOnWriteArrayList<Int>()
        private val sockets = CopyOnWriteArrayList<Socket>()

        init {
            Thread {
                while (!server.isClosed) {
                    val socket = try {
                        server.accept()
                    } catch (_: java.io.IOException) {
                        break
                    }
                    sockets += socket
                    Thread { serve(socket) }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
        }

        private fun serve(socket: Socket) {
            try {
                val input = DataInputStream(socket.getInputStream())
                val output = socket.getOutputStream()
                val headers = readHeaders(input)
                val key = headers["sec-websocket-key"] ?: return
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray())
                )
                val protocol = headers["sec-websocket-protocol"]?.split(',')?.first()?.trim()
                val response = StringBuilder("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n")
                response.append("Sec-WebSocket-Accept: $accept\r\n")
                if (protocol != null) response.append("Sec-WebSocket-Protocol: $protocol\r\n")
                response.append("\r\n")
                output.write(response.toString().toByteArray())
                output.flush()
                loop(input, output, socket)
            } catch (_: java.io.IOException) {
            }
        }

        private fun loop(input: DataInputStream, output: OutputStream, socket: Socket) {
            while (true) {
                val first = input.read()
                if (first < 0) return
                val opcode = first and 0x0f
                val payload = readPayload(input)
                when (opcode) {
                    OP_TEXT -> when (val text = String(payload, StandardCharsets.UTF_8)) {
                        "ping-me" -> frame(output, OP_PING, "hi".toByteArray())
                        "bye" -> frame(output, OP_CLOSE, closeBody(4001, "done"))
                        "big" -> frame(output, OP_TEXT, ByteArray(BIG) { 'a'.code.toByte() })
                        "drop" -> {
                            socket.close()
                            return
                        }
                        else -> frame(output, OP_TEXT, "echo:$text".toByteArray())
                    }
                    OP_BINARY -> frame(output, OP_BINARY, payload)
                    OP_PING -> frame(output, OP_PONG, payload)
                    OP_PONG -> pongs += String(payload)
                    OP_CLOSE -> {
                        if (payload.size >= 2) clientCloseCodes += ((payload[0].toInt() and 0xff) shl 8) or (payload[1].toInt() and 0xff)
                        if (payload.size >= 2) frame(output, OP_CLOSE, payload.copyOf(2))
                        socket.close()
                        return
                    }
                }
            }
        }

        private fun closeBody(code: Int, reason: String): ByteArray =
            byteArrayOf((code shr 8).toByte(), code.toByte()) + reason.toByteArray()

        private fun readPayload(input: DataInputStream): ByteArray {
            val second = input.read()
            val masked = second and 0x80 != 0
            var length = (second and 0x7f).toLong()
            if (length == 126L) length = input.readUnsignedShort().toLong()
            if (length == 127L) length = input.readLong()
            val mask = ByteArray(4)
            if (masked) input.readFully(mask)
            val data = ByteArray(length.toInt())
            input.readFully(data)
            if (masked) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            return data
        }

        private fun frame(output: OutputStream, opcode: Int, payload: ByteArray) {
            val out = ByteArrayOutputStream()
            out.write(0x80 or opcode)
            when {
                payload.size < 126 -> out.write(payload.size)
                else -> {
                    out.write(126)
                    out.write(payload.size shr 8)
                    out.write(payload.size and 0xff)
                }
            }
            out.write(payload)
            synchronized(output) {
                output.write(out.toByteArray())
                output.flush()
            }
        }

        private fun readHeaders(input: InputStream): Map<String, String> {
            val map = HashMap<String, String>()
            val line = StringBuilder()
            var first = true
            while (true) {
                val ch = input.read()
                if (ch < 0) return map
                if (ch == '\n'.code) {
                    val text = line.toString().trimEnd('\r')
                    line.setLength(0)
                    if (text.isEmpty()) return map
                    if (!first) map[text.substringBefore(':').lowercase()] = text.substringAfter(':').trim()
                    first = false
                } else {
                    line.append(ch.toChar())
                }
            }
        }

        override fun close() {
            server.close()
            sockets.forEach { runCatching { it.close() } }
        }
    }

    companion object {
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val OP_TEXT = 1
        private const val OP_BINARY = 2
        private const val OP_CLOSE = 8
        private const val OP_PING = 9
        private const val OP_PONG = 10
        private const val BIG = 5000
        private const val WAIT_MILLIS = 10_000L
        private const val POLL_MILLIS = 20L
    }
}
