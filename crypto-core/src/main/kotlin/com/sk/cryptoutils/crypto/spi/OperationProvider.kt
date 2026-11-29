package com.sk.cryptoutils.crypto.spi

interface OperationProvider {

    val category: OperationCategory

    fun algorithms(): List<AlgorithmDescriptor>

    fun validate(request: OperationRequest): List<ValidationFinding>

    fun execute(request: OperationRequest): OperationResult

    fun streamingSupported(algorithmId: String): Boolean
}
