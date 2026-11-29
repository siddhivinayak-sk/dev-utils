package com.sk.devutils.util.inspect

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class CronExpressionException(
    val position: TextPosition,
    val offset: Int,
    val field: String?,
    val reason: String,
    val allowedValues: List<String>
) : ParseException(reason, offset)
