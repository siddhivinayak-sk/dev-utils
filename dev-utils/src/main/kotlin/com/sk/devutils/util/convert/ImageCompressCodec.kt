package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.spi.PreviewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.ImageWriteParam
import javax.imageio.ImageWriter
import javax.imageio.event.IIOReadProgressListener
import javax.imageio.event.IIOWriteProgressListener
import javax.imageio.metadata.IIOMetadata
import javax.imageio.plugins.jpeg.JPEGImageWriteParam
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream

enum class ImageCompressFormat(
    val readerNames: Set<String>,
    val writerName: String,
    val extension: String,
    val mediaType: String
) {
    PNG(setOf("png"), "png", "png", "image/png"),
    JPG(setOf("jpeg", "jpg"), "jpeg", "jpg", "image/jpeg");

    companion object {
        val supportedNames: List<String> = entries.map { it.name }

        fun of(formatName: String): ImageCompressFormat? =
            entries.firstOrNull { formatName.lowercase(Locale.ROOT) in it.readerNames }
    }
}

internal class ImageCompressSource(
    val format: ImageCompressFormat,
    val image: IIOImage,
    val width: Int,
    val height: Int
)

internal class ImageCompressEncoding(val bytes: ByteArray, val metadataDropped: Boolean)

internal data class ImageCompressPngLayout(val colorType: Int, val bitDepth: Int)

internal object ImageCompressCodec {
    private const val PNG_PREVIEW_FORMAT = "png"
    private const val PNG_MAX_COMPRESSION = 0f
    private const val PERCENT = 100f
    private const val PNG_IHDR_BIT_DEPTH_OFFSET = 24
    private const val PNG_IHDR_COLOR_TYPE_OFFSET = 25
    private const val PNG_IHDR_TYPE_OFFSET = 12
    private const val PNG_IHDR_TYPE = "IHDR"

