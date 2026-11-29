package com.sk.devutils.util.format

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class JsonFormatterParseException(
    val position: TextPosition,
    val offset: Int,
    val reason: String,
    cause: Throwable?
) : ParseException(reason, offset) {
    init {
        if (cause != null) initCause(cause)
    }
}
