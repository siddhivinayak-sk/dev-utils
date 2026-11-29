package com.sk.cryptoutils.mcp

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

data class SseTransportConfig(
    val advertisedHost: String,
    val port: Int,
    val endpointPath: String,
    val scheme: String = "http",
    val keepAliveSeconds: Long = 15
)

class SseTransport(
    private val config: SseTransportConfig,
    private val messageHandler: SseMessageHandler,
    private val connectionListener: SseConnectionListener = NoopConnectionListener
) {

    private val connections = ConcurrentHashMap<String, SseConnection>()
    private val messagePath = resolveMessagePath()
    private val keepAlive: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(daemonFactory("mcp-sse-keepalive"))
    private val dispatcher = Executors.newCachedThreadPool(daemonFactory("mcp-sse-dispatch"))

    init {
        val interval = config.keepAliveSeconds
        keepAlive.scheduleAtFixedRate({ pingOpenConnections() }, interval, interval, TimeUnit.SECONDS)
    }

    val endpointPath: String get() = config.endpointPath

    fun handler(): HttpHandler = HttpHandler { exchange -> route(exchange) }

    fun sessions(): List<SseSession> = connections.values.toList()

    fun broadcast(payload: String) {
        connections.values.forEach { it.deliver(payload) }
    }

    fun shutdown() {
        connections.values.toList().forEach { it.close() }
        connections.clear()
        keepAlive.shutdownNow()
        dispatcher.shutdownNow()
    }

    private fun route(exchange: HttpExchange) {
        try {
            val method = exchange.requestMethod.uppercase()
            val path = exchange.requestURI.path
            when {
                method == METHOD_GET && path == config.endpointPath -> openStream(exchange)
                method == METHOD_POST && path == messagePath -> acceptMessage(exchange)
                else -> respondStatus(exchange, STATUS_NOT_FOUND)
            }
        } catch (cause: Exception) {
            respondStatus(exchange, STATUS_SERVER_ERROR)
        }
    }

    private fun openStream(exchange: HttpExchange) {
        val sessionId = UUID.randomUUID().toString().replace("-", "")
        val headers = exchange.responseHeaders
        headers.set(HEADER_CONTENT_TYPE, CONTENT_TYPE_EVENT_STREAM)
        headers.set(HEADER_CACHE_CONTROL, "no-cache")
        headers.set(HEADER_CONNECTION, "keep-alive")
        exchange.sendResponseHeaders(STATUS_OK, CHUNKED_RESPONSE)
        val connection = SseConnection(sessionId, describeClient(exchange), exchange) { closed ->
            connections.remove(closed.sessionId)
            connectionListener.onClose(closed)
        }
        connections[sessionId] = connection
        connectionListener.onOpen(connection)
        connection.sendEvent(EVENT_ENDPOINT, messageUri(sessionId))
    }

    private fun acceptMessage(exchange: HttpExchange) {
        val sessionId = sessionFromQuery(exchange.requestURI.rawQuery)
        val connection = sessionId?.let { connections[it] }
        if (connection == null || !connection.isOpen) {
            respondStatus(exchange, STATUS_NOT_FOUND)
            return
        }
        val body = readBody(exchange)
        respondStatus(exchange, STATUS_ACCEPTED)
        dispatcher.execute { messageHandler.onMessage(connection, body) }
    }

    private fun pingOpenConnections() {
        connections.values.forEach { it.ping() }
    }

    private fun messageUri(sessionId: String): String =
        "${config.scheme}://${config.advertisedHost}:${config.port}$messagePath?session=$sessionId"

    private fun resolveMessagePath(): String {
        val base = config.endpointPath.trimEnd('/')
        return "$base/message"
    }

    private fun sessionFromQuery(rawQuery: String?): String? {
        if (rawQuery.isNullOrEmpty()) return null
        return rawQuery.split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == QUERY_SESSION }
            ?.get(1)
    }

    private fun describeClient(exchange: HttpExchange): String {
        val remote: InetSocketAddress? = exchange.remoteAddress
        if (remote == null) return "unknown"
        val host = remote.address?.hostAddress ?: remote.hostString
        return "$host:${remote.port}"
    }

    private fun readBody(exchange: HttpExchange): String =
        exchange.requestBody.use { it.readBytes().toString(StandardCharsets.UTF_8) }

    private fun respondStatus(exchange: HttpExchange, status: Int) {
        try {
            exchange.sendResponseHeaders(status, NO_RESPONSE_BODY)
        } catch (cause: IOException) {
            return
        } finally {
            exchange.close()
        }
    }

    private fun daemonFactory(name: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, name).apply { isDaemon = true }
    }

    private companion object {
        const val METHOD_GET = "GET"
        const val METHOD_POST = "POST"
        const val STATUS_OK = 200
        const val STATUS_ACCEPTED = 202
        const val STATUS_NOT_FOUND = 404
        const val STATUS_SERVER_ERROR = 500
        const val CHUNKED_RESPONSE = 0L
        const val NO_RESPONSE_BODY = -1L
        const val QUERY_SESSION = "session"
        const val HEADER_CONTENT_TYPE = "Content-Type"
        const val HEADER_CACHE_CONTROL = "Cache-Control"
        const val HEADER_CONNECTION = "Connection"
        const val CONTENT_TYPE_EVENT_STREAM = "text/event-stream; charset=utf-8"
        const val EVENT_ENDPOINT = "endpoint"
    }
}

private object NoopConnectionListener : SseConnectionListener

class SseConnection(
    override val sessionId: String,
    override val clientAddress: String,
    private val exchange: HttpExchange,
    private val onClose: (SseConnection) -> Unit
) : SseSession {

    override val openedAt: Instant = Instant.now()
    private val output: OutputStream = exchange.responseBody
    private val writeLock = Any()

    @Volatile
    private var open = true

    override val isOpen: Boolean get() = open

    override fun deliver(payload: String) = sendEvent(EVENT_MESSAGE, payload)

    override fun sendEvent(name: String, data: String) {
        synchronized(writeLock) {
            if (!open) return
            writeOrClose(encodeFrame(name, data))
        }
    }

    fun ping() {
        synchronized(writeLock) {
            if (!open) return
            writeOrClose(KEEP_ALIVE_FRAME)
        }
    }

    override fun close() {
        synchronized(writeLock) { closeLocked() }
    }

    private fun writeOrClose(frame: ByteArray) {
        try {
            output.write(frame)
            output.flush()
        } catch (cause: IOException) {
            closeLocked()
        }
    }

    private fun closeLocked() {
        if (!open) return
        open = false
        try {
            exchange.close()
        } catch (cause: IOException) {
        }
        onClose(this)
    }

    private fun encodeFrame(name: String, data: String): ByteArray {
        val builder = StringBuilder()
        builder.append(FIELD_EVENT).append(name).append('\n')
        for (line in data.split('\n')) {
            builder.append(FIELD_DATA).append(line).append('\n')
        }
        builder.append('\n')
        return builder.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private companion object {
        const val EVENT_MESSAGE = "message"
        const val FIELD_EVENT = "event: "
        const val FIELD_DATA = "data: "
        val KEEP_ALIVE_FRAME = ": keep-alive\n\n".toByteArray(StandardCharsets.UTF_8)
    }
}
