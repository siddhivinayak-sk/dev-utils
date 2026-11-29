package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityResult
import java.security.SignatureException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OutcomeInterpreterTest {
    private val result = UtilityResult("ok".toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    @Test
    fun successAndCancellationMapToSucceededAndReady() {
        val success = assertIs<OutcomeView.Success>(OutcomeInterpreter.interpret(UtilityOutcome.Succeeded("u", 7, result)))
        assertSame(result, success.result)
        assertEquals(ApplicationStatus.SUCCEEDED, success.status)
        assertEquals(ApplicationStatus.READY, OutcomeInterpreter.interpret(UtilityOutcome.Cancelled("u", 1)).status)
        assertEquals(OutcomeView.Cancelled, OutcomeInterpreter.interpretError("u", CompletionException(CancellationException())))
    }

    @Test
    fun failedOutcomeUsesTheCapturedErrorAndLogsOnlyMetadata() {
        val error = SignatureException("token=SECRET-VALUE")
        val outcome = UtilityOutcome.Failed("jwt", 3, error.javaClass.name, error.message!!, error)
        val failure = assertIs<OutcomeView.Failure>(OutcomeInterpreter.interpret(outcome))
        assertEquals(FailureKind.INTEGRITY, failure.notice.kind)
        assertEquals(ApplicationStatus.FAILED, failure.status)
        assertTrue(failure.notice.remediation.isNotBlank())
        assertTrue(failure.logLine.contains("utility=jwt"))
        assertFalse(failure.logLine.contains("SECRET-VALUE"))
    }

    @Test
    fun failedOutcomeWithoutErrorStillCarriesARemediation() {
        val outcome = UtilityOutcome.Failed("u", 3, "com.example.Broken", "input=PRIVATE")
        val failure = assertIs<OutcomeView.Failure>(OutcomeInterpreter.interpret(outcome))
        assertTrue(failure.notice.message.isNotBlank())
        assertTrue(failure.notice.remediation.isNotBlank())
        assertTrue(failure.logLine.contains("com.example.Broken"))
        assertFalse(failure.logLine.contains("PRIVATE"))
    }

    @Test
    fun validationTimeoutAndResourceLimitAreMappedDistinctly() {
        val finding = UtilityFinding(null, "bad token", emptyList(), TextPosition(2, 5))
        val validation = assertIs<OutcomeView.Failure>(
            OutcomeInterpreter.interpret(UtilityOutcome.ValidationFailed("json", 1, listOf(finding)))
        )
        assertEquals(TextPosition(2, 5), validation.notice.position)
        assertEquals(listOf(finding), validation.findings)
        assertFalse(validation.logLine.contains("bad token"))
        val timeout = assertIs<OutcomeView.Failure>(OutcomeInterpreter.interpret(UtilityOutcome.TimedOut("regex", 9, 500)))
        assertEquals(FailureKind.RESOURCE, timeout.notice.kind)
        assertTrue(timeout.logLine.contains("timeoutMillis=500"))
        val limit = OutcomeInterpreter.interpret(UtilityOutcome.ResourceLimitExceeded("u", 0, 2048, 1024))
        assertEquals(OutcomeView.ConfirmLargeInput(2048, 1024), limit)
    }
}
