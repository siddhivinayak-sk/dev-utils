package com.sk.devutils.util.inspect

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class JwtMalformedException(
    val segment: String,
    val position: TextPosition,
    val offset: Int,
    val reason: String
) : ParseException(reason, offset)

class JwtKeyUnusableException(
    val reason: String,
    cause: Throwable?
) : IllegalArgumentException(reason, cause)
