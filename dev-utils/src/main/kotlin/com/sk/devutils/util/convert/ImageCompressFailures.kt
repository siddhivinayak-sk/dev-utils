package com.sk.devutils.util.convert

import java.text.ParseException

class ImageCompressUnsupportedFormat(
    val formatName: String,
    val supportedFormats: List<String>
) : ParseException(
    "The $formatName image format is not supported; supported formats are ${supportedFormats.joinToString(", ")}",
    0
)

class ImageCompressUndecodableImage(cause: Throwable?) : ParseException("The input is not a readable PNG or JPG image", 0) {
    init {
        if (cause != null) initCause(cause)
    }
}

class ImageCompressPixelLimitExceeded(
    val width: Int,
    val height: Int,
    val maxPixels: Long
) : OutOfMemoryError("The image is $width x $height pixels, which exceeds the limit of $maxPixels pixels")

class ImageCompressCancelled : InterruptedException("The image compression was cancelled")
