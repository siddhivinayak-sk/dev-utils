package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class UtilityExecutor(
    limitPolicy: UtilityLimitPolicy = UtilityLimitPolicy.standard(),
    workerCount: Int = defaultWorkerCount()
) : AutoCloseable {

    @Volatile
    var limitPolicy: UtilityLimitPolicy = limitPolicy

    private val workers: ThreadPoolExecutor = createWorkers(workerCount)
    private val timer: ScheduledExecutorService = createTimer()
    private val running = ConcurrentHashMap<String, RunningUtility>()

    fun limitsFor(utility: Utility): UtilityLimits = limitPolicy.limitsFor(utility.descriptor.id)

    fun inputBytes(request: UtilityRequest): Long =
        request.input.size.toLong() + (request.secondaryInput?.size?.toLong() ?: 0L)

    fun exceedsResourceLimit(utility: Utility, request: UtilityRequest): Boolean =
        inputBytes(request) > limitsFor(utility).maxInputBytes

    fun submit(
        utility: Utility,
        request: UtilityRequest,
        confirmLargeInput: Boolean = false
    ): UtilityExecution {
        val id = UUID.randomUUID().toString()
        val utilityId = utility.descriptor.id
        val limits = limitsFor(utility)
        val control = UtilityCancellation(request.cancellation)
        val result = CompletableFuture<UtilityOutcome>()
        val size = inputBytes(request)
        if (!confirmLargeInput && size > limits.maxInputBytes) {
            result.complete(UtilityOutcome.ResourceLimitExceeded(utilityId, 0L, size, limits.maxInputBytes))
            return UtilityExecution(id, utilityId, control, result) { control.cancel() }
        }
        val tracked = RunningUtility(utilityId, control, result)
        running[id] = tracked
        result.whenComplete { _, _ -> running.remove(id) }
        tracked.future = workers.submit { runGuarded(tracked, utility, request, limits) }
        return UtilityExecution(id, utilityId, control, result) { cancelTracked(tracked) }
    }

    fun run(
        utility: Utility,
        request: UtilityRequest,
        confirmLargeInput: Boolean = false
    ): UtilityOutcome = submit(utility, request, confirmLargeInput).outcome.join()

    fun validate(utility: Utility, request: UtilityRequest): CompletableFuture<List<UtilityFinding>> =
        CompletableFuture.supplyAsync({ utility.validate(request) }, workers)

    fun cancel(executionId: String) {
        val tracked = running[executionId] ?: return
        cancelTracked(tracked)
    }

    fun runningCount(): Int = running.size

    override fun close() {
        timer.shutdownNow()
        workers.shutdownNow()
        for (tracked in running.values) {
            cancelTracked(tracked)
        }
    }

    private fun runGuarded(
        tracked: RunningUtility,
        utility: Utility,
        request: UtilityRequest,
        limits: UtilityLimits
    ) {
        tracked.startNanos = System.nanoTime()
        val timeoutMillis = limits.operationTimeoutMillis
        if (timeoutMillis != null) {
            tracked.deadline = timer.schedule(
                { expireTracked(tracked, timeoutMillis) },
                timeoutMillis,
                TimeUnit.MILLISECONDS
            )
        }
        try {
            tracked.result.complete(execute(tracked, utility, request, timeoutMillis))
        } catch (error: Throwable) {
            tracked.result.complete(failure(tracked, error, timeoutMillis))
        } finally {
            tracked.deadline?.cancel(false)
        }
    }

    private fun execute(
        tracked: RunningUtility,
        utility: Utility,
        request: UtilityRequest,
        timeoutMillis: Long?
    ): UtilityOutcome {
        val control = tracked.control
        val prepared = request.copy(
            cancellation = control,
            progress = progressFor(request.progress, control)
        )
        if (control.cancelled) {
            return interrupted(tracked, timeoutMillis)
        }
        val findings = utility.validate(prepared)
        if (findings.isNotEmpty()) {
            return UtilityOutcome.ValidationFailed(tracked.utilityId, elapsedMillis(tracked), findings)
        }
        if (control.cancelled) {
            return interrupted(tracked, timeoutMillis)
        }
        val utilityResult = utility.run(prepared)
        if (control.cancelled) {
            return interrupted(tracked, timeoutMillis)
        }
        return UtilityOutcome.Succeeded(tracked.utilityId, elapsedMillis(tracked), utilityResult)
    }

    private fun failure(
        tracked: RunningUtility,
        error: Throwable,
        timeoutMillis: Long?
    ): UtilityOutcome {
        if (tracked.control.cancelled || error is InterruptedException) {
            return interrupted(tracked, timeoutMillis)
        }
        return UtilityOutcome.Failed(
            utilityId = tracked.utilityId,
            elapsedMillis = elapsedMillis(tracked),
            exceptionType = error.javaClass.name,
            message = error.message ?: error.javaClass.simpleName,
            error = error
        )
    }

    private fun interrupted(tracked: RunningUtility, timeoutMillis: Long?): UtilityOutcome =
        if (tracked.control.timedOut && timeoutMillis != null) {
            UtilityOutcome.TimedOut(tracked.utilityId, elapsedMillis(tracked), timeoutMillis)
        } else {
            UtilityOutcome.Cancelled(tracked.utilityId, elapsedMillis(tracked))
        }

    private fun expireTracked(tracked: RunningUtility, timeoutMillis: Long) {
        if (tracked.result.isDone) {
            return
        }
        tracked.control.expire()
        tracked.future?.cancel(true)
        tracked.result.complete(
            UtilityOutcome.TimedOut(tracked.utilityId, elapsedMillis(tracked), timeoutMillis)
        )
    }

    private fun cancelTracked(tracked: RunningUtility) {
        if (tracked.result.isDone) {
            return
        }
        tracked.control.cancel()
        tracked.future?.cancel(true)
        tracked.deadline?.cancel(false)
        tracked.result.complete(UtilityOutcome.Cancelled(tracked.utilityId, elapsedMillis(tracked)))
    }

    private fun progressFor(delegate: ProgressSink, control: UtilityCancellation): ProgressSink =
        ProgressSink { percent ->
            if (!control.cancelled) {
                delegate.report(percent)
            }
        }

    private fun elapsedMillis(tracked: RunningUtility): Long {
        val start = tracked.startNanos
        if (start == NOT_STARTED) {
            return 0L
        }
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
    }

    private class RunningUtility(
        val utilityId: String,
        val control: UtilityCancellation,
        val result: CompletableFuture<UtilityOutcome>
    ) {
        @Volatile
        var future: Future<*>? = null

        @Volatile
        var deadline: ScheduledFuture<*>? = null

        @Volatile
        var startNanos: Long = NOT_STARTED
    }

    companion object {

        private const val NOT_STARTED: Long = Long.MIN_VALUE

        private fun defaultWorkerCount(): Int =
            Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        private fun createWorkers(workerCount: Int): ThreadPoolExecutor {
            val size = workerCount.coerceAtLeast(1)
            return ThreadPoolExecutor(
                size,
                size,
                60L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(),
                daemonFactory("dev-utils-exec-")
            ).apply { allowCoreThreadTimeOut(true) }
        }

        private fun createTimer(): ScheduledExecutorService =
            ScheduledThreadPoolExecutor(1, daemonFactory("dev-utils-timeout-")).apply {
                removeOnCancelPolicy = true
            }

        private fun daemonFactory(prefix: String): ThreadFactory {
            val counter = AtomicInteger(1)
            return ThreadFactory { task ->
                Thread(task, prefix + counter.getAndIncrement()).apply { isDaemon = true }
            }
        }
    }
}
