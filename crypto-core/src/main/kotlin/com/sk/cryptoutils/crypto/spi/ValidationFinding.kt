package com.sk.cryptoutils.crypto.spi

data class ValidationFinding(
    val field: String,
    val reason: String,
    val allowedValues: List<String> = emptyList()
)
