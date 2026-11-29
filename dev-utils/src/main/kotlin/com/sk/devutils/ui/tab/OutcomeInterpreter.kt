package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException

sealed interface OutcomeView {
    val status: ApplicationStatus?

    data class Success(val result: UtilityResult, val elapsedMillis: Long) : OutcomeView {
        override val status: ApplicationStatus get() = ApplicationStatus.SUCCEEDED
    }

    data class Failure(
        val notice: ErrorNotice,
        val logLine: String,
        val findings: List<UtilityFinding> = emptyList()
    ) : OutcomeView {
        override val status: ApplicationStatus get() = ApplicationStatus.FAILED
    }

    data class ConfirmLargeInput(val inputBytes: Long, val limitBytes: Long) : OutcomeView {
        override val status: ApplicationStatus? get() = null
    }

    data object Cancelled : OutcomeView {
        override val status: ApplicationStatus get() = ApplicationStatus.READY
    }
}

object OutcomeInterpreter {
    fun interpret(outcome: UtilityOutcome): OutcomeView = when (outcome) {
        is UtilityOutcome.Succeeded -> OutcomeView.Success(outcome.result, outcome.elapsedMillis)
        is UtilityOutcome.ValidationFailed -> validationFailure(outcome.utilityId, outcome.findings)
        is UtilityOutcome.Failed -> executionFailure(outcome)
        is UtilityOutcome.Cancelled -> OutcomeView.Cancelled
        is UtilityOutcome.TimedOut -> timeoutFailure(outcome)
        is UtilityOutcome.ResourceLimitExceeded ->
            OutcomeView.ConfirmLargeInput(outcome.inputBytes, outcome.limitBytes)
    }

    fun interpretError(utilityId: String, error: Throwable): OutcomeView {
        val cause = unwrap(error)
        if (cause is CancellationException) return OutcomeView.Cancelled
        return failureFor(utilityId, cause)
    }

    fun failureFor(utilityId: String, error: Throwable): OutcomeView.Failure {
        val notice = RemediationCatalog.noticeFor(utilityId, error, null)
        return OutcomeView.Failure(notice, RemediationCatalog.failureLogLine(utilityId, error, notice.position))
    }

    private fun validationFailure(utilityId: String, findings: List<UtilityFinding>): OutcomeView.Failure {
        val first = findings.firstOrNull()
        val notice = if (first == null) {
            RemediationCatalog.noticeFor(utilityId, IllegalArgumentException(), null)
        } else {
            RemediationCatalog.noticeFor(utilityId, first)
        }
        val keys = findings.mapNotNull { it.optionKey }.distinct().joinToString(",")
        val location = notice.position?.let { " line=${it.line} column=${it.column}" } ?: ""
        val logLine = "utility=$utilityId error=validation kind=${FailureKind.VALIDATION} " +
            "findings=${findings.size} options=[$keys]$location"
        return OutcomeView.Failure(notice, logLine, findings)
    }

    private fun executionFailure(outcome: UtilityOutcome.Failed): OutcomeView.Failure {
        val error = outcome.error
        if (error != null) return failureFor(outcome.utilityId, error)
        val notice = RemediationCatalog.noticeFor(outcome.utilityId, UnclassifiedFailure(), null)
        val logLine = "utility=${outcome.utilityId} error=${outcome.exceptionType} kind=${notice.kind}"
        return OutcomeView.Failure(notice, logLine)
    }

    private fun timeoutFailure(outcome: UtilityOutcome.TimedOut): OutcomeView.Failure {
        val notice = RemediationCatalog.noticeFor(outcome.utilityId, TimeoutException(), null)
        val logLine = "utility=${outcome.utilityId} error=${TimeoutException::class.java.name} " +
            "kind=${notice.kind} timeoutMillis=${outcome.timeoutMillis}"
        return OutcomeView.Failure(notice, logLine)
    }

    private fun unwrap(error: Throwable): Throwable {
        var current = error
        while (current is CompletionException || current is ExecutionException) {
            current = current.cause ?: break
        }
        return current
    }

    private class UnclassifiedFailure : RuntimeException()
}
