package com.sk.devutils.util.http.stream

import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpSafetyHook
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

enum class StreamState { IDLE, CONNECTING, OPEN, CLOSING, CLOSED, FAILED, NO_STREAM }

data class WebSocketConfig(
    val uri: URI,
    val headers: Map<String, String> = emptyMap(),
    val subprotocols: List<String> = emptyList(),
    val hasCredentials: Boolean = false,
    val maxMessageBytes: Long = DEFAULT_MAX_MESSAGE_BYTES,
    val pingIntervalSeconds: Long = 0,
    val reconnect: Boolean = false,
    val reconnectDelay: Duration = Duration.ofSeconds(DEFAULT_RECONNECT_SECONDS),
    val maxReconnectAttempts: Int = DEFAULT_RECONNECT_ATTEMPTS,
    val logCapacity: Int = StreamLog.DEFAULT_CAPACITY,
    val closeTimeout: Duration = Duration.ofSeconds(DEFAULT_CLOSE_SECONDS)
) {
    companion object {
        const val DEFAULT_MAX_MESSAGE_BYTES = 10L * 1024 * 1024
        const val DEFAULT_RECONNECT_SECONDS = 3L
        const val DEFAULT_RECONNECT_ATTEMPTS = 5
        const val DEFAULT_CLOSE_SECONDS = 5L
    }
}

data class WebSocketHandshake(
    val requestHeaders: Map<String, String>,
    val status: Int?,
    val responseHeaders: Map<String, List<String>>,
    val subprotocol: String?
)

data class WebSocketCloseInfo(
    val code: Int,
    val meaning: String,
    val reason: String,
    val handshakeCompleted: Boolean
)

object WebSocketCloseCodes {
    private val meanings = mapOf(
        1000 to "Normal closure",
        1001 to "Going away",
        1002 to "Protocol error",
        1003 to "Unsupported data",
        1005 to "No status received",
        1006 to "Abnormal closure",
        1007 to "Invalid frame payload data",
        1008 to "Policy violation",
        1009 to "Message too big",
        1010 to "Mandatory extension",
        1011 to "Internal error",
        1012 to "Service restart",
        1013 to "Try again later",
        1014 to "Bad gateway",
        1015 to "TLS handshake failure"
    )

    fun meaning(code: Int): String = meanings[code] ?: when (code) {
        in PRIVATE_FROM..PRIVATE_TO -> "Private use"
        in REGISTERED_FROM..REGISTERED_TO -> "Registered by IANA"
        else -> "Unknown"
    }

    private const val REGISTERED_FROM = 3000
    private const val REGISTERED_TO = 3999
    private const val PRIVATE_FROM = 4000
    private const val PRIVATE_TO = 4999
}

