package com.sk.devutils.util.http.stream

import com.sk.devutils.util.http.CappedBody
import com.sk.devutils.util.http.HttpModelJson
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Locale

enum class StreamDirection { SENT, RECEIVED, LOCAL }

enum class StreamKind { TEXT, BINARY, PING, PONG, CLOSE, EVENT, INFO }

class StreamLogEntry(
    val timestampMillis: Long,
    val direction: StreamDirection,
    val kind: StreamKind,
    val payload: CappedBody,
    val label: String? = null,
    val id: String? = null,
    val retry: Long? = null,
    val binary: Boolean = false
) {
    val size: Long get() = payload.totalSize

    fun text(): String = payload.asText() ?: hex()

    fun hex(): String = HexView.render(payload.bytes)

    fun prettyJson(): String {
        val raw = text()
        return runCatching {
            HttpModelJson.mapper.writerWithDefaultPrettyPrinter().writeValueAsString(HttpModelJson.mapper.readTree(raw))
        }.getOrDefault(raw)
    }

    fun display(): String = if (binary) hex() else text()

    override fun toString(): String = "StreamLogEntry($timestampMillis, $direction, $kind, size=$size)"
}

object HexView {
    private const val BYTES_PER_LINE = 16
    private const val PRINTABLE_FROM = 0x20
    private const val PRINTABLE_TO = 0x7e

    fun render(bytes: ByteArray): String {
        val out = StringBuilder()
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + BYTES_PER_LINE, bytes.size)
            out.append(String.format(Locale.ROOT, "%08x  ", offset))
            for (i in offset until offset + BYTES_PER_LINE) {
                if (i < end) out.append(String.format(Locale.ROOT, "%02x ", bytes[i].toInt() and 0xff)) else out.append("   ")
            }
            out.append(' ')
            for (i in offset until end) {
                val value = bytes[i].toInt() and 0xff
                out.append(if (value in PRINTABLE_FROM..PRINTABLE_TO) value.toChar() else '.')
            }
            offset = end
            if (offset < bytes.size) out.append('\n')
        }
        return out.toString()
    }
}

data class StreamLogFilter(
    val directions: Set<StreamDirection> = emptySet(),
    val kinds: Set<StreamKind> = emptySet(),
    val labels: Set<String> = emptySet(),
    val text: String = "",
    val ignoreCase: Boolean = true
) {
    fun matches(entry: StreamLogEntry): Boolean {
        if (directions.isNotEmpty() && entry.direction !in directions) return false
        if (kinds.isNotEmpty() && entry.kind !in kinds) return false
        if (labels.isNotEmpty() && entry.label !in labels) return false
        return text.isEmpty() || entry.display().contains(text, ignoreCase) || entry.label.orEmpty().contains(text, ignoreCase)
    }
}

enum class StreamExportFormat { JSON, TEXT }

class StreamLog(val capacity: Int = DEFAULT_CAPACITY, private val bodyCapBytes: Int = DEFAULT_ENTRY_BYTES) {
    private val items = ArrayDeque<StreamLogEntry>()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(StreamLogEntry) -> Unit>()

    init {
        require(capacity > 0) { "The log capacity must be positive" }
    }

    fun add(
        direction: StreamDirection,
        kind: StreamKind,
        payload: ByteArray = ByteArray(0),
        timestampMillis: Long = System.currentTimeMillis(),
        label: String? = null,
        id: String? = null,
        retry: Long? = null,
        binary: Boolean = false
    ): StreamLogEntry {
        val entry = StreamLogEntry(
            timestampMillis, direction, kind, CappedBody.of(payload, bodyCapBytes), label, id, retry, binary
        )
        synchronized(this) {
            items.addLast(entry)
            while (items.size > capacity) items.removeFirst()
        }
        listeners.forEach { it(entry) }
        return entry
    }

    fun info(message: String): StreamLogEntry =
        add(StreamDirection.LOCAL, StreamKind.INFO, message.toByteArray(StandardCharsets.UTF_8))

    fun onEntry(listener: (StreamLogEntry) -> Unit) {
        listeners += listener
    }

    @Synchronized
    fun snapshot(): List<StreamLogEntry> = items.toList()

    @Synchronized
    fun size(): Int = items.size

    @Synchronized
    fun clear() = items.clear()

    fun filter(filter: StreamLogFilter): List<StreamLogEntry> = snapshot().filter(filter::matches)

    fun search(text: String, ignoreCase: Boolean = true): List<Int> {
        if (text.isEmpty()) return emptyList()
        return snapshot().mapIndexedNotNull { index, entry ->
            if (entry.display().contains(text, ignoreCase) || entry.label.orEmpty().contains(text, ignoreCase)) index else null
        }
    }

    fun export(format: StreamExportFormat, filter: StreamLogFilter = StreamLogFilter()): String {
        val entries = filter(filter)
        return when (format) {
            StreamExportFormat.JSON -> exportJson(entries)
            StreamExportFormat.TEXT -> entries.joinToString("\n") { exportLine(it) }
        }
    }

    private fun exportJson(entries: List<StreamLogEntry>): String {
        val mapper = HttpModelJson.mapper
        val array = mapper.createArrayNode()
        entries.forEach { entry ->
            val node = array.addObject()
            node.put("timestamp", entry.timestampMillis)
            node.put("time", Instant.ofEpochMilli(entry.timestampMillis).toString())
            node.put("direction", entry.direction.name.lowercase(Locale.ROOT))
            node.put("type", entry.kind.name.lowercase(Locale.ROOT))
            node.put("size", entry.size)
            entry.label?.let { node.put("event", it) }
            entry.id?.let { node.put("id", it) }
            entry.retry?.let { node.put("retry", it) }
            if (entry.binary) {
                node.put("encoding", "base64")
                node.put("payload", java.util.Base64.getEncoder().encodeToString(entry.payload.bytes))
            } else {
                node.put("payload", entry.text())
            }
            if (entry.payload.truncated) node.put("truncated", true)
        }
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(array)
    }

    private fun exportLine(entry: StreamLogEntry): String {
        val head = buildString {
            append(Instant.ofEpochMilli(entry.timestampMillis))
            append(' ').append(entry.direction.name.lowercase(Locale.ROOT))
            append(' ').append(entry.kind.name.lowercase(Locale.ROOT))
            append(' ').append(entry.size).append(" bytes")
            entry.label?.let { append(" event=").append(it) }
            entry.id?.let { append(" id=").append(it) }
            entry.retry?.let { append(" retry=").append(it) }
        }
        val body = entry.display()
        return if (body.isEmpty()) head else "$head\n$body"
    }

    companion object {
        const val DEFAULT_CAPACITY = 10_000
        const val DEFAULT_ENTRY_BYTES = 2 * 1024 * 1024
    }
}
