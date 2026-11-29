package com.sk.devutils.util.validate

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException
import java.util.concurrent.CancellationException

class XmlValidatorParseFailure(
    val reason: String,
    val position: TextPosition?,
    cause: Throwable?
) : ParseException(reason, 0) {
    init {
        if (cause != null) initCause(cause)
    }
}

class XmlValidatorCancelled : CancellationException("The XML validation operation was cancelled")