class WebSocketSession(
    private val core: HttpClientCore,
    val config: WebSocketConfig,
    private val hook: HttpSafetyHook = HttpSafetyHook.DENY,
    val log: StreamLog = StreamLog(config.logCapacity)
) : AutoCloseable {
    private val lock = Any()
    private val pings = HashMap<String, Long>()
    private var socket: WebSocket? = null
    private var generation = 0
    private var closeSent = false
    private var closeReceived = false
    private var userClosed = false
    private var pingTask: ScheduledFuture<*>? = null
    private var closedLatch = CountDownLatch(1)

    @Volatile
    var state: StreamState = StreamState.IDLE
        private set

    @Volatile
    var handshake: WebSocketHandshake? = null
        private set

    @Volatile
    var closeInfo: WebSocketCloseInfo? = null
        private set

    @Volatile
    var lastPingMillis: Long? = null
        private set

    val subprotocol: String? get() = handshake?.subprotocol

    fun connect(): WebSocketHandshake {
        synchronized(lock) {
            check(state == StreamState.IDLE || state == StreamState.CLOSED || state == StreamState.FAILED) {
                "The session is already active"
            }
            userClosed = false
            closeInfo = null
        }
        return open()
    }

    private fun open(): WebSocketHandshake {
        val id: Int
        synchronized(lock) {
            generation++
            id = generation
            state = StreamState.CONNECTING
            closeSent = false
            closeReceived = false
            closedLatch = CountDownLatch(1)
        }
        val request = CoreRequest(config.uri, "GET", config.headers, null, config.hasCredentials)
        val requestHeaders = LinkedHashMap(config.headers).also {
            if (config.subprotocols.isNotEmpty()) it["Sec-WebSocket-Protocol"] = config.subprotocols.joinToString(", ")
        }
        log.add(StreamDirection.LOCAL, StreamKind.INFO, "Connecting to ${config.uri}".toByteArray(StandardCharsets.UTF_8))
        val future = try {
            core.openWebSocket(request, config.subprotocols, Listener(id), hook)
        } catch (e: HttpCoreException) {
            fail(e.message ?: "Connection refused")
            throw e
        }
        val ws = try {
            future.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause ?: e
            val response = (cause as? WebSocketHandshakeException)?.response
            val status = response?.statusCode()
            handshake = WebSocketHandshake(requestHeaders, status, response?.headers()?.map().orEmpty(), null)
            fail("Handshake failed: ${cause.message ?: cause.javaClass.simpleName}")
            throw HttpCoreException(HttpCoreException.Kind.IO, cause.message ?: cause.javaClass.simpleName, cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("Connection was interrupted")
            throw HttpCoreException(HttpCoreException.Kind.IO, "The connection was interrupted", e)
        }
        val result = WebSocketHandshake(requestHeaders, SWITCHING_PROTOCOLS, emptyMap(), ws.subprotocol?.takeIf { it.isNotEmpty() })
        synchronized(lock) {
            socket = ws
            handshake = result
            if (state == StreamState.CONNECTING) state = StreamState.OPEN
            schedulePing()
        }
        log.add(
            StreamDirection.LOCAL,
            StreamKind.INFO,
            "Connected, subprotocol=${result.subprotocol ?: "none"}".toByteArray(StandardCharsets.UTF_8)
        )
        return result
    }

    fun sendText(text: String): Boolean {
        val ws = requireOpen()
        ws.sendText(text, true).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        log.add(StreamDirection.SENT, StreamKind.TEXT, text.toByteArray(StandardCharsets.UTF_8))
        return true
    }

    fun sendBinary(bytes: ByteArray): Boolean {
        val ws = requireOpen()
        ws.sendBinary(ByteBuffer.wrap(bytes), true).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        log.add(StreamDirection.SENT, StreamKind.BINARY, bytes, binary = true)
        return true
    }

    fun sendBinaryHex(hex: String): Boolean = sendBinary(BinaryInput.hex(hex))

    fun sendBinaryBase64(text: String): Boolean = sendBinary(BinaryInput.base64(text))

    fun sendPing(payload: ByteArray = ByteArray(0)): Boolean {
        require(payload.size <= MAX_CONTROL_PAYLOAD) { "A ping payload is at most $MAX_CONTROL_PAYLOAD bytes" }
        val ws = requireOpen()
        val key = Base64.getEncoder().encodeToString(payload)
        synchronized(lock) { pings[key] = System.nanoTime() }
        ws.sendPing(ByteBuffer.wrap(payload)).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        log.add(StreamDirection.SENT, StreamKind.PING, payload, binary = true)
        return true
    }

    fun sendClose(code: Int = NORMAL_CLOSURE, reason: String = ""): Boolean {
        val ws: WebSocket
        synchronized(lock) {
            userClosed = true
            pingTask?.cancel(false)
            ws = socket ?: return false
            if (closeSent) return false
            closeSent = true
            if (state == StreamState.OPEN) state = StreamState.CLOSING
        }
        return try {
            ws.sendClose(code, reason).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            log.add(StreamDirection.SENT, StreamKind.CLOSE, closePayload(code, reason), label = code.toString())
            true
        } catch (e: java.util.concurrent.ExecutionException) {
            log.info("Close failed: ${e.cause?.message ?: e.message}")
            false
        } catch (e: java.util.concurrent.TimeoutException) {
            log.info("Close failed: ${e.message ?: "timeout"}")
            false
        }
    }

    fun disconnect() {
        sendClose()
        if (synchronized(lock) { socket == null }) {
            abort()
            return
        }
        val latch = synchronized(lock) { closedLatch }
        val closed = try {
            latch.await(config.closeTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!closed) abort()
    }

    fun abort() {
        val ws: WebSocket?
        synchronized(lock) {
            userClosed = true
            generation++
            pingTask?.cancel(false)
            ws = socket
            socket = null
        }
        ws?.abort()
        synchronized(lock) {
            if (state != StreamState.CLOSED && state != StreamState.FAILED) {
                state = StreamState.CLOSED
                if (closeInfo == null) closeInfo = WebSocketCloseInfo(ABNORMAL_CLOSURE, WebSocketCloseCodes.meaning(ABNORMAL_CLOSURE), "", false)
            }
            closedLatch.countDown()
        }
    }

    fun awaitClosed(timeoutMillis: Long): Boolean {
        val latch = synchronized(lock) { closedLatch }
        return latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
    }

    override fun close() = disconnect()

    private fun requireOpen(): WebSocket = synchronized(lock) {
        check(state == StreamState.OPEN) { "The WebSocket is not open" }
        socket ?: error("The WebSocket is not open")
    }

    private fun fail(message: String) {
        synchronized(lock) {
            state = StreamState.FAILED
            closedLatch.countDown()
        }
        log.add(StreamDirection.LOCAL, StreamKind.INFO, message.toByteArray(StandardCharsets.UTF_8), label = "error")
    }

    private fun schedulePing() {
        pingTask?.cancel(false)
        val interval = config.pingIntervalSeconds
        if (interval <= 0) return
        pingTask = SCHEDULER.scheduleAtFixedRate({
            runCatching { sendPing() }
        }, interval, interval, TimeUnit.SECONDS)
    }

    private fun closePayload(code: Int, reason: String): ByteArray =
        (code.toString() + if (reason.isEmpty()) "" else " $reason").toByteArray(StandardCharsets.UTF_8)

    private fun connectionEnded(id: Int, code: Int, reason: String, completed: Boolean) {
        val reconnect: Boolean
        synchronized(lock) {
            if (id != generation) return
            pingTask?.cancel(false)
            socket = null
            closeInfo = WebSocketCloseInfo(code, WebSocketCloseCodes.meaning(code), reason, completed)
            state = StreamState.CLOSED
            reconnect = config.reconnect && !userClosed
            closedLatch.countDown()
        }
        log.add(
            StreamDirection.LOCAL,
            StreamKind.INFO,
            "Closed: $code ${WebSocketCloseCodes.meaning(code)} reason='$reason' handshakeCompleted=$completed"
                .toByteArray(StandardCharsets.UTF_8)
        )
        if (reconnect) SCHEDULER.execute { reconnectLoop() }
    }

    private fun reconnectLoop() {
        var attempt = 1
        while (attempt <= config.maxReconnectAttempts) {
            try {
                Thread.sleep(config.reconnectDelay.toMillis())
            } catch (_: InterruptedException) {
                return
            }
            if (synchronized(lock) { userClosed }) return
            log.add(
                StreamDirection.LOCAL,
                StreamKind.INFO,
                "Reconnect attempt $attempt of ${config.maxReconnectAttempts}".toByteArray(StandardCharsets.UTF_8),
                label = "reconnect"
            )
            try {
                open()
                return
            } catch (e: HttpCoreException) {
                log.info("Reconnect attempt $attempt failed: ${e.message}")
            }
            attempt++
        }
        log.info("Reconnect gave up after ${config.maxReconnectAttempts} attempts")
    }

    private inner class Listener(private val id: Int) : WebSocket.Listener {
        private val text = StringBuilder()
        private val binary = ByteArrayOutputStream()
        private var binaryBytes = 0L
        private var textBytes = 0L
        private var tooBig = false

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            if (!tooBig) {
                textBytes += data.toString().toByteArray(StandardCharsets.UTF_8).size
                if (textBytes > config.maxMessageBytes) {
                    exceeded(webSocket, textBytes)
                    text.setLength(0)
                } else {
                    text.append(data)
                }
            }
            if (last) {
                if (!tooBig) {
                    val value = text.toString().toByteArray(StandardCharsets.UTF_8)
                    log.add(StreamDirection.RECEIVED, StreamKind.TEXT, value)
                }
                text.setLength(0)
                textBytes = 0
                tooBig = false
            }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            if (!tooBig) {
                binaryBytes += data.remaining()
                if (binaryBytes > config.maxMessageBytes) {
                    exceeded(webSocket, binaryBytes)
                    binary.reset()
                } else {
                    val chunk = ByteArray(data.remaining())
                    data.get(chunk)
                    binary.write(chunk)
                }
            }
            if (last) {
                if (!tooBig) log.add(StreamDirection.RECEIVED, StreamKind.BINARY, binary.toByteArray(), binary = true)
                binary.reset()
                binaryBytes = 0
                tooBig = false
            }
            webSocket.request(1)
            return null
        }

        private fun exceeded(webSocket: WebSocket, size: Long) {
            tooBig = true
            log.add(
                StreamDirection.LOCAL,
                StreamKind.INFO,
                "Message exceeds ${config.maxMessageBytes} bytes (at least $size bytes received), closing with 1009"
                    .toByteArray(StandardCharsets.UTF_8),
                label = "error"
            )
            val send = synchronized(lock) {
                val first = !closeSent
                closeSent = true
                userClosed = true
                first
            }
            if (send) {
                webSocket.sendClose(MESSAGE_TOO_BIG, "Message too big").whenComplete { _, error ->
                    if (error != null) {
                        log.info("Close frame 1009 could not be sent: ${error.message ?: error.javaClass.simpleName}")
                        synchronized(lock) {
                            closeInfo = WebSocketCloseInfo(
                                MESSAGE_TOO_BIG,
                                WebSocketCloseCodes.meaning(MESSAGE_TOO_BIG),
                                "Message too big",
                                false
                            )
                        }
                        abort()
                    }
                }
                log.add(StreamDirection.SENT, StreamKind.CLOSE, closePayload(MESSAGE_TOO_BIG, "Message too big"), label = "1009")
            }
        }

        override fun onPing(webSocket: WebSocket, message: ByteBuffer): CompletionStage<*>? {
            val payload = ByteArray(message.remaining())
            message.get(payload)
            log.add(StreamDirection.RECEIVED, StreamKind.PING, payload, binary = true)
            webSocket.sendPong(ByteBuffer.wrap(payload))
            log.add(StreamDirection.SENT, StreamKind.PONG, payload, binary = true)
            webSocket.request(1)
            return null
        }

        override fun onPong(webSocket: WebSocket, message: ByteBuffer): CompletionStage<*>? {
            val payload = ByteArray(message.remaining())
            message.get(payload)
            val key = Base64.getEncoder().encodeToString(payload)
            val started = synchronized(lock) { pings.remove(key) }
            val label = started?.let {
                val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - it)
                lastPingMillis = millis
                "$millis ms"
            }
            log.add(StreamDirection.RECEIVED, StreamKind.PONG, payload, label = label, binary = true)
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            log.add(StreamDirection.RECEIVED, StreamKind.CLOSE, closePayload(statusCode, reason), label = statusCode.toString())
            val send = synchronized(lock) {
                closeReceived = true
                val first = !closeSent
                closeSent = true
                if (state == StreamState.OPEN) state = StreamState.CLOSING
                first
            }
            if (send) {
                webSocket.sendClose(statusCode.takeIf { it != NO_STATUS } ?: NORMAL_CLOSURE, "")
                log.add(StreamDirection.SENT, StreamKind.CLOSE, closePayload(statusCode, ""), label = statusCode.toString())
            }
            connectionEnded(id, statusCode, reason, true)
            return CompletableFuture.completedFuture(null)
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            log.add(
                StreamDirection.LOCAL,
                StreamKind.INFO,
                "Error: ${error.message ?: error.javaClass.simpleName}".toByteArray(StandardCharsets.UTF_8),
                label = "error"
            )
            val tooBigClose = synchronized(lock) { closeSent && userClosed && state != StreamState.CLOSED }
            connectionEnded(id, if (tooBigClose) MESSAGE_TOO_BIG else ABNORMAL_CLOSURE, error.message.orEmpty(), false)
        }
    }

    companion object {
        const val NORMAL_CLOSURE = 1000
        const val MESSAGE_TOO_BIG = 1009
        const val ABNORMAL_CLOSURE = 1006
        private const val NO_STATUS = 1005
        private const val SWITCHING_PROTOCOLS = 101
        private const val MAX_CONTROL_PAYLOAD = 125
        private const val SEND_TIMEOUT_SECONDS = 30L

        private val SCHEDULER = ScheduledThreadPoolExecutor(2) { task ->
            Thread(task, "ws-session").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

object BinaryInput {
    fun hex(text: String): ByteArray {
        val clean = text.filterNot { it.isWhitespace() || it == ':' }.removePrefix("0x")
        require(clean.length % 2 == 0 && clean.all { it in "0123456789abcdefABCDEF" }) { "Invalid hexadecimal input" }
        return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(HEX_RADIX).toByte() }
    }

    fun base64(text: String): ByteArray = try {
        Base64.getMimeDecoder().decode(text.trim())
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid Base64 input", e)
    }

    private const val HEX_RADIX = 16
}
