package com.sk.devutils.app

data class UtilityLimits(
    val maxInputBytes: Long,
    val operationTimeoutMillis: Long?
) {
    init {
        require(maxInputBytes > 0) { "maxInputBytes must be positive" }
        require(operationTimeoutMillis == null || operationTimeoutMillis > 0) {
            "operationTimeoutMillis must be positive when set"
        }
    }

    companion object {
        const val DEFAULT_MAX_INPUT_BYTES: Long = 10L * 1024 * 1024
        const val DEFAULT_TIMEOUT_MILLIS: Long = 30_000L

        val DEFAULT: UtilityLimits = UtilityLimits(DEFAULT_MAX_INPUT_BYTES, DEFAULT_TIMEOUT_MILLIS)
    }
}

data class UtilityLimitPolicy(
    val defaults: UtilityLimits = UtilityLimits.DEFAULT,
    val overrides: Map<String, UtilityLimits> = emptyMap()
) {
    fun limitsFor(utilityId: String): UtilityLimits = overrides[utilityId] ?: defaults

    fun withOverride(utilityId: String, limits: UtilityLimits): UtilityLimitPolicy =
        copy(overrides = overrides + (utilityId to limits))
}
