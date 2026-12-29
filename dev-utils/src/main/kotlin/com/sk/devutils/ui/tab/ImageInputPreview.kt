package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.convert.ImageConvertCodecs
import com.sk.devutils.util.convert.ImageConvertFormatException
import com.sk.devutils.util.convert.ImageConvertPixelLimitExceeded
import com.sk.devutils.util.convert.ImageConvertTool
import com.sk.devutils.util.spi.OutputKinds
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.IOException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ImageMetadata(
    val displayName: String,
    val format: String?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long
) {
    val formatText: String
        get() = format ?: Messages.text("image.input.format.unknown")

    val dimensionsText: String
        get() = if (width != null && height != null) {
            Messages.text("image.input.dimensions.value", width.toString(), height.toString())
        } else {
            Messages.text("image.input.dimensions.unknown")
        }

    val sizeText: String
        get() = ByteSizes.describe(sizeBytes)

    fun lines(): List<String> = listOf(
        displayName,
        Messages.text("image.input.format", formatText),
        Messages.text("image.input.dimensions", dimensionsText),
        Messages.text("image.input.size", sizeText)
    )
}

class LoadedImage(val metadata: ImageMetadata, val thumbnail: BufferedImage?, val image: BufferedImage? = thumbnail)

object ImageInputPreview {
    const val THUMBNAIL_SIZE = 240

    fun displayName(input: BinaryInput): String =
        if (ClipboardImageReader.isPasted(input)) Messages.text("image.input.pasted") else input.fileName

    fun load(input: BinaryInput, maxPixels: Long = ImageConvertTool.MAX_PIXELS): LoadedImage {
        val name = displayName(input)
        val size = input.size.toLong()
        return try {
            val decoded = ImageConvertCodecs.decode(input.bytes, maxPixels)
            val image = decoded.image
            val metadata = ImageMetadata(name, knownFormat(decoded.format) ?: sniffedFormat(input.bytes), image.width, image.height, size)
            LoadedImage(metadata, thumbnail(image, THUMBNAIL_SIZE), image)
        } catch (limit: ImageConvertPixelLimitExceeded) {
            LoadedImage(ImageMetadata(name, sniffedFormat(input.bytes), clamp(limit.width), clamp(limit.height), size), null)
        } catch (unreadable: ImageConvertFormatException) {
            LoadedImage(ImageMetadata(name, knownFormat(unreadable.detectedFormat) ?: sniffedFormat(input.bytes), null, null, size), null)
        } catch (failure: IOException) {
            LoadedImage(ImageMetadata(name, sniffedFormat(input.bytes), null, null, size), null)
        } catch (failure: RuntimeException) {
            LoadedImage(ImageMetadata(name, sniffedFormat(input.bytes), null, null, size), null)
        } catch (failure: OutOfMemoryError) {
            LoadedImage(ImageMetadata(name, sniffedFormat(input.bytes), null, null, size), null)
        }
    }

    fun fit(width: Int, height: Int, bound: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && bound > 0) { "Sizes must be positive" }
        if (width <= bound && height <= bound) return width to height
        val scale = min(bound.toDouble() / width, bound.toDouble() / height)
        return max(1, (width * scale).roundToInt()).coerceAtMost(bound) to max(1, (height * scale).roundToInt()).coerceAtMost(bound)
    }

    fun thumbnail(image: BufferedImage, bound: Int): BufferedImage {
        val (targetWidth, targetHeight) = fit(image.width, image.height, bound)
        if (targetWidth == image.width && targetHeight == image.height) return image
        var current = image
        var width = image.width
        var height = image.height
        do {
            width = max(targetWidth, width / 2)
            height = max(targetHeight, height / 2)
            current = scaled(current, width, height)
        } while (width != targetWidth || height != targetHeight)
        return current
    }

    private fun scaled(image: BufferedImage, width: Int, height: Int): BufferedImage {
        val target = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = target.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.drawImage(image, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return target
    }

    private fun knownFormat(format: String?): String? =
        format?.takeIf { it.isNotBlank() && it != ImageConvertTool.UNKNOWN_FORMAT }

    fun sniffedFormat(bytes: ByteArray): String? =
        OutputKinds.sniff(bytes)?.first?.takeIf { it in IMAGE_EXTENSIONS }?.uppercase(Locale.ROOT)

    private fun clamp(value: Long): Int = value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "gif", "bmp", "tiff", "webp")
}
