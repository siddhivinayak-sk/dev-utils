package com.sk.devutils.util.encoding
import com.sk.devutils.util.spi.PreviewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream
data class Base64ImageType(val mimeType: String, val format: String)
object Base64ImagePreview {
    private const val PNG_FORMAT = "png"
    private const val BMP_HEADER_LENGTH = 14
    private const val BMP_RESERVED_START = 6
    private const val BMP_RESERVED_END = 10
    private const val WEBP_HEADER_LENGTH = 12
    private const val WEBP_MARKER_OFFSET = 8
    private val pngSignature = bytesOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val jpegSignature = bytesOf(0xFF, 0xD8, 0xFF)
    private val gif87Signature = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val gif89Signature = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val bmpSignature = "BM".toByteArray(Charsets.US_ASCII)
    private val riffSignature = "RIFF".toByteArray(Charsets.US_ASCII)
    private val webpMarker = "WEBP".toByteArray(Charsets.US_ASCII)
    private val tiffLittleEndian = bytesOf(0x49, 0x49, 0x2A, 0x00)
    private val tiffBigEndian = bytesOf(0x4D, 0x4D, 0x00, 0x2A)
    private val png = Base64ImageType("image/png", "PNG")
    private val jpeg = Base64ImageType("image/jpeg", "JPEG")
    private val gif = Base64ImageType("image/gif", "GIF")
    private val bmp = Base64ImageType("image/bmp", "BMP")
    private val webp = Base64ImageType("image/webp", "WEBP")
    private val tiff = Base64ImageType("image/tiff", "TIFF")
    fun detect(bytes: ByteArray): Base64ImageType? = when {
        startsWith(bytes, pngSignature, 0) -> png
        startsWith(bytes, jpegSignature, 0) -> jpeg
        startsWith(bytes, gif87Signature, 0) || startsWith(bytes, gif89Signature, 0) -> gif
        isWebp(bytes) -> webp
        startsWith(bytes, tiffLittleEndian, 0) || startsWith(bytes, tiffBigEndian, 0) -> tiff
        isBmp(bytes) -> bmp
        else -> null
    }
    fun preview(bytes: ByteArray, type: Base64ImageType): PreviewModel.Image? =
        try {
            val image = ImageIO.read(MemoryCacheImageInputStream(ByteArrayInputStream(bytes)))
            if (image == null) {
                null
            } else {
                val buffer = ByteArrayOutputStream()
                val written = MemoryCacheImageOutputStream(buffer).use { ImageIO.write(image, PNG_FORMAT, it) }
                if (written) PreviewModel.Image(buffer.toByteArray(), image.width, image.height, type.format) else null
            }
        } catch (unreadable: IOException) {
            null
        } catch (malformed: RuntimeException) {
            null
        }
    private fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= WEBP_HEADER_LENGTH &&
            startsWith(bytes, riffSignature, 0) &&
            startsWith(bytes, webpMarker, WEBP_MARKER_OFFSET)
    private fun isBmp(bytes: ByteArray): Boolean =
        bytes.size >= BMP_HEADER_LENGTH &&
            startsWith(bytes, bmpSignature, 0) &&
            (BMP_RESERVED_START until BMP_RESERVED_END).all { bytes[it] == 0.toByte() }
    private fun startsWith(bytes: ByteArray, signature: ByteArray, offset: Int): Boolean =
        bytes.size >= offset + signature.size && signature.indices.all { bytes[offset + it] == signature[it] }
    private fun bytesOf(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
}
