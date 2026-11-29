package com.sk.devutils.util.inspect

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class CertificateDecoderParseException(
    val position: TextPosition?,
    val offset: Int,
    val reason: String,
    cause: Throwable?
) : ParseException(reason, offset) {
    init {
        if (cause != null) initCause(cause)
    }
}
