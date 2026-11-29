package com.sk.devutils.util.convert

import com.sk.devutils.i18n.Messages
import java.text.ParseException

class ImageConvertFormatException(
    val detectedFormat: String?,
    cause: Throwable?
) : ParseException(formatMessage(detectedFormat), 0) {
    init {
        if (cause != null) initCause(cause)
    }

    private companion object {
        fun formatMessage(detectedFormat: String?): String =
            if (detectedFormat == null) {
                Messages.text("utility.image-convert.invalid.unreadable")
            } else {
                Messages.text("utility.image-convert.invalid.corrupt", detectedFormat)
            }
    }
}

class ImageConvertPixelLimitExceeded(
    val width: Long,
    val height: Long,
    val maxPixels: Long
) : OutOfMemoryError(
    Messages.text("utility.image-convert.invalid.pixelLimit", width.toString(), height.toString(), maxPixels.toString())
)
