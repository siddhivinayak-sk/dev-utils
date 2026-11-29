package com.sk.devutils.persist

import com.sk.cryptoutils.app.AppLogger
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

typealias SessionUpdate = (SessionState) -> SessionState

class SessionWriter private constructor(
    private val write: (SessionUpdate) -> Boolean,
    private val delayMillis: Long,
    private val executor: ScheduledExecutorService?,
    private val ownsExecutor: Boolean
) : AutoCloseable {

    constructor(
        write: (SessionUpdate) -> Boolean,
        delayMillis: Long = DEFAULT_DELAY_MILLIS,
        executor: ScheduledExecutorService? = null
    ) : this(write, delayMillis, executor ?: newExecutor(), executor == null)

    constructor(sessionService: SessionService, delayMillis: Long = DEFAULT_DELAY_MILLIS) :
        this(sessionService::update, delayMillis)

    private val stateLock = Any()
    private val writeLock = Any()
    private var pending: SessionUpdate? = null
    private var scheduled: ScheduledFuture<*>? = null
    private var closed = false

    val isClosed: Boolean get() = synchronized(stateLock) { closed }

    val hasPending: Boolean get() = synchronized(stateLock) { pending != null }

    fun submit(snapshot: () -> SessionUpdate) {
        val update = snapshot()
        val inline = synchronized(stateLock) {
            pending = update
            if (closed || executor == null) {
                true
            } else {
                scheduled?.cancel(false)
                scheduled = schedule(executor)
                scheduled == null
            }
        }
        if (inline) drain()
    }

    fun flush() {
        synchronized(stateLock) {
            scheduled?.cancel(false)
            scheduled = null
        }
        drain()
    }

    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
        }
        flush()
        if (ownsExecutor) executor?.shutdown()
    }

    private fun schedule(target: ScheduledExecutorService): ScheduledFuture<*>? =
        try {
            target.schedule(::drain, delayMillis, TimeUnit.MILLISECONDS)
        } catch (rejected: RejectedExecutionException) {
            null
        }

    private fun drain() {
        synchronized(writeLock) {
            val update = synchronized(stateLock) {
                val next = pending
                pending = null
                next
            } ?: return
            try {
                if (!write(update)) AppLogger.warn("component=session-writer stage=write outcome=failed")
            } catch (failure: Exception) {
                AppLogger.warn("component=session-writer stage=write error=${failure.javaClass.name}")
            }
        }
    }

    companion object {
        const val DEFAULT_DELAY_MILLIS: Long = 500L
        private const val THREAD_NAME = "dev-utils-session-writer"

        fun immediate(write: (SessionUpdate) -> Boolean): SessionWriter = SessionWriter(write, 0L, null, false)

        fun immediate(sessionService: SessionService): SessionWriter = immediate(sessionService::update)

        private fun newExecutor(): ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, THREAD_NAME).apply { isDaemon = true }
            }
    }
}
