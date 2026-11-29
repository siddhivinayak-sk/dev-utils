package com.sk.cryptoutils.mcp

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class McpSessionInfo(
    val sessionId: String,
    val clientAddress: String,
    val connectedAt: Instant,
    val toolCallCount: Long
)

fun interface McpSessionListener {
    fun onSessionsChanged(sessions: List<McpSessionInfo>)
}

class McpSessionTracker : SseConnectionListener {

    private val tracked = ConcurrentHashMap<String, TrackedSession>()
    private val listeners = CopyOnWriteArrayList<McpSessionListener>()

    override fun onOpen(session: SseSession) {
        tracked[session.sessionId] =
            TrackedSession(session.sessionId, session.clientAddress, session.openedAt)
        notifyListeners()
    }

    override fun onClose(session: SseSession) {
        if (tracked.remove(session.sessionId) != null) {
            notifyListeners()
        }
    }

    fun recordToolCall(sessionId: String) {
        val session = tracked[sessionId] ?: return
        session.toolCalls.incrementAndGet()
        notifyListeners()
    }

    fun sessions(): List<McpSessionInfo> =
        tracked.values
            .sortedBy { it.connectedAt }
            .map { it.snapshot() }

    fun activeCount(): Int = tracked.size

    fun addListener(listener: McpSessionListener) {
        listeners.add(listener)
        listener.onSessionsChanged(sessions())
    }

    fun removeListener(listener: McpSessionListener) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        val snapshot = sessions()
        listeners.forEach { it.onSessionsChanged(snapshot) }
    }

    private class TrackedSession(
        val sessionId: String,
        val clientAddress: String,
        val connectedAt: Instant
    ) {
        val toolCalls = AtomicLong(0)

        fun snapshot(): McpSessionInfo =
            McpSessionInfo(sessionId, clientAddress, connectedAt, toolCalls.get())
    }
}
