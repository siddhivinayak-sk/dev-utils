package com.sk.devutils.util.spi

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object OutputKinds {

    const val DEFAULT_BINARY_EXTENSION = "bin"
    const val DEFAULT_BINARY_MEDIA_TYPE = "application/octet-stream"

    private const val TAB = 0x09
    private const val LINE_FEED = 0x0A
    private const val CARRIAGE_RETURN = 0x0D
    private const val FIRST_PRINTABLE = 0x20
    private const val BMP_MIN_SIZE = 26
    private const val DER_HEADER_SIZE = 4
    private const val DER_SEQUENCE = 0x30
    private const val DER_LONG_LENGTH_TWO_BYTES = 0x82
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8

    private val PNG = signature(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG = signature(0xFF, 0xD8, 0xFF)
    private val GIF87 = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val GIF89 = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val BMP = "BM".toByteArray(Charsets.US_ASCII)
    private val TIFF_LITTLE = signature(0x49, 0x49, 0x2A, 0x00)
    private val TIFF_BIG = signature(0x4D, 0x4D, 0x00, 0x2A)
    private val RIFF = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WEBP = "WEBP".toByteArray(Charsets.US_ASCII)
    private const val WEBP_OFFSET = 8
    private val GZIP = signature(0x1F, 0x8B)
    private val ZIP_LOCAL = signature(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EMPTY = signature(0x50, 0x4B, 0x05, 0x06)
    private val ZIP_SPANNED = signature(0x50, 0x4B, 0x07, 0x08)
    private val PDF = "%PDF-".toByteArray(Charsets.US_ASCII)

    fun classify(bytes: ByteArray, charset: Charset): OutputKind {
        if (bytes.isEmpty()) return OutputKind.TEXT
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return OutputKind.BINARY
        }
        val control = text.codePoints().anyMatch { it < FIRST_PRINTABLE && it != TAB && it != LINE_FEED && it != CARRIAGE_RETURN }
        return if (control) OutputKind.BINARY else OutputKind.TEXT
    }

    fun binaryType(bytes: ByteArray): Pair<String, String> =
        sniff(bytes) ?: (DEFAULT_BINARY_EXTENSION to DEFAULT_BINARY_MEDIA_TYPE)

    fun asBinary(result: UtilityResult): UtilityResult {
        val (extension, mediaType) = binaryType(result.output)
        return result.copy(outputKind = OutputKind.BINARY, fileExtension = extension, mediaType = mediaType)
    }

    fun classified(result: UtilityResult, charset: Charset): UtilityResult =
        if (classify(result.output, charset) == OutputKind.BINARY) asBinary(result) else result

    fun sniff(bytes: ByteArray): Pair<String, String>? = when {
        startsWith(bytes, PNG) -> "png" to "image/png"
        startsWith(bytes, JPEG) -> "jpg" to "image/jpeg"
        startsWith(bytes, GIF87) || startsWith(bytes, GIF89) -> "gif" to "image/gif"
        startsWith(bytes, TIFF_LITTLE) || startsWith(bytes, TIFF_BIG) -> "tiff" to "image/tiff"
        startsWith(bytes, RIFF) && startsWith(bytes, WEBP, WEBP_OFFSET) -> "webp" to "image/webp"
        startsWith(bytes, GZIP) -> "gz" to "application/gzip"
        startsWith(bytes, ZIP_LOCAL) || startsWith(bytes, ZIP_EMPTY) || startsWith(bytes, ZIP_SPANNED) -> "zip" to "application/zip"
        startsWith(bytes, PDF) -> "pdf" to "application/pdf"
        isDerCertificate(bytes) -> "der" to "application/pkix-cert"
        bytes.size >= BMP_MIN_SIZE && startsWith(bytes, BMP) -> "bmp" to "image/bmp"
        else -> null
    }

    private fun isDerCertificate(bytes: ByteArray): Boolean {
        if (bytes.size <= DER_HEADER_SIZE) return false
        if (unsigned(bytes[0]) != DER_SEQUENCE || unsigned(bytes[1]) != DER_LONG_LENGTH_TWO_BYTES) return false
        val length = (unsigned(bytes[2]) shl BITS_PER_BYTE) or unsigned(bytes[3])
        return length > 0 && DER_HEADER_SIZE + length <= bytes.size && unsigned(bytes[DER_HEADER_SIZE]) == DER_SEQUENCE
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray, offset: Int = 0): Boolean {
        if (bytes.size < offset + prefix.size) return false
        return prefix.indices.all { bytes[offset + it] == prefix[it] }
    }

    private fun unsigned(value: Byte): Int = value.toInt() and BYTE_MASK

    private fun signature(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
}
