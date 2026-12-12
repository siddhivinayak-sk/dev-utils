package com.sk.devutils.util.spi

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import java.nio.charset.Charset

data class UtilityRequest(
    val input: ByteArray,
    val secondaryInput: ByteArray?,
    val options: Map<String, String>,
    val charset: Charset,
    val cancellation: CancellationToken,
    val progress: ProgressSink,
    val executionId: String? = null
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UtilityRequest) return false
        return input.contentEquals(other.input) &&
            secondaryInput.contentEquals(other.secondaryInput) &&
            options == other.options &&
            charset == other.charset &&
            cancellation == other.cancellation &&
            progress == other.progress &&
            executionId == other.executionId
    }

    override fun hashCode(): Int {
        var result = input.contentHashCode()
        result = 31 * result + secondaryInput.contentHashCode()
        result = 31 * result + options.hashCode()
        result = 31 * result + charset.hashCode()
        result = 31 * result + cancellation.hashCode()
        result = 31 * result + progress.hashCode()
        result = 31 * result + (executionId?.hashCode() ?: 0)
        return result
    }
}
