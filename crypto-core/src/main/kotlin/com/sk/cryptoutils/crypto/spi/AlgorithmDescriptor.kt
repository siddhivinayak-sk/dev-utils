package com.sk.cryptoutils.crypto.spi

data class AlgorithmDescriptor(
    val id: String,
    val displayName: String,
    val category: OperationCategory,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val keyRequirement: KeyRequirement,
    val parameterSchema: ParameterSchema,
    val supportsDirection: Boolean
)
