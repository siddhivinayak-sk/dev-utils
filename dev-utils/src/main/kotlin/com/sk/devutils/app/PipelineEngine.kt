package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.tab.ImageInputPreview
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.ui.tab.OutcomeInterpreter
import com.sk.devutils.ui.tab.OutcomeView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.Charset

class PipelineEngine(private val catalog: UtilityRegistry, private val executor: UtilityExecutor) {

    fun run(
        steps: List<PipelineStep>,
        seed: ByteArray,
        charset: Charset = Charsets.UTF_8,
        control: PipelineControl = PipelineControl(),
        listener: PipelineListener = PipelineListener.NONE,
        largeInput: LargeInputConfirmer = LargeInputConfirmer.DECLINE
    ): PipelineOutcome {
        require(steps.isNotEmpty()) { "A pipeline needs at least one step" }
        val completed = ArrayList<PipelineStepResult>(steps.size)
        var input = seed
        for ((index, step) in steps.withIndex()) {
            if (control.cancelled) return PipelineOutcome.Cancelled(index, completed.toList())
            val utility = catalog.find(step.utilityId)
                ?: return PipelineOutcome.StepFailed(unknownUtility(index, step.utilityId), completed.toList())
            val descriptor = utility.descriptor
            listener.stepStarted(index, steps.size, descriptor)
            val outcome = runStep(index, utility, step, input, charset, control, listener, largeInput)
            when (val view = interpret(descriptor.id, outcome)) {
                is OutcomeView.Success -> {
                    val result = PipelineStepResult(index, descriptor.id, descriptor.displayName, view.result, view.elapsedMillis)
                    completed += result
                    listener.stepFinished(result)
                    input = view.result.output
                }
                is OutcomeView.Failure ->
                    return PipelineOutcome.StepFailed(stepFailure(index, utility, view), completed.toList())
                is OutcomeView.ConfirmLargeInput, OutcomeView.Cancelled ->
                    return PipelineOutcome.Cancelled(index, completed.toList())
            }
        }
        return PipelineOutcome.Completed(completed.toList())
    }

    private fun runStep(
        index: Int,
        utility: Utility,
        step: PipelineStep,
        input: ByteArray,
        charset: Charset,
        control: PipelineControl,
        listener: PipelineListener,
        largeInput: LargeInputConfirmer
    ): UtilityOutcome {
        val descriptor = utility.descriptor
        val derived = ImageInputPreview.sniffedFormat(input)?.let { mapOf(OptionCondition.INPUT_FORMAT to it) }.orEmpty()
        val options = OptionValidator.requestValues(descriptor.options, step.options, derived)
        val findings = OptionValidator.findings(descriptor.options, options)
        if (findings.isNotEmpty()) return UtilityOutcome.ValidationFailed(descriptor.id, 0L, findings)
        if (descriptor.pipelineForbiddenWhen?.evaluate(options) == true) {
            return UtilityOutcome.ValidationFailed(
                descriptor.id, 0L, listOf(UtilityFinding(null, Messages.text("error.pipeline.sideEffect"), emptyList(), null))
            )
        }
        val request = UtilityRequest(
            input = input,
            secondaryInput = null,
            options = options,
            charset = charset,
            cancellation = control,
            progress = ProgressSink { percent -> listener.stepProgress(index, percent) }
        )
        val first = await(executor.submit(utility, request), control)
        if (first !is UtilityOutcome.ResourceLimitExceeded) return first
        val question = PipelineLargeInput(index, descriptor.displayName, first.inputBytes, first.limitBytes)
        if (control.cancelled || !largeInput.confirm(question)) return first
        return await(executor.submit(utility, request, confirmLargeInput = true), control)
    }

    private fun await(execution: UtilityExecution, control: PipelineControl): UtilityOutcome {
        control.attach(execution)
        try {
            return execution.outcome.join()
        } finally {
            control.detach(execution)
        }
    }

    private fun interpret(utilityId: String, outcome: UtilityOutcome): OutcomeView =
        try {
            OutcomeInterpreter.interpret(outcome)
        } catch (failure: RuntimeException) {
            OutcomeInterpreter.interpretError(utilityId, failure)
        }

    private fun stepFailure(index: Int, utility: Utility, failure: OutcomeView.Failure): PipelineFailure {
        val descriptor = utility.descriptor
        val inner = failure.notice
        val stepNumber = (index + 1).toString()
        val notice = inner.copy(
            message = Messages.text(STEP_FAILED_KEY, stepNumber, descriptor.displayName, inner.message)
        )
        return PipelineFailure(
            index = index,
            utilityId = descriptor.id,
            displayName = descriptor.displayName,
            notice = notice,
            logLine = "pipeline step=$stepNumber ${failure.logLine}",
            findings = failure.findings
        )
    }

    private fun unknownUtility(index: Int, utilityId: String): PipelineFailure {
        val stepNumber = (index + 1).toString()
        val notice = ErrorNotice(
            message = Messages.text(UNKNOWN_MESSAGE_KEY, stepNumber, utilityId),
            remediation = Messages.text(UNKNOWN_REMEDIATION_KEY, stepNumber, utilityId),
            position = null,
            kind = FailureKind.VALIDATION
        )
        return PipelineFailure(
            index = index,
            utilityId = utilityId,
            displayName = utilityId,
            notice = notice,
            logLine = "pipeline step=$stepNumber utility=$utilityId error=unknown-utility kind=${FailureKind.VALIDATION}"
        )
    }

    private companion object {
        const val STEP_FAILED_KEY = "pipeline.step.failed"
        const val UNKNOWN_MESSAGE_KEY = "error.pipeline.unknown.message"
        const val UNKNOWN_REMEDIATION_KEY = "error.pipeline.unknown.remediation"
    }
}