    fun decode(bytes: ByteArray, maxPixels: Long, cancellation: CancellationToken): ImageCompressSource =
        MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
            val reader = firstReader(stream) ?: throw ImageCompressUndecodableImage(null)
            try {
                val format = ImageCompressFormat.of(reader.formatName)
                    ?: throw ImageCompressUnsupportedFormat(
                        reader.formatName.uppercase(Locale.ROOT),
                        ImageCompressFormat.supportedNames
                    )
                reader.setInput(stream, true, false)
                read(reader, format, maxPixels, cancellation)
            } finally {
                reader.dispose()
            }
        }

    fun encode(
        source: ImageCompressSource,
        quality: Int,
        stripMetadata: Boolean,
        cancellation: CancellationToken
    ): ImageCompressEncoding {
        val metadata = if (stripMetadata) null else source.image.metadata
        if (metadata != null) {
            try {
                return ImageCompressEncoding(write(source, metadata, quality, cancellation), false)
            } catch (rejected: IOException) {
                checkCancelled(cancellation)
            } catch (rejected: RuntimeException) {
                checkCancelled(cancellation)
            }
        }
        return ImageCompressEncoding(write(source, null, quality, cancellation), metadata != null)
    }

    fun preview(bytes: ByteArray, format: ImageCompressFormat, width: Int, height: Int): PreviewModel.Image? {
        if (format == ImageCompressFormat.PNG) return PreviewModel.Image(bytes, width, height, format.name)
        return try {
            val image = ImageIO.read(MemoryCacheImageInputStream(ByteArrayInputStream(bytes))) ?: return null
            val buffer = ByteArrayOutputStream()
            val written = MemoryCacheImageOutputStream(buffer).use { ImageIO.write(image, PNG_PREVIEW_FORMAT, it) }
            if (written) PreviewModel.Image(buffer.toByteArray(), image.width, image.height, format.name) else null
        } catch (unreadable: IOException) {
            null
        } catch (malformed: RuntimeException) {
            null
        }
    }

    fun pngLayout(bytes: ByteArray): ImageCompressPngLayout? {
        if (bytes.size <= PNG_IHDR_COLOR_TYPE_OFFSET) return null
        val type = String(bytes, PNG_IHDR_TYPE_OFFSET, PNG_IHDR_TYPE.length, Charsets.US_ASCII)
        if (type != PNG_IHDR_TYPE) return null
        return ImageCompressPngLayout(
            bytes[PNG_IHDR_COLOR_TYPE_OFFSET].toInt() and 0xFF,
            bytes[PNG_IHDR_BIT_DEPTH_OFFSET].toInt() and 0xFF
        )
    }

    fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw ImageCompressCancelled()
    }

    private fun firstReader(stream: ImageInputStream): ImageReader? {
        val readers = ImageIO.getImageReaders(stream)
        return if (readers.hasNext()) readers.next() else null
    }

    private fun read(
        reader: ImageReader,
        format: ImageCompressFormat,
        maxPixels: Long,
        cancellation: CancellationToken
    ): ImageCompressSource {
        val width = decoding(cancellation) { reader.getWidth(0) }
        val height = decoding(cancellation) { reader.getHeight(0) }
        if (width.toLong() * height.toLong() > maxPixels) throw ImageCompressPixelLimitExceeded(width, height, maxPixels)
        checkCancelled(cancellation)
        reader.addIIOReadProgressListener(ImageCompressReadAbort(cancellation))
        val image = decoding(cancellation) { reader.readAll(0, null) }
        checkCancelled(cancellation)
        if (image.renderedImage == null) throw ImageCompressUndecodableImage(null)
        return ImageCompressSource(format, image, width, height)
    }

    private inline fun <T> decoding(cancellation: CancellationToken, block: () -> T): T =
        try {
            block()
        } catch (failure: IOException) {
            checkCancelled(cancellation)
            throw ImageCompressUndecodableImage(failure)
        } catch (failure: RuntimeException) {
            checkCancelled(cancellation)
            throw ImageCompressUndecodableImage(failure)
        }

    private fun write(
        source: ImageCompressSource,
        metadata: IIOMetadata?,
        quality: Int,
        cancellation: CancellationToken
    ): ByteArray {
        val writers = ImageIO.getImageWritersByFormatName(source.format.writerName)
        if (!writers.hasNext()) throw IOException("No ${source.format.name} image writer is available")
        val writer = writers.next()
        val output = ByteArrayOutputStream()
        try {
            MemoryCacheImageOutputStream(output).use { stream ->
                writer.output = stream
                writer.addIIOWriteProgressListener(ImageCompressWriteAbort(cancellation))
                val param = writeParam(writer, source.format, quality)
                writer.write(null, IIOImage(source.image.renderedImage, null, metadata), param)
            }
        } finally {
            writer.dispose()
        }
        checkCancelled(cancellation)
        return output.toByteArray()
    }

    private fun writeParam(writer: ImageWriter, format: ImageCompressFormat, quality: Int): ImageWriteParam {
        val param = writer.defaultWriteParam
        if (!param.canWriteCompressed()) return param
        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
        val types = param.compressionTypes
        if (param.compressionType == null && !types.isNullOrEmpty()) param.compressionType = types.first()
        param.compressionQuality = when (format) {
            ImageCompressFormat.PNG -> PNG_MAX_COMPRESSION
            ImageCompressFormat.JPG -> quality / PERCENT
        }
        if (param is JPEGImageWriteParam) param.optimizeHuffmanTables = true
        return param
    }

    private class ImageCompressReadAbort(private val cancellation: CancellationToken) : IIOReadProgressListener {
        override fun imageProgress(source: ImageReader, percentageDone: Float) {
            if (cancellation.cancelled) source.abort()
        }

        override fun sequenceStarted(source: ImageReader, minIndex: Int) = Unit

        override fun sequenceComplete(source: ImageReader) = Unit

        override fun imageStarted(source: ImageReader, imageIndex: Int) = Unit

        override fun imageComplete(source: ImageReader) = Unit

        override fun thumbnailStarted(source: ImageReader, imageIndex: Int, thumbnailIndex: Int) = Unit

        override fun thumbnailProgress(source: ImageReader, percentageDone: Float) = Unit

        override fun thumbnailComplete(source: ImageReader) = Unit

        override fun readAborted(source: ImageReader) = Unit
    }

    private class ImageCompressWriteAbort(private val cancellation: CancellationToken) : IIOWriteProgressListener {
        override fun imageProgress(source: ImageWriter, percentageDone: Float) {
            if (cancellation.cancelled) source.abort()
        }

        override fun imageStarted(source: ImageWriter, imageIndex: Int) = Unit

        override fun imageComplete(source: ImageWriter) = Unit

        override fun thumbnailStarted(source: ImageWriter, imageIndex: Int, thumbnailIndex: Int) = Unit

        override fun thumbnailProgress(source: ImageWriter, percentageDone: Float) = Unit

        override fun thumbnailComplete(source: ImageWriter) = Unit

        override fun writeAborted(source: ImageWriter) = Unit
    }
}
