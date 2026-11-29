package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.PresetService
import com.sk.devutils.persist.PresetSummary
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities

class PresetListCache(
    private val service: PresetService,
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : AutoCloseable {

    private val generation = AtomicLong()
    private var applied = 0L
    private val subscription = service.addChangeListener { refresh() }

    @Volatile
    var summaries: List<PresetSummary> = emptyList()
        private set

    @Volatile
    private var closed = false

    fun refresh(): CompletableFuture<List<PresetSummary>> {
        val requested = generation.incrementAndGet()
        return service.list().handleAsync({ loaded, failure ->
            when {
                failure != null -> AppLogger.warn(
                    "component=presets stage=palette-list error=${rootOf(failure).javaClass.name}"
                )
                !closed && requested > applied -> {
                    applied = requested
                    summaries = loaded
                }
            }
            summaries
        }, eventThread)
    }

    override fun close() {
        closed = true
        subscription.close()
    }

    private fun rootOf(failure: Throwable): Throwable =
        if (failure is CompletionException) failure.cause ?: failure else failure
}
