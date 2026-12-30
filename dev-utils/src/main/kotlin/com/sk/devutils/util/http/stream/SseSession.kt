package com.sk.devutils.util.http.stream

import com.sk.devutils.util.http.CappedBody
import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpSafetyHook
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class SseConfig(
    val uri: URI,
    val headers: Map<String, String> = emptyMap(),
    val hasCredentials: Boolean = false,
    val initialLastEventId: String = "",
    val reconnect: Boolean = false,
    val defaultRetry: Duration = Duration.ofMillis(DEFAULT_RETRY_MILLIS),
    val maxReconnectAttempts: Int = Int.MAX_VALUE,
    val maxEventChars: Int = SseEventParser.DEFAULT_MAX_EVENT_CHARS,
    val logCapacity: Int = StreamLog.DEFAULT_CAPACITY,
    val nonStreamBodyBytes: Int = NON_STREAM_BODY_BYTES
) {
    companion object {
        const val DEFAULT_RETRY_MILLIS = 3000L
        const val NON_STREAM_BODY_BYTES = 2 * 1024 * 1024
    }
}

class NonStreamResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val body: CappedBody
)

class SseSession(
    private val core: HttpClientCore,
    val config: SseConfig,
    private val hook: HttpSafetyHook = HttpSafetyHook.DENY,
    val log: StreamLog = StreamLog(config.logCapacity)
) : AutoCloseable {
    private val lock = Any()
    private var worker: Thread? = null
    private var stream: InputStream? = null
    private var done = CountDownLatch(1)

    @Volatile
    private var stopped = false

    @Volatile
    var state: StreamState = StreamState.IDLE
        private set

    @Volatile
    var lastEventId: String = config.initialLastEventId
        private set

    @Volatile
    var retryMillis: Long? = null
        private set

    @Volatile
    var nonStream: NonStreamResponse? = null
        private set

    @Volatile
    var failure: String? = null
        private set

    @Volatile
    var requestHeaders: Map<String, String> = emptyMap()
        private set

    @Volatile
    var responseHeaders: Map<String, List<String>> = emptyMap()
        private set

    fun start() {
        synchronized(lock) {
            check(worker == null || state == StreamState.CLOSED || state == StreamState.FAILED || state == StreamState.NO_STREAM) {
                "The session is already active"
            }
            stopped = false
            failure = null
            nonStream = null
            done = CountDownLatch(1)
            state = StreamState.CONNECTING
            worker = Thread({ run() }, "sse-session").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun stop() {
        stopped = true
        val current: InputStream?
        val thread: Thread?
        synchronized(lock) {
            current = stream
            thread = worker
        }
        closeQuietly(current)
        thread?.interrupt()
    }

    fun awaitDone(timeoutMillis: Long): Boolean = done.await(timeoutMillis, TimeUnit.MILLISECONDS)

    fun clearLog() {
        log.clear()
        nonStream = null
    }

    override fun close() {
        stop()
        awaitDone(CLOSE_WAIT_MILLIS)
    }

    private fun run() {
        var attempts = 0
        try {
            while (!stopped) {
                val outcome = connectOnce()
                if (outcome == Outcome.NO_STREAM || stopped) break
                if (!config.reconnect || attempts >= config.maxReconnectAttempts) break
                attempts++
                val delay = retryMillis ?: config.defaultRetry.toMillis()
                log.add(
                    StreamDirection.LOCAL,
                    StreamKind.INFO,
                    "Reconnecting in $delay ms (attempt $attempts)".toByteArray(StandardCharsets.UTF_8),
                    label = "reconnect"
                )
                state = StreamState.CONNECTING
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                    break
                }
            }
        } finally {
            synchronized(lock) {
                if (state != StreamState.NO_STREAM && state != StreamState.FAILED) state = StreamState.CLOSED
                stream = null
            }
            done.countDown()
        }
    }

    private enum class Outcome { ENDED, NO_STREAM }

    private fun connectOnce(): Outcome {
        val headers = LinkedHashMap<String, String>()
        headers.putAll(config.headers)
        headers["Accept"] = EVENT_STREAM
        headers.putIfAbsent("Cache-Control", "no-cache")
        if (lastEventId.isNotEmpty()) headers["Last-Event-ID"] = lastEventId
        requestHeaders = headers
        val response = try {
            core.open(CoreRequest(config.uri, "GET", headers, null, config.hasCredentials), hook)
        } catch (e: HttpCoreException) {
            fail(e.message ?: "Connection failed")
            return Outcome.ENDED
        }
        responseHeaders = response.headers().map()
        val contentType = response.headers().firstValue("Content-Type").orElse("")
            .substringBefore(';').trim().lowercase(Locale.ROOT)
        val body = response.body()
        synchronized(lock) { stream = body }
        if (response.statusCode() != HTTP_OK || contentType != EVENT_STREAM) {
            val bytes = readLimited(body, config.nonStreamBodyBytes)
            closeQuietly(body)
            nonStream = NonStreamResponse(response.statusCode(), responseHeaders, bytes)
            state = StreamState.NO_STREAM
            log.info("Not an event stream: status ${response.statusCode()}, content type '$contentType'")
            return Outcome.NO_STREAM
        }
        state = StreamState.OPEN
        log.info("Connected to ${config.uri}")
        val parser = SseEventParser(config.maxEventChars, initialLastEventId = lastEventId)
        try {
            val reader = InputStreamReader(body, StandardCharsets.UTF_8)
            val buffer = CharArray(CHUNK)
            while (!stopped) {
                val read = reader.read(buffer)
                if (read < 0) break
                parser.feed(String(buffer, 0, read)).forEach { record(it, parser) }
                lastEventId = parser.lastEventId
                parser.retryMillis?.let { retryMillis = it }
            }
        } catch (e: StreamLimitException) {
            fail(e.message ?: "Event too large")
        } catch (e: IOException) {
            if (!stopped) log.info("Stream ended: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            closeQuietly(body)
        }
        lastEventId = parser.lastEventId
        log.info(if (stopped) "Disconnected" else "Stream ended")
        return Outcome.ENDED
    }

    private fun record(event: SseEvent, parser: SseEventParser) {
        lastEventId = parser.lastEventId
        log.add(
            StreamDirection.RECEIVED,
            StreamKind.EVENT,
            event.data.toByteArray(StandardCharsets.UTF_8),
            event.timestampMillis,
            label = event.type,
            id = event.id,
            retry = event.retry
        )
    }

    private fun fail(message: String) {
        failure = message
        state = StreamState.FAILED
        log.add(StreamDirection.LOCAL, StreamKind.INFO, message.toByteArray(StandardCharsets.UTF_8), label = "error")
    }

    private fun readLimited(input: InputStream, limit: Int): CappedBody = try {
        val bytes = input.readNBytes(limit + 1)
        CappedBody(bytes.copyOf(minOf(bytes.size, limit)), bytes.size.toLong())
    } catch (_: IOException) {
        CappedBody.EMPTY
    }

    private fun closeQuietly(input: InputStream?) {
        try {
            input?.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        const val EVENT_STREAM = "text/event-stream"
        private const val HTTP_OK = 200
        private const val CHUNK = 8192
        private const val CLOSE_WAIT_MILLIS = 2000L
    }
}
