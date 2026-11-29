package com.sk.cryptoutils.crypto.spi

data class OperationResult(
    val output: ByteArray,
    val outcome: Outcome,
    val details: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList()
)
