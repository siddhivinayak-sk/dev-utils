package com.sk.cryptoutils.app

import com.sk.cryptoutils.crypto.spi.Outcome

data class ExecutionOutcome(
    val outcome: Outcome,
    val output: ByteArray,
    val elapsedMillis: Long,
    val inputBytes: Long,
    val outputBytes: Long,
    val details: Map<String, String>,
    val warnings: List<String>,
    val failureReason: String?,
    val exceptionType: String?
)
