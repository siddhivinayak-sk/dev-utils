package com.sk.devutils.util.format

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class XmlFormatterParseFailure(
    val reason: String,
    val position: TextPosition?,
    cause: Throwable?
) : ParseException(reason, 0) {
    init {
        if (cause != null) initCause(cause)
    }
}

class XmlFormatterCancelled : InterruptedException("The XML formatting operation was cancelled")
