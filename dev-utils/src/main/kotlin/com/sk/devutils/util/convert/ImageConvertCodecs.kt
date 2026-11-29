package com.sk.devutils.util.convert

import com.luciad.imageio.webp.WebPImageReaderSpi
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream

internal class ImageConvertDecoded(val image: BufferedImage, val format: String, val frames: Int)

internal class ImageConvertEncoding(val lossless: Boolean, val quality: Int?)

internal object ImageConvertCodecs {
    private const val LOSSY_TYPE = "lossy"
    private const val LOSSLESS_TYPE = "lossless"
    private const val QUALITY_SCALE = 100f
    private const val PNG_FORMAT = "png"

    private val writerProbe = ImageConvertWriterProbe()

    fun writableTargets(): Set<ImageConvertFormat> = writerProbe.writableTargets()

    fun webpNativeAvailable(): Boolean = writerProbe.webpNativeAvailable()

    fun webpNativeFailure(): Throwable? = writerProbe.webpFailure()

    fun decode(
        bytes: ByteArray,
        maxPixels: Long,
        writers: ImageConvertWriterProbe = writerProbe
    ): ImageConvertDecoded =
        MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val reader = preferredReader(ImageIO.getImageReaders(stream), writers.webpNativeAvailable())
                ?: throw ImageConvertFormatException(null, null)
            val format = ImageConvertFormat.nameFor(reader.originatingProvider?.formatNames)
            try {
                reader.setInput(stream, false, true)
                read(reader, format, maxPixels)
            } catch (unreadable: IOException) {
                throw ImageConvertFormatException(format, unreadable)
            } catch (malformed: RuntimeException) {
                throw ImageConvertFormatException(format, malformed)
            } finally {
                reader.dispose()
            }
        }

    fun encode(
        image: BufferedImage,
        format: ImageConvertFormat,
        encoding: ImageConvertEncoding,
        writers: ImageConvertWriterProbe = writerProbe
    ): ByteArray {
        val writer = writers.openWriter(format) ?: throw IllegalArgumentException(format.name)
        try {
            val encodable = if (writer.originatingProvider.canEncodeImage(image)) {
                image
            } else {
                ImageConvertRaster.standardize(image)
            }
            val param = writer.defaultWriteParam
            if (param.canWriteCompressed()) configure(param, encoding)
            val buffer = ByteArrayOutputStream()
            MemoryCacheImageOutputStream(buffer).use { output ->
                writer.output = output
                writer.write(null, IIOImage(encodable, null, null), param)
            }
            return buffer.toByteArray()
        } finally {
            writer.dispose()
        }
    }

    fun previewPng(bytes: ByteArray, format: ImageConvertFormat, fallback: BufferedImage): ByteArray {
        if (format == ImageConvertFormat.PNG) return bytes
        val decoded = try {
            ImageIO.read(MemoryCacheImageInputStream(ByteArrayInputStream(bytes)))
        } catch (unreadable: IOException) {
            null
        }
        return pngOf(decoded ?: fallback)
    }

    fun previewPng(bytes: ByteArray, sourceFormat: String, image: BufferedImage): ByteArray =
        if (ImageConvertFormat.of(sourceFormat) == ImageConvertFormat.PNG) bytes else pngOf(image)

    private fun pngOf(image: BufferedImage): ByteArray {
        val buffer = ByteArrayOutputStream()
        val written = MemoryCacheImageOutputStream(buffer).use { ImageIO.write(image, PNG_FORMAT, it) }
        if (written) return buffer.toByteArray()
        val standard = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(standard).use { ImageIO.write(ImageConvertRaster.standardize(image), PNG_FORMAT, it) }
        return standard.toByteArray()
    }

    private fun preferredReader(readers: Iterator<ImageReader>, native: Boolean): ImageReader? {
        val candidates = readers.asSequence().toList()
        val chosen = candidates.firstOrNull { native && it.originatingProvider is WebPImageReaderSpi }
            ?: candidates.firstOrNull { it.originatingProvider !is WebPImageReaderSpi }
            ?: candidates.firstOrNull()
        candidates.filter { it !== chosen }.forEach { it.dispose() }
        return chosen
    }

    private fun read(reader: ImageReader, format: String?, maxPixels: Long): ImageConvertDecoded {
        val width = reader.getWidth(0).toLong()
        val height = reader.getHeight(0).toLong()
        if (width <= 0 || height <= 0) throw ImageConvertFormatException(format, null)
        if (width * height > maxPixels) throw ImageConvertPixelLimitExceeded(width, height, maxPixels)
        val frames = try {
            reader.getNumImages(true)
        } catch (unknown: IOException) {
            -1
        }
        val image = reader.read(0, reader.defaultReadParam) ?: throw ImageConvertFormatException(format, null)
        return ImageConvertDecoded(image, format ?: ImageConvertTool.UNKNOWN_FORMAT, frames)
    }

    private fun configure(param: ImageWriteParam, encoding: ImageConvertEncoding) {
        val wanted = if (encoding.lossless) LOSSLESS_TYPE else LOSSY_TYPE
        val types: List<String> = param.compressionTypes.orEmpty().filterNotNull()
        val type = types.firstOrNull { it.lowercase(Locale.ROOT) == wanted }
        if (type == null && (encoding.lossless || encoding.quality == null)) return
        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
        if (type != null) {
            param.compressionType = type
        } else if (param.compressionType == null && types.isNotEmpty()) {
            param.compressionType = types.first()
        }
        encoding.quality?.let { param.compressionQuality = it / QUALITY_SCALE }
    }

}
