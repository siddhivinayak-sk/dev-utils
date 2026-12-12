package com.sk.devutils.app
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
class UtilityExecutorTest {
    private class FakeUtility(
        private val validator: (UtilityRequest) -> List<UtilityFinding> = { emptyList() },
        private val action: (UtilityRequest) -> ByteArray = { it.input },
        sideEffectAware: Boolean = false,
        sideEffectAwareWhen: OptionCondition? = null
    ) : Utility {
        val runs = AtomicInteger()
        override val descriptor = UtilityDescriptor(
            id = FAKE_ID,
            displayName = "Fake",
            category = UtilityCategory.ENCODING,
            summary = "fake utility",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sideEffectAwareExecution = sideEffectAware,
            sideEffectAwareWhen = sideEffectAwareWhen
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = validator(request)
        override fun run(request: UtilityRequest): UtilityResult {
            runs.incrementAndGet()
            return UtilityResult(action(request), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }
        override fun supportsStreaming(): Boolean = false
    }
    private class Polling {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val token = AtomicReference<CancellationToken>()
        fun await(request: UtilityRequest): ByteArray {
            token.set(request.cancellation)
            started.countDown()
            while (!request.cancellation.cancelled) {
                LockSupport.parkNanos(POLL_NANOS)
            }
            stopped.countDown()
            return ByteArray(0)
        }
    }
    private fun request(
        input: String,
        secondary: String? = null,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        input.toByteArray(Charsets.UTF_8),
        secondary?.toByteArray(Charsets.UTF_8),
        emptyMap(),
        Charsets.UTF_8,
        cancellation,
        ProgressSink.IGNORED
    )
    private fun policy(maxBytes: Long, timeoutMillis: Long?) =
        UtilityLimitPolicy().withOverride(FAKE_ID, UtilityLimits(maxBytes, timeoutMillis))
    private fun awaited(latch: CountDownLatch) = assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS))
    @Test
    fun `successful run returns the utility result`() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = assertIs<UtilityOutcome.Succeeded>(executor.run(FakeUtility(), request("abc")))
            assertEquals(FAKE_ID, outcome.utilityId)
            assertEquals("abc", String(outcome.result.output, Charsets.UTF_8))
            assertEquals(0, executor.runningCount())
        }
    }
    @Test
    fun `validation findings short circuit the run`() {
        val finding = UtilityFinding("mode", "Unknown mode", listOf("a", "b"), null)
        val utility = FakeUtility(validator = { listOf(finding) })
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = assertIs<UtilityOutcome.ValidationFailed>(executor.run(utility, request("abc")))
            assertEquals(listOf(finding), outcome.findings)
            assertEquals(0, utility.runs.get())
        }
    }
    @Test
    fun `thrown exception becomes a failed outcome`() {
        val utility = FakeUtility(action = { throw IllegalStateException("broken input") })
        UtilityExecutor(workerCount = 1).use { executor ->
            val outcome = assertIs<UtilityOutcome.Failed>(executor.run(utility, request("abc")))
            assertEquals(IllegalStateException::class.java.name, outcome.exceptionType)
            assertEquals("broken input", outcome.message)
        }
    }
    @Test
    fun `interrupted exception becomes a cancelled outcome`() {
        val utility = FakeUtility(action = { throw InterruptedException("stop") })
        UtilityExecutor(workerCount = 1).use { executor ->
            assertIs<UtilityOutcome.Cancelled>(executor.run(utility, request("abc")))
        }
    }
    @Test
    fun `timeout cancels the token and reports the bound`() {
        val polling = Polling()
        val utility = FakeUtility(action = polling::await)
        UtilityExecutor(policy(UtilityLimits.DEFAULT_MAX_INPUT_BYTES, TIMEOUT_MILLIS), 1).use { executor ->
            val execution = executor.submit(utility, request("abc"))
            val outcome = assertIs<UtilityOutcome.TimedOut>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
            assertEquals(TIMEOUT_MILLIS, outcome.timeoutMillis)
            assertTrue(outcome.elapsedMillis >= TIMEOUT_MILLIS - TIMER_SLACK_MILLIS)
            awaited(polling.stopped)
            assertTrue(polling.token.get().cancelled)
            val control = assertIs<UtilityCancellation>(execution.cancellation)
            assertTrue(control.timedOut)
            assertTrue(control.cancelled)
        }
    }
    @Test
    fun `null timeout lets a slow operation finish`() {
        val release = CountDownLatch(1)
        val utility = FakeUtility(action = {
            release.await(WAIT_SECONDS, TimeUnit.SECONDS)
            it.input
        })
        UtilityExecutor(policy(UtilityLimits.DEFAULT_MAX_INPUT_BYTES, null), 1).use { executor ->
            val execution = executor.submit(utility, request("abc"))
            assertFailsWith<TimeoutException> { execution.outcome.get(TIMEOUT_MILLIS * 2, TimeUnit.MILLISECONDS) }
            release.countDown()
            assertIs<UtilityOutcome.Succeeded>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        }
    }
    @Test
    fun `input over the limit is gated unless confirmed`() {
        val utility = FakeUtility()
        UtilityExecutor(policy(LIMIT_BYTES, null), 1).use { executor ->
            val oversized = request("abc", "de")
            assertTrue(executor.exceedsResourceLimit(utility, oversized))
            val gated = executor.submit(utility, oversized)
            assertTrue(gated.outcome.isDone)
            assertEquals(UtilityOutcome.ResourceLimitExceeded(FAKE_ID, 0L, 5L, LIMIT_BYTES), gated.outcome.join())
            assertEquals(0, utility.runs.get())
            assertIs<UtilityOutcome.Succeeded>(executor.run(utility, oversized, confirmLargeInput = true))
            val atLimit = request("ab", "cd")
            assertFalse(executor.exceedsResourceLimit(utility, atLimit))
            assertIs<UtilityOutcome.Succeeded>(executor.run(utility, atLimit))
            executor.limitPolicy = UtilityLimitPolicy()
            assertIs<UtilityOutcome.Succeeded>(executor.run(utility, oversized))
            assertEquals(3, utility.runs.get())
        }
    }
    @Test
    fun `explicit cancel stops the polling utility`() {
        val polling = Polling()
        val utility = FakeUtility(action = polling::await)
        UtilityExecutor(workerCount = 1).use { executor ->
            val execution = executor.submit(utility, request("abc"))
            awaited(polling.started)
            execution.cancel()
            assertIs<UtilityOutcome.Cancelled>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
            awaited(polling.stopped)
            assertFalse(assertIs<UtilityCancellation>(execution.cancellation).timedOut)
            assertEquals(0, executor.runningCount())
        }
    }

    @Test
    fun `side-effect-aware cancellation waits for the worker result`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val receivedId = AtomicReference<String?>()
        val utility = FakeUtility(action = {
            receivedId.set(it.executionId)
            started.countDown()
            release.await(WAIT_SECONDS, TimeUnit.SECONDS)
            it.input
        }, sideEffectAware = true)
        val executor = UtilityExecutor(workerCount = 1)
        val execution = executor.submit(utility, request("finished"))
        awaited(started)
        execution.cancel()
        assertFalse(execution.outcome.isDone)
        assertEquals(1, executor.runningCount())
        release.countDown()
        val outcome = assertIs<UtilityOutcome.Succeeded>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals("finished", String(outcome.result.output, Charsets.UTF_8))
        assertEquals(execution.id, receivedId.get())
        assertEquals(0, executor.runningCount())
        executor.close()
    }

    @Test
    fun `conditional side-effect metadata preserves the selected operation outcome`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val utility = FakeUtility(
            action = {
                started.countDown()
                release.await(WAIT_SECONDS, TimeUnit.SECONDS)
                it.input
            },
            sideEffectAwareWhen = OptionCondition.Equals("mode", "mutate")
        )
        val executor = UtilityExecutor(workerCount = 1)
        val execution = executor.submit(
            utility,
            request("finished").copy(options = mapOf("mode" to "mutate"))
        )
        awaited(started)
        execution.cancel()
        assertFalse(execution.outcome.isDone)
        release.countDown()
        assertIs<UtilityOutcome.Succeeded>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        executor.close()
    }

    @Test
    fun `side-effect-aware queued cancellation is settled by its worker`() {
        val blockerStarted = CountDownLatch(1)
        val releaseBlocker = CountDownLatch(1)
        val blocker = FakeUtility(action = {
            blockerStarted.countDown()
            releaseBlocker.await(WAIT_SECONDS, TimeUnit.SECONDS)
            it.input
        })
        val queuedUtility = FakeUtility(sideEffectAware = true)
        val executor = UtilityExecutor(workerCount = 1)
        val first = executor.submit(blocker, request("blocker"))
        awaited(blockerStarted)
        val queued = executor.submit(queuedUtility, request("queued"))
        queued.cancel()
        assertFalse(queued.outcome.isDone)
        assertEquals(2, executor.runningCount())
        releaseBlocker.countDown()
        assertIs<UtilityOutcome.Cancelled>(queued.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals(0, queuedUtility.runs.get())
        assertIs<UtilityOutcome.Succeeded>(first.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        executor.close()
    }

    @Test
    fun `side-effect-aware timeout requests cancellation without discarding completion`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val utility = FakeUtility(action = {
            started.countDown()
            release.await(WAIT_SECONDS, TimeUnit.SECONDS)
            it.input
        }, sideEffectAware = true)
        val executor = UtilityExecutor(policy(UtilityLimits.DEFAULT_MAX_INPUT_BYTES, TIMEOUT_MILLIS), 1)
        val execution = executor.submit(utility, request("finished"))
        awaited(started)
        Thread.sleep(TIMEOUT_MILLIS * 2)
        assertFalse(execution.outcome.isDone)
        assertTrue(assertIs<UtilityCancellation>(execution.cancellation).timedOut)
        release.countDown()
        val outcome = assertIs<UtilityOutcome.Succeeded>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals("finished", String(outcome.result.output, Charsets.UTF_8))
        executor.close()
    }

    @Test
    fun `shutdown requests side-effect cancellation and preserves its result`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val utility = FakeUtility(action = {
            started.countDown()
            release.await(WAIT_SECONDS, TimeUnit.SECONDS)
            it.input
        }, sideEffectAware = true)
        val executor = UtilityExecutor(workerCount = 1)
        val execution = executor.submit(utility, request("finished"))
        awaited(started)
        executor.close()
        assertFalse(execution.outcome.isDone)
        assertEquals(1, executor.runningCount())
        release.countDown()
        assertIs<UtilityOutcome.Succeeded>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals(0, executor.runningCount())
    }

    @Test
    fun `rejected side-effect submission returns a terminal outcome`() {
        val executor = UtilityExecutor(workerCount = 1)
        executor.close()
        val execution = executor.submit(FakeUtility(sideEffectAware = true), request("queued"))
        assertIs<UtilityOutcome.Failed>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals(0, executor.runningCount())
    }
    @Test
    fun `cancel by execution id stops the utility`() {
        val polling = Polling()
        val utility = FakeUtility(action = polling::await)
        UtilityExecutor(workerCount = 1).use { executor ->
            val execution = executor.submit(utility, request("abc"))
            awaited(polling.started)
            assertEquals(1, executor.runningCount())
            executor.cancel(execution.id)
            assertIs<UtilityOutcome.Cancelled>(execution.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
            awaited(polling.stopped)
            executor.cancel("unknown-execution")
        }
    }
    @Test
    fun `pre-cancelled request token is reported as cancelled`() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        val utility = FakeUtility()
        UtilityExecutor(workerCount = 1).use { executor ->
            assertIs<UtilityOutcome.Cancelled>(executor.run(utility, request("abc", cancellation = cancelled)))
            assertEquals(0, utility.runs.get())
        }
    }
    @Test
    fun `validate runs on a worker thread`() {
        val thread = AtomicReference<String>()
        val finding = UtilityFinding(null, "Input is empty", emptyList(), null)
        val utility = FakeUtility(validator = {
            thread.set(Thread.currentThread().name)
            listOf(finding)
        })
        UtilityExecutor(workerCount = 1).use { executor ->
            assertEquals(listOf(finding), executor.validate(utility, request("")).get(WAIT_SECONDS, TimeUnit.SECONDS))
            assertTrue(thread.get().startsWith("dev-utils-exec-"))
        }
    }
    @Test
    fun `limits reject non-positive bounds and default per utility`() {
        assertFailsWith<IllegalArgumentException> { UtilityLimits(0, null) }
        assertFailsWith<IllegalArgumentException> { UtilityLimits(1, 0) }
        val custom = UtilityLimits(LIMIT_BYTES, TIMEOUT_MILLIS)
        val limitPolicy = UtilityLimitPolicy().withOverride(FAKE_ID, custom)
        assertEquals(custom, limitPolicy.limitsFor(FAKE_ID))
        assertEquals(UtilityLimits(10L * 1024 * 1024, 30_000L), limitPolicy.limitsFor("other"))
    }
    private companion object {
        const val FAKE_ID = "fake"
        const val LIMIT_BYTES = 4L
        const val TIMEOUT_MILLIS = 150L
        const val TIMER_SLACK_MILLIS = 20L
        const val WAIT_SECONDS = 5L
        const val POLL_NANOS = 1_000_000L
    }
}
