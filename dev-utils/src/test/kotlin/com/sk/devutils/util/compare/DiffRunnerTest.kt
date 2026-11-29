package com.sk.devutils.util.compare

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DiffRunnerTest {
    private val direct = Executor { it.run() }
    private val idle = Executor { }

    @Test
    fun completedRunCarriesTheReport() {
        val run = DiffRunner(direct).start("a\nb", "a\nc", DiffOptions(), timeoutMillis = 5_000L)
        val outcome = assertIs<DiffOutcome.Completed>(run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertEquals(1, outcome.report.changed)
    }

    @Test
    fun sharedWorkersComputeOffTheCallingThread() {
        val run = DiffRunner().start("x", "y", DiffOptions(), timeoutMillis = null)
        assertIs<DiffOutcome.Completed>(run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    @Test
    fun runExceedingTheTimeoutIsExpiredAndCancelled() {
        val run = DiffRunner(idle).start("a", "b", DiffOptions(), timeoutMillis = 50L)
        assertEquals(DiffOutcome.TimedOut(50L), run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertTrue(run.cancelled)
    }

    @Test
    fun cancelCompletesTheRunAsCancelled() {
        val run = DiffRunner(idle).start("a", "b", DiffOptions(), timeoutMillis = null)
        run.cancel()
        assertEquals(DiffOutcome.Cancelled, run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertTrue(run.cancelled)
    }

    @Test
    fun cancelledParentTokenYieldsCancelledOutcome() {
        val parent = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        val run = DiffRunner(direct).start("a", "b", DiffOptions(), timeoutMillis = null, cancellation = parent)
        assertEquals(DiffOutcome.Cancelled, run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    @Test
    fun rejectedSubmissionYieldsFailedOutcome() {
        val rejecting = Executor { throw RejectedExecutionException("closed") }
        val run = DiffRunner(rejecting).start("a", "b", DiffOptions(), timeoutMillis = null)
        val outcome = assertIs<DiffOutcome.Failed>(run.outcome.get(WAIT_SECONDS, TimeUnit.SECONDS))
        assertIs<RejectedExecutionException>(outcome.error)
    }

    @Test
    fun nonPositiveTimeoutIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            DiffRunner(direct).start("a", "b", DiffOptions(), timeoutMillis = 0L)
        }
    }

    private companion object {
        const val WAIT_SECONDS = 5L
    }
}
