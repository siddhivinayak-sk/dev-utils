package com.sk.cryptoutils.mcp

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList

enum class McpActivityOutcome {
    SUCCEEDED,
    FAILED
}

data class McpActivityEntry(
    val timestamp: Instant,
    val clientAddress: String,
    val method: String,
    val toolName: String?,
    val elapsedMillis: Long,
    val requestBytes: Long,
    val responseBytes: Long,
    val outcome: McpActivityOutcome,
    val detail: String?
)

interface McpActivityListener {
    fun onEntryRecorded(entry: McpActivityEntry) {}
    fun onLogCleared() {}
}

class McpActivityLog(private val capacity: Int = DEFAULT_CAPACITY) {

    private val entries = ArrayDeque<McpActivityEntry>(capacity)
    private val listeners = CopyOnWriteArrayList<McpActivityListener>()
    private val lock = Any()

    fun record(entry: McpActivityEntry) {
        synchronized(lock) {
            if (entries.size >= capacity) {
                entries.removeFirst()
            }
            entries.addLast(entry)
        }
        listeners.forEach { it.onEntryRecorded(entry) }
    }

    fun entries(): List<McpActivityEntry> = synchronized(lock) { entries.toList() }

    fun entriesFor(method: String?): List<McpActivityEntry> {
        if (method.isNullOrBlank()) {
            return entries()
        }
        return entries().filter { it.method == method }
    }

    fun methods(): List<String> = entries().map { it.method }.distinct()

    fun clear() {
        synchronized(lock) { entries.clear() }
        listeners.forEach { it.onLogCleared() }
    }

    fun exportText(method: String? = null): String =
        entriesFor(method).joinToString(System.lineSeparator()) { formatLine(it) }

    fun addListener(listener: McpActivityListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: McpActivityListener) {
        listeners.remove(listener)
    }

    private fun formatLine(entry: McpActivityEntry): String {
        val builder = StringBuilder()
        builder.append(TIMESTAMP_FORMAT.format(entry.timestamp))
        builder.append(FIELD_SEPARATOR).append(entry.method)
        entry.toolName?.let { builder.append(FIELD_SEPARATOR).append(it) }
        builder.append(FIELD_SEPARATOR).append(entry.clientAddress)
        builder.append(FIELD_SEPARATOR).append("${entry.elapsedMillis}ms")
        builder.append(FIELD_SEPARATOR).append("req=${entry.requestBytes}B")
        builder.append(FIELD_SEPARATOR).append("resp=${entry.responseBytes}B")
        builder.append(FIELD_SEPARATOR).append(entry.outcome.name.lowercase())
        entry.detail?.let { builder.append(FIELD_SEPARATOR).append(it) }
        return builder.toString()
    }

    private companion object {
        const val DEFAULT_CAPACITY = 500
        const val FIELD_SEPARATOR = "  "
        val TIMESTAMP_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)
    }
}
