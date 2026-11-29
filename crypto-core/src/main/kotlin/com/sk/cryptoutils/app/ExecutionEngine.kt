package com.sk.cryptoutils.app

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class Execution(
    val id: ExecutionId,
    val outcome: CompletableFuture<ExecutionOutcome>
)

class ExecutionEngine(
    private val registry: OperationRegistry,
    workerCount: Int = defaultWorkerCount()
) : AutoCloseable {

    private val executor: ThreadPoolExecutor = createExecutor(workerCount)
    private val running = ConcurrentHashMap<String, RunningExecution>()

    fun submit(request: OperationRequest): Execution {
        val id = ExecutionId(UUID.randomUUID().toString())
        val result = CompletableFuture<ExecutionOutcome>()
        val control = EngineCancellation(request.cancellation)
        val tracked = RunningExecution(control)
        running[id.value] = tracked
        tracked.future = executor.submit { runGuarded(id, request, control, result) }
        return Execution(id, result)
    }

    fun run(request: OperationRequest): ExecutionOutcome = submit(request).outcome.join()

    fun cancel(id: ExecutionId) {
        val execution = running[id.value] ?: return
        execution.control.cancel()
        execution.future?.cancel(true)
    }

    override fun close() {
        executor.shutdownNow()
    }

    private fun runGuarded(
        id: ExecutionId,
        request: OperationRequest,
        control: EngineCancellation,
        result: CompletableFuture<ExecutionOutcome>
    ) {
        val startNanos = System.nanoTime()
        try {
            result.complete(execute(request, control, startNanos))
        } catch (error: Throwable) {
            result.complete(failure(request, startNanos, control, error))
        } finally {
            running.remove(id.value)
        }
    }

    private fun execute(
        request: OperationRequest,
        control: EngineCancellation,
        startNanos: Long
    ): ExecutionOutcome {
        val provider = registry.providerFor(request.algorithmId)
        val findings = provider.validate(request)
        if (findings.isNotEmpty()) {
            return validationFailure(request, startNanos, findings)
        }
        if (control.cancelled) {
            return cancelled(request, startNanos)
        }
        val streaming = streamingSelected(provider, request)
        val prepared = request.copy(
            cancellation = control,
            progress = progressFor(request.progress, control)
        )
        if (streaming) {
            prepared.progress.report(0)
        }
        val operationResult = provider.execute(prepared)
        if (streaming) {
            prepared.progress.report(100)
        }
        if (control.cancelled) {
            return cancelled(request, startNanos)
        }
        return success(request, startNanos, operationResult, streaming)
    }

    private fun success(
        request: OperationRequest,
        startNanos: Long,
        result: OperationResult,
        streaming: Boolean
    ): ExecutionOutcome {
        val details = LinkedHashMap(result.details)
        details[DETAIL_STREAMING] = streaming.toString()
        return ExecutionOutcome(
            outcome = result.outcome,
            output = result.output,
            elapsedMillis = elapsedMillis(startNanos),
            inputBytes = request.input.size.toLong(),
            outputBytes = result.output.size.toLong(),
            details = details,
            warnings = result.warnings,
            failureReason = null,
            exceptionType = null
        )
    }

    private fun validationFailure(
        request: OperationRequest,
        startNanos: Long,
        findings: List<ValidationFinding>
    ): ExecutionOutcome {
        val details = LinkedHashMap<String, String>()
        for (finding in findings) {
            details[finding.field] = describeFinding(finding)
        }
        return ExecutionOutcome(
            outcome = Outcome.FAILED,
            output = EMPTY_OUTPUT,
            elapsedMillis = elapsedMillis(startNanos),
            inputBytes = request.input.size.toLong(),
            outputBytes = 0,
            details = details,
            warnings = emptyList(),
            failureReason = findings.joinToString("; ") { describeFinding(it) },
            exceptionType = null
        )
    }

    private fun failure(
        request: OperationRequest,
        startNanos: Long,
        control: EngineCancellation,
        error: Throwable
    ): ExecutionOutcome {
        if (control.cancelled || error is InterruptedException) {
            return cancelled(request, startNanos)
        }
        return ExecutionOutcome(
            outcome = Outcome.FAILED,
            output = EMPTY_OUTPUT,
            elapsedMillis = elapsedMillis(startNanos),
            inputBytes = request.input.size.toLong(),
            outputBytes = 0,
            details = emptyMap(),
            warnings = emptyList(),
            failureReason = error.message ?: error.javaClass.simpleName,
            exceptionType = error.javaClass.name
        )
    }

    private fun cancelled(request: OperationRequest, startNanos: Long): ExecutionOutcome =
        ExecutionOutcome(
            outcome = Outcome.CANCELLED,
            output = EMPTY_OUTPUT,
            elapsedMillis = elapsedMillis(startNanos),
            inputBytes = request.input.size.toLong(),
            outputBytes = 0,
            details = emptyMap(),
            warnings = emptyList(),
            failureReason = null,
            exceptionType = null
        )

    private fun streamingSelected(provider: OperationProvider, request: OperationRequest): Boolean =
        request.input.size.toLong() > STREAMING_THRESHOLD_BYTES &&
            provider.streamingSupported(request.algorithmId)

    private fun progressFor(delegate: ProgressSink, control: EngineCancellation): ProgressSink =
        ProgressSink { percent ->
            if (!control.cancelled) {
                delegate.report(percent)
            }
        }

    private fun describeFinding(finding: ValidationFinding): String =
        if (finding.allowedValues.isEmpty()) {
            "${finding.field}: ${finding.reason}"
        } else {
            "${finding.field}: ${finding.reason} (expected ${finding.allowedValues.joinToString(", ")})"
        }

    private fun elapsedMillis(startNanos: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)

    private class EngineCancellation(
        private val delegate: CancellationToken
    ) : CancellationToken {

        private val flag = AtomicBoolean(false)

        fun cancel() {
            flag.set(true)
        }

        override val cancelled: Boolean
            get() = flag.get() || delegate.cancelled
    }

    private class RunningExecution(val control: EngineCancellation) {
        @Volatile
        var future: Future<*>? = null
    }

    companion object {

        const val STREAMING_THRESHOLD_BYTES: Long = 10L * 1024 * 1024
        const val DETAIL_STREAMING: String = "streaming"

        private val EMPTY_OUTPUT = ByteArray(0)

        private fun defaultWorkerCount(): Int =
            Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        private fun createExecutor(workerCount: Int): ThreadPoolExecutor {
            val workers = workerCount.coerceAtLeast(1)
            return ThreadPoolExecutor(
                workers,
                workers,
                60L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(),
                workerThreadFactory()
            ).apply { allowCoreThreadTimeOut(true) }
        }

        private fun workerThreadFactory(): ThreadFactory {
            val counter = AtomicInteger(1)
            return ThreadFactory { task ->
                Thread(task, "crypto-exec-${counter.getAndIncrement()}").apply {
                    isDaemon = true
                }
            }
        }
    }
}
