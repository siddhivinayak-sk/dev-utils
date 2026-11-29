package com.sk.devutils.util.encoding

import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException

class BaseConvertDigitException(
    val index: Int,
    val position: TextPosition,
    val reason: String
) : ParseException(reason, index)

class BaseConvertOverflowException(
    val bitWidth: Int,
    val signed: Boolean,
    val negativeUnsigned: Boolean,
    val fittingWidths: List<Int>,
    val reason: String
) : ParseException(reason, 0)
