package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface DiffOutcome {
    data class Completed(val report: DiffReport) : DiffOutcome
    data class TimedOut(val timeoutMillis: Long) : DiffOutcome
    data object Cancelled : DiffOutcome
    data class Failed(val error: Throwable) : DiffOutcome
}

class DiffRun internal constructor(private val parent: CancellationToken) : CancellationToken {
    private val cancelFlag = AtomicBoolean(false)
    val outcome: CompletableFuture<DiffOutcome> = CompletableFuture()

    override val cancelled: Boolean
        get() = cancelFlag.get() || parent.cancelled

    fun cancel() {
        cancelFlag.set(true)
        outcome.complete(DiffOutcome.Cancelled)
    }

    internal fun expire(timeoutMillis: Long) {
        if (outcome.isDone) return
        cancelFlag.set(true)
        outcome.complete(DiffOutcome.TimedOut(timeoutMillis))
    }
}

class DiffRunner(private val executor: Executor = sharedWorkers) {

    fun start(
        left: String,
        right: String,
        options: DiffOptions,
        timeoutMillis: Long?,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): DiffRun {
        require(timeoutMillis == null || timeoutMillis > 0) { "timeoutMillis must be positive when set" }
        val run = DiffRun(cancellation)
        if (timeoutMillis != null) {
            CompletableFuture.delayedExecutor(timeoutMillis, TimeUnit.MILLISECONDS).execute { run.expire(timeoutMillis) }
        }
        try {
            executor.execute { run.outcome.complete(compute(run, left, right, options)) }
        } catch (rejected: RejectedExecutionException) {
            run.outcome.complete(DiffOutcome.Failed(rejected))
        }
        return run
    }

    private fun compute(run: DiffRun, left: String, right: String, options: DiffOptions): DiffOutcome =
        try {
            DiffOutcome.Completed(DiffEngine.compare(left, right, options, run))
        } catch (cancelled: CancellationException) {
            DiffOutcome.Cancelled
        } catch (failure: RuntimeException) {
            DiffOutcome.Failed(failure)
        } catch (exhausted: OutOfMemoryError) {
            DiffOutcome.Failed(exhausted)
        }

    private companion object {
        val sharedWorkers: ExecutorService by lazy {
            val counter = AtomicInteger(1)
            Executors.newCachedThreadPool(ThreadFactory { task ->
                Thread(task, "dev-utils-diff-" + counter.getAndIncrement()).apply { isDaemon = true }
            })
        }
    }
}
