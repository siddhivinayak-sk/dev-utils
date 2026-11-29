package com.sk.devutils.app

import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityResult

data class PipelineStepResult(
    val index: Int,
    val utilityId: String,
    val displayName: String,
    val result: UtilityResult,
    val elapsedMillis: Long
) {
    val stepNumber: Int get() = index + 1
}

data class PipelineFailure(
    val index: Int,
    val utilityId: String,
    val displayName: String,
    val notice: ErrorNotice,
    val logLine: String,
    val findings: List<UtilityFinding> = emptyList()
) {
    val stepNumber: Int get() = index + 1
}

data class PipelineLargeInput(
    val index: Int,
    val displayName: String,
    val inputBytes: Long,
    val limitBytes: Long
)

sealed interface PipelineOutcome {
    val steps: List<PipelineStepResult>

    data class Completed(override val steps: List<PipelineStepResult>) : PipelineOutcome {
        val output: ByteArray get() = steps.last().result.output
        val elapsedMillis: Long get() = steps.sumOf { it.elapsedMillis }
    }

    data class StepFailed(
        val failure: PipelineFailure,
        override val steps: List<PipelineStepResult>
    ) : PipelineOutcome

    data class Cancelled(
        val index: Int,
        override val steps: List<PipelineStepResult>
    ) : PipelineOutcome
}

interface PipelineListener {
    fun stepStarted(index: Int, total: Int, descriptor: UtilityDescriptor) {}

    fun stepProgress(index: Int, percentComplete: Int) {}

    fun stepFinished(result: PipelineStepResult) {}

    companion object {
        val NONE: PipelineListener = object : PipelineListener {}
    }
}

fun interface LargeInputConfirmer {
    fun confirm(request: PipelineLargeInput): Boolean

    companion object {
        val DECLINE: LargeInputConfirmer = LargeInputConfirmer { false }
        val ACCEPT: LargeInputConfirmer = LargeInputConfirmer { true }
    }
}
