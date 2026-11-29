package com.sk.devutils.util.convert

import java.util.Locale

internal enum class ImageConvertFormat(
    val imageIoName: String,
    val lossy: Boolean,
    val alpha: Boolean,
    val aliases: Set<String>,
    val extension: String,
    val mediaType: String
) {
    PNG("png", false, true, setOf("png"), "png", "image/png"),
    JPG("jpeg", true, false, setOf("jpeg", "jpg"), "jpg", "image/jpeg"),
    GIF("gif", false, true, setOf("gif"), "gif", "image/gif"),
    BMP("bmp", false, false, setOf("bmp"), "bmp", "image/bmp"),
    TIFF("tiff", false, true, setOf("tiff", "tif"), "tiff", "image/tiff"),
    WEBP("webp", true, true, setOf("webp"), "webp", "image/webp");

    companion object {
        fun of(name: String?): ImageConvertFormat? = entries.firstOrNull { it.name == name }

        fun nameFor(formatNames: Array<String>?): String? {
            val lower = formatNames.orEmpty().map { it.lowercase(Locale.ROOT) }
            return entries.firstOrNull { format -> lower.any { it in format.aliases } }?.name
                ?: formatNames?.firstOrNull()?.uppercase(Locale.ROOT)
        }
    }
}
