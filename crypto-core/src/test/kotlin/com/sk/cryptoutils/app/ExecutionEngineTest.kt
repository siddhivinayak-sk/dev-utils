package com.sk.cryptoutils.app

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExecutionEngineTest {

    @Test
    fun successfulExecutionMapsToSucceeded() {
        val output = byteArrayOf(9, 8, 7)
        val stub = StubProvider(behavior = { OperationResult(output, Outcome.SUCCEEDED) })
        val input = byteArrayOf(1, 2, 3, 4)
        val outcome = runOnce(stub, request(input = input))
        assertEquals(Outcome.SUCCEEDED, outcome.outcome)
        assertContentEquals(output, outcome.output)
        assertEquals(4, outcome.inputBytes)
        assertEquals(3, outcome.outputBytes)
        assertEquals(1, stub.executeCount.get())
        assertNull(outcome.failureReason)
        assertNull(outcome.exceptionType)
        assertTrue(outcome.elapsedMillis >= 0)
        assertEquals("false", outcome.details[ExecutionEngine.DETAIL_STREAMING])
    }

    @Test
    fun validationFindingStopsBeforeExecute() {
        val finding = ValidationFinding("key", "must be 256 bits", listOf("256"))
        val stub = StubProvider(findings = listOf(finding))
        val outcome = runOnce(stub, request(input = byteArrayOf(1, 2, 3)))
        assertEquals(Outcome.FAILED, outcome.outcome)
        assertEquals(0, stub.executeCount.get())
        assertEquals(0, outcome.outputBytes)
        val reason = assertNotNull(outcome.failureReason)
        assertTrue(reason.contains("must be 256 bits"))
        assertTrue(outcome.details.containsKey("key"))
    }

    @Test
    fun providerExceptionMapsToFailed() {
        val stub = StubProvider(behavior = { throw IllegalStateException("boom") })
        val outcome = runOnce(stub, request(input = byteArrayOf(5)))
        assertEquals(Outcome.FAILED, outcome.outcome)
        assertEquals("boom", outcome.failureReason)
        assertEquals(IllegalStateException::class.java.name, outcome.exceptionType)
    }

    @Test
    fun integrityFailureIsPassedThrough() {
        val stub = StubProvider(
            behavior = { OperationResult(ByteArray(0), Outcome.INTEGRITY_FAILURE) }
        )
        val outcome = runOnce(stub, request(input = byteArrayOf(1, 1, 1)))
        assertEquals(Outcome.INTEGRITY_FAILURE, outcome.outcome)
        assertNull(outcome.exceptionType)
    }

    @Test
    fun preCancelledRequestMapsToCancelled() {
        val stub = StubProvider(behavior = { OperationResult(byteArrayOf(1), Outcome.SUCCEEDED) })
        val outcome = runOnce(
            stub,
            request(input = byteArrayOf(1, 2), cancellation = cancelledToken())
        )
        assertEquals(Outcome.CANCELLED, outcome.outcome)
        assertEquals(0, stub.executeCount.get())
    }

    @Test
    fun runningExecutionCancelsWithinOneSecond() {
        val started = CountDownLatch(1)
        val stub = StubProvider(behavior = { current ->
            started.countDown()
            while (!current.cancellation.cancelled) {
                Thread.sleep(5)
            }
            OperationResult(ByteArray(0), Outcome.SUCCEEDED)
        })
        ExecutionEngine(registryOf(stub), workerCount = 2).use { engine ->
            val execution = engine.submit(request(input = byteArrayOf(1, 2, 3)))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            engine.cancel(execution.id)
            val outcome = execution.outcome.get(1, TimeUnit.SECONDS)
            assertEquals(Outcome.CANCELLED, outcome.outcome)
        }
    }

    @Test
    fun streamingPathSelectedForLargeInputReportsProgress() {
        val stub = StubProvider(
            streaming = true,
            behavior = { OperationResult(byteArrayOf(0), Outcome.SUCCEEDED) }
        )
        val reported = Collections.synchronizedList(mutableListOf<Int>())
        val input = ByteArray((ExecutionEngine.STREAMING_THRESHOLD_BYTES + 1).toInt())
        val outcome = runOnce(
            stub,
            request(input = input, progress = ProgressSink { reported.add(it) })
        )
        assertEquals(Outcome.SUCCEEDED, outcome.outcome)
        assertEquals("true", outcome.details[ExecutionEngine.DETAIL_STREAMING])
        assertTrue(reported.isNotEmpty())
        assertEquals(0, reported.first())
        assertEquals(100, reported.last())
    }

    @Test
    fun smallInputDoesNotSelectStreamingPath() {
        val stub = StubProvider(
            streaming = true,
            behavior = { OperationResult(byteArrayOf(0), Outcome.SUCCEEDED) }
        )
        val reported = Collections.synchronizedList(mutableListOf<Int>())
        val outcome = runOnce(
            stub,
            request(input = byteArrayOf(1, 2, 3), progress = ProgressSink { reported.add(it) })
        )
        assertEquals("false", outcome.details[ExecutionEngine.DETAIL_STREAMING])
        assertTrue(reported.isEmpty())
    }

    private fun runOnce(provider: OperationProvider, request: OperationRequest): ExecutionOutcome =
        ExecutionEngine(registryOf(provider), workerCount = 2).use { it.run(request) }

    private fun registryOf(provider: OperationProvider): OperationRegistry =
        OperationRegistry(listOf(provider))

    private fun request(
        input: ByteArray,
        progress: ProgressSink = ProgressSink.IGNORED,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): OperationRequest =
        OperationRequest(
            algorithmId = STUB_ALGORITHM_ID,
            direction = OperationDirection.FORWARD,
            parameters = ParameterValues.EMPTY,
            keyMaterial = null,
            input = input,
            progress = progress,
            cancellation = cancellation
        )

    private fun cancelledToken(): CancellationToken =
        object : CancellationToken {
            override val cancelled: Boolean = true
        }

    private class StubProvider(
        private val findings: List<ValidationFinding> = emptyList(),
        private val streaming: Boolean = false,
        private val behavior: (OperationRequest) -> OperationResult = {
            OperationResult(ByteArray(0), Outcome.SUCCEEDED)
        }
    ) : OperationProvider {

        val validateCount = AtomicInteger(0)
        val executeCount = AtomicInteger(0)

        override val category: OperationCategory = OperationCategory.HASH

        override fun algorithms(): List<AlgorithmDescriptor> = listOf(DESCRIPTOR)

        override fun validate(request: OperationRequest): List<ValidationFinding> {
            validateCount.incrementAndGet()
            return findings
        }

        override fun execute(request: OperationRequest): OperationResult {
            executeCount.incrementAndGet()
            return behavior(request)
        }

        override fun streamingSupported(algorithmId: String): Boolean = streaming
    }

    private companion object {

        const val STUB_ALGORITHM_ID = "stub.operation"

        val DESCRIPTOR = AlgorithmDescriptor(
            id = STUB_ALGORITHM_ID,
            displayName = "Stub Operation",
            category = OperationCategory.HASH,
            standardReference = "none",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = false
        )
    }
}
