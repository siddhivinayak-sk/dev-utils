package com.sk.devutils.util.http.stream

data class SseEvent(
    val type: String = DEFAULT_TYPE,
    val data: String = "",
    val id: String? = null,
    val retry: Long? = null,
    val timestampMillis: Long = 0
) {
    companion object {
        const val DEFAULT_TYPE = "message"
    }
}

class StreamLimitException(message: String) : RuntimeException(message)

class SseEventParser(
    private val maxEventChars: Int = DEFAULT_MAX_EVENT_CHARS,
    private val clock: () -> Long = System::currentTimeMillis,
    initialLastEventId: String = ""
) {
    private val line = StringBuilder()
    private val data = StringBuilder()
    private var hasData = false
    private var type: String? = null
    private var eventId: String? = null
    private var eventRetry: Long? = null
    private var skipLf = false
    private var started = false

    var lastEventId: String = initialLastEventId
        private set

    var retryMillis: Long? = null
        private set

    fun feed(text: String): List<SseEvent> {
        val out = mutableListOf<SseEvent>()
        for (raw in text) {
            var ch = raw
            if (!started) {
                started = true
                if (ch == BOM) continue
            }
            if (skipLf) {
                skipLf = false
                if (ch == '\n') continue
            }
            if (ch == '\r') {
                skipLf = true
                ch = '\n'
            }
            if (ch == '\n') {
                processLine(line.toString())?.let(out::add)
                line.setLength(0)
            } else {
                line.append(ch)
                if (line.length + data.length > maxEventChars) {
                    throw StreamLimitException("An event is larger than $maxEventChars characters")
                }
            }
        }
        return out
    }

    private fun processLine(value: String): SseEvent? {
        if (value.isEmpty()) return dispatch()
        if (value[0] == ':') return null
        val colon = value.indexOf(':')
        val field = if (colon < 0) value else value.substring(0, colon)
        var content = if (colon < 0) "" else value.substring(colon + 1)
        if (content.startsWith(" ")) content = content.substring(1)
        when (field) {
            "event" -> type = content
            "data" -> {
                data.append(content).append('\n')
                hasData = true
            }
            "id" -> if (!content.contains('\u0000')) {
                eventId = content
                lastEventId = content
            }
            "retry" -> if (content.isNotEmpty() && content.all { it in '0'..'9' }) {
                content.toLongOrNull()?.let {
                    eventRetry = it
                    retryMillis = it
                }
            }
        }
        return null
    }

    private fun dispatch(): SseEvent? {
        val event = if (hasData) {
            if (data.isNotEmpty()) data.setLength(data.length - 1)
            SseEvent(
                type = type?.takeIf { it.isNotEmpty() } ?: SseEvent.DEFAULT_TYPE,
                data = data.toString(),
                id = eventId,
                retry = eventRetry,
                timestampMillis = clock()
            )
        } else {
            null
        }
        data.setLength(0)
        hasData = false
        type = null
        eventId = null
        eventRetry = null
        return event
    }

    companion object {
        const val DEFAULT_MAX_EVENT_CHARS = 10 * 1024 * 1024
        private const val BOM = '\uFEFF'

        fun parse(text: String): List<SseEvent> = SseEventParser().feed(text)
    }
}

object SseEventFormatter {
    fun format(events: List<SseEvent>): String {
        val out = StringBuilder()
        events.forEach { event ->
            if (event.type != SseEvent.DEFAULT_TYPE) out.append("event: ").append(event.type).append('\n')
            event.id?.let { out.append("id: ").append(it).append('\n') }
            event.retry?.let { out.append("retry: ").append(it).append('\n') }
            event.data.split("\r\n", "\n", "\r").forEach { out.append("data: ").append(it).append('\n') }
            out.append('\n')
        }
        return out.toString()
    }
}
