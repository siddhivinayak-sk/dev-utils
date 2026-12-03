package com.sk.devutils.util.text

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class TextJobState { RUNNING, COMPLETED, CANCELLED, FAILED }

class TextBackgroundJob<T> internal constructor(
    val future: CompletableFuture<T>,
    private val flag: AtomicBoolean
) {
    private val startedNanos = System.nanoTime()

    val progressIndeterminate: Boolean get() = true

    val elapsedMillis: Long get() = (System.nanoTime() - startedNanos) / 1_000_000

    val state: TextJobState
        get() = when {
            !future.isDone -> TextJobState.RUNNING
            flag.get() || future.isCancelled -> TextJobState.CANCELLED
            future.isCompletedExceptionally -> TextJobState.FAILED
            else -> TextJobState.COMPLETED
        }

    fun cancel() {
        flag.set(true)
    }
}

class TextBackgroundRunner(
    private val thresholdBytes: Long = TextActionRunner.DEFAULT_SIZE_LIMIT_BYTES,
    private val executor: ExecutorService = Executors.newCachedThreadPool { task ->
        Thread(task, "text-action-worker").apply { isDaemon = true }
    }
) : AutoCloseable {

    private val sizing = TextActionRunner(sizeLimitBytes = thresholdBytes)

    fun shouldRunInBackground(input: CharSequence): Boolean = sizing.needsSizeConfirmation(input)

    fun <T> submit(work: (CancellationToken) -> T): TextBackgroundJob<T> {
        val flag = AtomicBoolean(false)
        val token = object : CancellationToken {
            override val cancelled: Boolean get() = flag.get()
        }
        val future = CompletableFuture.supplyAsync({ work(token) }, executor)
        return TextBackgroundJob(future, flag)
    }

    fun submitAction(
        runner: TextActionRunner,
        action: TextAction,
        input: CharSequence,
        selection: IntRange? = null,
        params: Map<String, String> = emptyMap()
    ): TextBackgroundJob<TextRunOutcome> =
        submit { token -> runner.run(action, input, selection, params, sizeConfirmed = true, cancellation = token) }

    override fun close() {
        executor.shutdownNow()
    }
}
