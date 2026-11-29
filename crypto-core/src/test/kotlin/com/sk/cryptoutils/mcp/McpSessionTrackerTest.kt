package com.sk.cryptoutils.mcp

import java.time.Instant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class McpSessionTrackerTest {

    @Test
    fun onOpenRegistersSession() {
        val tracker = McpSessionTracker()
        tracker.onOpen(session("a"))

        assertEquals(1, tracker.activeCount())
        assertEquals("a", tracker.sessions().single().sessionId)
    }

    @Test
    fun onCloseRemovesSession() {
        val tracker = McpSessionTracker()
        val session = session("a")
        tracker.onOpen(session)
        tracker.onClose(session)

        assertEquals(0, tracker.activeCount())
        assertTrue(tracker.sessions().isEmpty())
    }

    @Test
    fun sessionsAreOrderedByConnectionTime() {
        val tracker = McpSessionTracker()
        val base = Instant.parse("2024-01-01T00:00:00Z")
        tracker.onOpen(session("late", openedAt = base.plusSeconds(10)))
        tracker.onOpen(session("early", openedAt = base))

        assertEquals(listOf("early", "late"), tracker.sessions().map { it.sessionId })
    }

    @Test
    fun recordToolCallIncrementsCount() {
        val tracker = McpSessionTracker()
        tracker.onOpen(session("a"))
        tracker.recordToolCall("a")
        tracker.recordToolCall("a")

        assertEquals(2, tracker.sessions().single().toolCallCount)
    }

    @Test
    fun recordToolCallForUnknownSessionIsIgnored() {
        val tracker = McpSessionTracker()
        tracker.recordToolCall("missing")
        assertEquals(0, tracker.activeCount())
    }

    @Test
    fun listenerReceivesCallbacksOnChanges() {
        val tracker = McpSessionTracker()
        val snapshots = mutableListOf<Int>()
        tracker.addListener { sessions -> snapshots.add(sessions.size) }

        val session = session("a")
        tracker.onOpen(session)
        tracker.recordToolCall("a")
        tracker.onClose(session)

        assertEquals(listOf(0, 1, 1, 0), snapshots)
    }

    @Test
    fun removedListenerStopsReceivingCallbacks() {
        val tracker = McpSessionTracker()
        var calls = 0
        val listener = McpSessionListener { calls++ }
        tracker.addListener(listener)
        tracker.removeListener(listener)
        tracker.onOpen(session("a"))

        assertEquals(1, calls)
    }

    private fun session(
        id: String,
        clientAddress: String = "127.0.0.1:50000",
        openedAt: Instant = Instant.now()
    ): SseSession = FakeSseSession(id, clientAddress, openedAt)

    private class FakeSseSession(
        override val sessionId: String,
        override val clientAddress: String,
        override val openedAt: Instant
    ) : SseSession {
        override val isOpen: Boolean = true
        override fun deliver(payload: String) {}
        override fun sendEvent(name: String, data: String) {}
        override fun close() {}
    }
}
