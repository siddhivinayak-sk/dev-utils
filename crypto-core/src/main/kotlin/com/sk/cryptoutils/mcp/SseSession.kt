package com.sk.cryptoutils.mcp

import java.time.Instant

interface SseSession {
    val sessionId: String
    val clientAddress: String
    val openedAt: Instant
    val isOpen: Boolean
    fun deliver(payload: String)
    fun sendEvent(name: String, data: String)
    fun close()
}

fun interface SseMessageHandler {
    fun onMessage(session: SseSession, body: String)
}

interface SseConnectionListener {
    fun onOpen(session: SseSession) {}
    fun onClose(session: SseSession) {}
}
