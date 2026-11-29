package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityLimitPolicy
import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import java.security.SignatureException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
class CryptoFakeProviderTest {
    private class FakeProvider : OperationProvider {
        val lastRequest = AtomicReference<OperationRequest>()
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        override val category: OperationCategory = OperationCategory.MAC
        override fun algorithms(): List<AlgorithmDescriptor> = listOf(ECHO, TAMPER, ABORT, FAIL, SLOW).map(::descriptor)
        override fun validate(request: OperationRequest): List<ValidationFinding> {
            val rounds = request.parameters.integerValue(ROUNDS) ?: 1
            return if (rounds > MAX_VALID_ROUNDS) listOf(ValidationFinding(ROUNDS, "Too many rounds")) else emptyList()
        }
        override fun execute(request: OperationRequest): OperationResult {
            lastRequest.set(request)
            return when (request.algorithmId) {
                ECHO -> OperationResult(request.input.reversedArray(), Outcome.SUCCEEDED, mapOf("rounds" to "echo"), listOf(WARNING))
                TAMPER -> OperationResult(ByteArray(0), Outcome.INTEGRITY_FAILURE, mapOf("tag" to "mismatch"))
                ABORT -> OperationResult(ByteArray(0), Outcome.CANCELLED)
                FAIL -> throw IllegalStateException("boom")
                else -> slow(request)
            }
        }
        override fun streamingSupported(algorithmId: String): Boolean = algorithmId == ECHO
        private fun slow(request: OperationRequest): OperationResult {
            started.countDown()
            while (!request.cancellation.cancelled) {
                LockSupport.parkNanos(POLL_NANOS)
            }
            stopped.countDown()
            return OperationResult(ByteArray(0), Outcome.SUCCEEDED)
        }
        private fun descriptor(id: String) = AlgorithmDescriptor(
            id = id,
            displayName = id,
            category = OperationCategory.MAC,
            standardReference = "test",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        ROUNDS, "Rounds", ParameterKind.INTEGER, required = false,
                        defaultValue = ParameterValue.Integer(1), minimum = 1, maximum = 10
                    )
                )
            ),
            supportsDirection = true
        )
    }
    private val provider = FakeProvider()
    private val registry = OperationRegistry(listOf(provider))
    private val engine = ExecutionEngine(registry, 2)
    private val utility = CryptoOperationUtility(CryptoUtilityCatalog.specFor(OperationCategory.MAC), registry, engine)
    @AfterTest
    fun closeEngine() {
        engine.close()
    }
    private fun request(
        input: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(input.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)
    private fun algorithm(id: String) = mapOf(CryptoOptionKeys.ALGORITHM to id)
    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
    private fun awaited(latch: CountDownLatch) = assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS))
    @Test
    fun `utility options map onto the provider operation request`() {
        val options = mapOf(
            CryptoOptionKeys.DIRECTION to "reverse",
            CryptoOptionKeys.INPUT_ENCODING to "HEX",
            CryptoOptionKeys.EXPECTED_VALUE to "0a0b",
            CryptoOptionKeys.parameterKey(ROUNDS) to "3"
        )
        val result = utility.run(request("6869", options))
        val sent = provider.lastRequest.get()
        assertEquals(ECHO, sent.algorithmId)
        assertEquals(OperationDirection.REVERSE, sent.direction)
        assertContentEquals("hi".toByteArray(), sent.input)
        assertContentEquals(byteArrayOf(0x0a, 0x0b), sent.expectedValue)
        assertEquals(3L, sent.parameters.integerValue(ROUNDS))
        assertNull(sent.keyMaterial)
        assertEquals("ih", text(result.output))
        assertEquals(ECHO, result.details[CryptoResultMapper.DETAIL_ALGORITHM_ID])
        assertEquals("RAW", result.details[CryptoResultMapper.DETAIL_OUTPUT_ENCODING])
        assertEquals(listOf(WARNING), result.warnings)
        val forward = utility.run(request("hi"))
        assertEquals("6968", text(forward.output))
        assertEquals(SyntaxStyle.PLAIN_HEX, forward.outputSyntax)
        assertEquals(1L, provider.lastRequest.get().parameters.integerValue(ROUNDS))
        assertTrue(utility.supportsStreaming())
    }
    @Test
    fun `provider findings map to parameter option keys`() {
        val tooMany = mapOf(CryptoOptionKeys.parameterKey(ROUNDS) to "7")
        val finding = utility.validate(request("hi", tooMany)).single()
        assertEquals(CryptoOptionKeys.parameterKey(ROUNDS), finding.optionKey)
        assertEquals("Too many rounds", finding.reason)
        val outOfBounds = utility.validate(request("hi", mapOf(CryptoOptionKeys.parameterKey(ROUNDS) to "11"))).single()
        assertTrue(outOfBounds.reason.contains("between 1 and 10"), outOfBounds.reason)
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = assertIs<UtilityOutcome.ValidationFailed>(executor.run(utility, request("hi", tooMany)))
            assertEquals(listOf(finding), outcome.findings)
        }
    }
    @Test
    fun `integrity failure stays distinct from an operation failure`() {
        val integrity = assertFailsWith<CryptoIntegrityFailure> { utility.run(request("hi", algorithm(TAMPER))) }
        assertIs<SignatureException>(integrity)
        assertEquals(TAMPER, integrity.algorithmId)
        assertEquals("mismatch", integrity.details["tag"])
        val failure = assertFailsWith<CryptoOperationFailure> { utility.run(request("hi", algorithm(FAIL))) }
        assertEquals("boom", failure.reason)
        assertEquals(IllegalStateException::class.java.name, failure.causeType)
        UtilityExecutor(workerCount = 1).use { executor ->
            val tampered = assertIs<UtilityOutcome.Failed>(executor.run(utility, request("hi", algorithm(TAMPER))))
            assertEquals(CryptoIntegrityFailure::class.java.name, tampered.exceptionType)
            val failed = assertIs<UtilityOutcome.Failed>(executor.run(utility, request("hi", algorithm(FAIL))))
            assertEquals(CryptoOperationFailure::class.java.name, failed.exceptionType)
            assertEquals("boom", failed.message)
        }
    }
    @Test
    fun `cancelled provider outcome maps to a cancellation`() {
        val cancelled = assertFailsWith<CryptoOperationCancelled> { utility.run(request("hi", algorithm(ABORT))) }
        assertEquals(ABORT, cancelled.algorithmId)
        UtilityExecutor(workerCount = 1).use { executor ->
            assertIs<UtilityOutcome.Cancelled>(executor.run(utility, request("hi", algorithm(ABORT))))
        }
    }
    @Test
    fun `cancelling the request token stops a slow provider`() {
        val flag = AtomicBoolean(false)
        val token = object : CancellationToken {
            override val cancelled: Boolean
                get() = flag.get()
        }
        val pending = CompletableFuture.supplyAsync { utility.run(request("hi", algorithm(SLOW), token)) }
        awaited(provider.started)
        flag.set(true)
        val error = assertFailsWith<ExecutionException> { pending.get(WAIT_SECONDS, TimeUnit.SECONDS) }
        assertIs<CryptoOperationCancelled>(error.cause)
        awaited(provider.stopped)
    }
    @Test
    fun `executor cancel stops the slow provider`() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val execution = executor.submit(utility, request("hi", algorithm(SLOW)))
            awaited(provider.started)
            execution.cancel()
            assertIs<UtilityOutcome.Cancelled>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
            awaited(provider.stopped)
        }
    }
    @Test
    fun `executor timeout stops the slow provider`() {
        val limits = UtilityLimits(UtilityLimits.DEFAULT_MAX_INPUT_BYTES, TIMEOUT_MILLIS)
        val policy = UtilityLimitPolicy().withOverride(utility.descriptor.id, limits)
        UtilityExecutor(policy, 1).use { executor ->
            val execution = executor.submit(utility, request("hi", algorithm(SLOW)))
            val outcome = execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS)
            assertEquals(TIMEOUT_MILLIS, assertIs<UtilityOutcome.TimedOut>(outcome).timeoutMillis)
            awaited(provider.stopped)
        }
    }
    private companion object {
        const val ECHO = "FAKE-ECHO"
        const val TAMPER = "FAKE-TAMPER"
        const val ABORT = "FAKE-ABORT"
        const val FAIL = "FAKE-FAIL"
        const val SLOW = "FAKE-SLOW"
        const val ROUNDS = "rounds"
        const val MAX_VALID_ROUNDS = 5L
        const val WARNING = "fake warning"
        const val TIMEOUT_MILLIS = 200L
        const val WAIT_SECONDS = 5L
        const val POLL_NANOS = 1_000_000L
    }
}
