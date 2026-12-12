package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.AppLogger
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecution
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.OneShotOptions

interface TabRunView {
    fun runStarted()
    fun runFinished()
    fun showResult(result: UtilityResult)
    fun showFailure(failure: OutcomeView.Failure)
    fun showAutoRunFailure(failure: OutcomeView.Failure) = showFailure(failure)
    fun clearFailure()
    fun restoreEntry(entry: HistoryEntry)
    fun statusChanged(status: ApplicationStatus)
    fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean
}

class TabRunController(
    private val tab: UtilityTab,
    private val executor: UtilityExecutor,
    val history: OperationHistory,
    private val view: TabRunView,
    private val dispatcher: (() -> Unit) -> Unit,
    private val failureLog: (String) -> Unit = AppLogger::warn
) {
    private var current: UtilityExecution? = null
    private var currentAuto = false

    val running: Boolean
        get() = current != null

    fun run(input: RunInput, confirmLargeInput: Boolean = false, auto: Boolean = false): Boolean {
        if (current != null) return false
        val utilityId = tab.utilityId
        var execution: UtilityExecution? = null
        val failure = attempt {
            view.clearFailure()
            if (!auto) view.statusChanged(ApplicationStatus.WORKING)
            view.runStarted()
            val request = UtilityRequest(
                input = input.primaryBytes(),
                secondaryInput = input.secondaryBytes(),
                options = input.options,
                charset = input.charset,
                cancellation = CancellationToken.NEVER,
                progress = ProgressSink.IGNORED
            )
            execution = executor.submit(tab.utility, request, confirmLargeInput)
        }
        val submitted = execution
        if (failure != null || submitted == null) {
            finish(OutcomeInterpreter.failureFor(utilityId, failure ?: IllegalStateException()), input, auto)
            return false
        }
        current = submitted
        currentAuto = auto
        submitted.outcome.whenComplete { outcome, error ->
            dispatcher { complete(submitted, input, outcome, error) }
        }
        return true
    }

    fun cancel() {
        current?.cancel()
    }

    fun restore(entry: HistoryEntry): Boolean {
        if (current != null) return false
        val failure = attempt { view.restoreEntry(entry) }
        if (failure != null) {
            applyFailure(OutcomeInterpreter.failureFor(tab.utilityId, failure))
            return false
        }
        tab.inputText = entry.input.inputText
        tab.options = OneShotOptions.reset(tab.utility.descriptor, entry.input.options)
        tab.output = entry.result
        return true
    }

    private fun complete(execution: UtilityExecution, input: RunInput, outcome: UtilityOutcome?, error: Throwable?) {
        if (current !== execution) return
        current = null
        val auto = currentAuto
        currentAuto = false
        val utilityId = tab.utilityId
        var interpreted: OutcomeView? = null
        val failure = attempt {
            interpreted = when {
                outcome != null -> OutcomeInterpreter.interpret(outcome)
                else -> OutcomeInterpreter.interpretError(utilityId, error ?: IllegalStateException())
            }
        }
        finish(interpreted ?: OutcomeInterpreter.failureFor(utilityId, failure ?: IllegalStateException()), input, auto)
    }

    private fun finish(outcome: OutcomeView, input: RunInput, auto: Boolean) {
        when (outcome) {
            is OutcomeView.Success -> applySuccess(outcome, input, auto)
            is OutcomeView.Failure -> applyFailure(outcome, auto)
            is OutcomeView.ConfirmLargeInput -> if (!auto) {
                if (confirmed(outcome)) {
                    notifyFinished()
                    run(input, confirmLargeInput = true)
                    return
                }
                notifyStatus(ApplicationStatus.READY)
            }
            OutcomeView.Cancelled -> if (!auto) notifyStatus(ApplicationStatus.READY)
        }
        notifyFinished()
    }

    private fun applySuccess(success: OutcomeView.Success, input: RunInput, auto: Boolean) {
        val failure = attempt { view.showResult(success.result) }
        if (failure != null) {
            applyFailure(OutcomeInterpreter.failureFor(tab.utilityId, failure), auto)
            return
        }
        tab.output = success.result
        if (auto) return
        history.record(input.copy(options = OneShotOptions.reset(tab.utility.descriptor, input.options)),
            success.result, success.elapsedMillis)
        notifyStatus(ApplicationStatus.SUCCEEDED)
    }

    private fun applyFailure(failure: OutcomeView.Failure, auto: Boolean = false) {
        if (!auto) failureLog(failure.logLine)
        val shown = attempt { if (auto) view.showAutoRunFailure(failure) else view.showFailure(failure) }
        if (shown != null) {
            failureLog("utility=${tab.utilityId} error=${shown.javaClass.name} stage=notice")
        }
        if (!auto) notifyStatus(ApplicationStatus.FAILED)
    }

    private fun confirmed(request: OutcomeView.ConfirmLargeInput): Boolean {
        var answer = false
        val failure = attempt { answer = view.confirmLargeInput(request.inputBytes, request.limitBytes) }
        return failure == null && answer
    }

    private fun notifyStatus(status: ApplicationStatus) {
        attempt { view.statusChanged(status) }
    }

    private fun notifyFinished() {
        attempt { view.runFinished() }
    }

    private inline fun attempt(block: () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (failure: Exception) {
            failure
        } catch (failure: LinkageError) {
            failure
        } catch (failure: StackOverflowError) {
            failure
        } catch (failure: OutOfMemoryError) {
            failure
        }
}
