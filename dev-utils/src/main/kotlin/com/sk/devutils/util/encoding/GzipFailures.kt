package com.sk.devutils.util.encoding

import java.text.ParseException

class GzipFormatFailure(
    val algorithm: String,
    val suggestedAlgorithms: List<String>,
    cause: Throwable?
) : ParseException(formatMessage(algorithm, suggestedAlgorithms), 0) {
    init {
        if (cause != null) initCause(cause)
    }

    private companion object {
        fun formatMessage(algorithm: String, suggested: List<String>): String {
            val hint = if (suggested.isEmpty()) "" else "; try ${suggested.joinToString(", ")}"
            return "The input is not valid $algorithm data$hint"
        }
    }
}

class GzipOutputLimitExceeded(
    val limitBytes: Long
) : OutOfMemoryError("The decompressed output exceeds the limit of $limitBytes bytes")

class GzipOperationCancelled : InterruptedException("The gzip operation was cancelled")
