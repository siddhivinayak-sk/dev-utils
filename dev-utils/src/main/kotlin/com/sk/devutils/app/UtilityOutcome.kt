package com.sk.devutils.app

import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityResult

sealed interface UtilityOutcome {
    val utilityId: String
    val elapsedMillis: Long

    data class Succeeded(
        override val utilityId: String,
        override val elapsedMillis: Long,
        val result: UtilityResult
    ) : UtilityOutcome

    data class ValidationFailed(
        override val utilityId: String,
        override val elapsedMillis: Long,
        val findings: List<UtilityFinding>
    ) : UtilityOutcome

    data class Failed(
        override val utilityId: String,
        override val elapsedMillis: Long,
        val exceptionType: String,
        val message: String,
        val error: Throwable? = null
    ) : UtilityOutcome

    data class Cancelled(
        override val utilityId: String,
        override val elapsedMillis: Long
    ) : UtilityOutcome

    data class TimedOut(
        override val utilityId: String,
        override val elapsedMillis: Long,
        val timeoutMillis: Long
    ) : UtilityOutcome

    data class ResourceLimitExceeded(
        override val utilityId: String,
        override val elapsedMillis: Long,
        val inputBytes: Long,
        val limitBytes: Long
    ) : UtilityOutcome
}
