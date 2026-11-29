package com.sk.devutils.util.format

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class SqlFormatterFailure(
    val reason: String,
    val position: TextPosition?,
    offset: Int,
    cause: Throwable?
) : ParseException(reason, offset) {
    init {
        if (cause != null) initCause(cause)
    }
}

class SqlFormatterCancelled : InterruptedException("The SQL formatting operation was cancelled")
