package com.sk.devutils.util.convert

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class TimestampValueException(
    val index: Int,
    val position: TextPosition,
    val reason: String
) : ParseException(reason, index)

class TimestampRangeException(
    val reason: String
) : ParseException(reason, 0)
