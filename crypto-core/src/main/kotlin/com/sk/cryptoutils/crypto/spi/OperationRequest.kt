package com.sk.cryptoutils.crypto.spi

data class OperationRequest(
    val algorithmId: String,
    val direction: OperationDirection,
    val parameters: ParameterValues,
    val keyMaterial: KeyMaterial?,
    val input: ByteArray,
    val additionalData: ByteArray? = null,
    val expectedValue: ByteArray? = null,
    val progress: ProgressSink = ProgressSink.IGNORED,
    val cancellation: CancellationToken = CancellationToken.NEVER
)
