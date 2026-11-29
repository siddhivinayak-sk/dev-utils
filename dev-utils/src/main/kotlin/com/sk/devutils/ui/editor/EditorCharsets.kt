package com.sk.devutils.ui.editor

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

data class CharsetDetection(val charset: Charset, val bomLength: Int)

data class DecodedText(val text: String, val charset: Charset)

data class UnrepresentableChar(val index: Int, val codePoint: Int, val line: Int, val column: Int) {
    val display: String
        get() = if (Character.isISOControl(codePoint) || Character.isWhitespace(codePoint) ||
            Character.getType(codePoint) == Character.SURROGATE.toInt()
        ) {
            ""
        } else {
            String(Character.toChars(codePoint))
        }

    val unicodeName: String
        get() = "U+" + Integer.toHexString(codePoint).uppercase(Locale.ROOT).padStart(UNICODE_DIGITS, '0')

    private companion object {
        const val UNICODE_DIGITS = 4
    }
}

sealed interface ReencodeOutcome {
    data class Encoded(val charset: Charset, val bytes: ByteArray) : ReencodeOutcome {
        override fun equals(other: Any?): Boolean =
            other is Encoded && other.charset == charset && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = 31 * charset.hashCode() + bytes.contentHashCode()
    }

    data class Unrepresentable(
        val target: Charset,
        val character: UnrepresentableChar,
        val suggestion: Charset?
    ) : ReencodeOutcome
}

object EditorCharsets {
    private const val UTF_16_SAMPLE_PAIRS = 4_096
    private const val UTF_16_ZERO_RATIO = 0.3
    private const val UTF_16_OTHER_RATIO = 0.05
    private const val WINDOWS_1252 = "windows-1252"
    private const val UTF_32_LE = "UTF-32LE"
    private const val UTF_32_BE = "UTF-32BE"
    private val UTF_8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF_32_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)
    private val UTF_32_BE_BOM = byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte())
    private val UTF_16_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF_16_BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    val selectable: List<Charset> by lazy {
        listOfNotNull(
            Charsets.UTF_8,
            Charsets.UTF_16,
            Charsets.UTF_16LE,
            Charsets.UTF_16BE,
            supported(UTF_32_LE),
            supported(UTF_32_BE),
            Charsets.ISO_8859_1,
            supported(WINDOWS_1252),
            Charsets.US_ASCII
        )
    }

    private val suggestionOrder: List<Charset> by lazy {
        listOfNotNull(Charsets.UTF_8, Charsets.UTF_16, supported(WINDOWS_1252), Charsets.ISO_8859_1)
    }

    fun detect(bytes: ByteArray): CharsetDetection {
        bomCharset(bytes)?.let { return it }
        utf16WithoutBom(bytes)?.let { return CharsetDetection(it, 0) }
        if (isValidUtf8(bytes)) return CharsetDetection(Charsets.UTF_8, 0)
        return CharsetDetection(supported(WINDOWS_1252) ?: Charsets.ISO_8859_1, 0)
    }

    fun likelyFor(text: CharSequence, current: Charset): Charset =
        if (firstUnrepresentable(text, current) == null) current else Charsets.UTF_8

    fun decode(bytes: ByteArray, charset: Charset? = null): DecodedText {
        val detection = if (charset == null) detect(bytes) else explicitDetection(bytes, charset)
        val body = ByteBuffer.wrap(bytes, detection.bomLength, bytes.size - detection.bomLength)
        val decoder = detection.charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return DecodedText(decoder.decode(body).toString(), detection.charset)
    }

    fun byteLength(text: CharSequence, charset: Charset): Long {
        if (charset == Charsets.UTF_8) return utf8Length(text)
        if (text.isEmpty()) return 0
        return charset.encode(CharBuffer.wrap(text)).remaining().toLong()
    }

    fun firstUnrepresentable(text: CharSequence, charset: Charset): UnrepresentableChar? =
        if (charset.newEncoder().canEncode(text)) null else scanUnrepresentable(text, charset)

    fun reencode(text: CharSequence, target: Charset): ReencodeOutcome {
        val failure = firstUnrepresentable(text, target)
            ?: return ReencodeOutcome.Encoded(target, encodeStrict(text, target))
        val suggestion = suggestionOrder.firstOrNull { it != target && firstUnrepresentable(text, it) == null }
        return ReencodeOutcome.Unrepresentable(target, failure, suggestion)
    }

    private fun encodeStrict(text: CharSequence, charset: Charset): ByteArray {
        val encoder = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buffer = try {
            encoder.encode(CharBuffer.wrap(text))
        } catch (failure: CharacterCodingException) {
            charset.encode(CharBuffer.wrap(text))
        }
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return bytes
    }

    private fun scanUnrepresentable(text: CharSequence, charset: Charset): UnrepresentableChar? {
        val encoder = charset.newEncoder()
        var line = 1
        var lineStart = 0
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            val width = Character.charCount(codePoint)
            val unit = text.subSequence(index, index + width)
            val lone = width == 1 && Character.isSurrogate(text[index])
            if (lone || !encoder.canEncode(unit)) {
                return UnrepresentableChar(index, codePoint, line, index - lineStart + 1)
            }
            if (text[index] == '\n' || (text[index] == '\r' && (index + 1 >= text.length || text[index + 1] != '\n'))) {
                line++
                lineStart = index + 1
            }
            index += width
        }
        return null
    }

    private fun utf8Length(text: CharSequence): Long {
        var total = 0L
        var index = 0
        while (index < text.length) {
            val current = text[index]
            total += when {
                current.code < 0x80 -> 1
                current.code < 0x800 -> 2
                Character.isHighSurrogate(current) && index + 1 < text.length &&
                    Character.isLowSurrogate(text[index + 1]) -> {
                    index++
                    4
                }
                Character.isSurrogate(current) -> 1
                else -> 3
            }
            index++
        }
        return total
    }

    private fun explicitDetection(bytes: ByteArray, charset: Charset): CharsetDetection {
        val bom = bomCharset(bytes)
        return CharsetDetection(charset, if (bom != null && bom.charset == charset) bom.bomLength else 0)
    }

    private fun bomCharset(bytes: ByteArray): CharsetDetection? {
        val utf32Le = supported(UTF_32_LE)
        val utf32Be = supported(UTF_32_BE)
        return when {
            startsWith(bytes, UTF_8_BOM) -> CharsetDetection(Charsets.UTF_8, UTF_8_BOM.size)
            utf32Le != null && startsWith(bytes, UTF_32_LE_BOM) -> CharsetDetection(utf32Le, UTF_32_LE_BOM.size)
            utf32Be != null && startsWith(bytes, UTF_32_BE_BOM) -> CharsetDetection(utf32Be, UTF_32_BE_BOM.size)
            startsWith(bytes, UTF_16_LE_BOM) -> CharsetDetection(Charsets.UTF_16LE, UTF_16_LE_BOM.size)
            startsWith(bytes, UTF_16_BE_BOM) -> CharsetDetection(Charsets.UTF_16BE, UTF_16_BE_BOM.size)
            else -> null
        }
    }

    private fun utf16WithoutBom(bytes: ByteArray): Charset? {
        val pairs = minOf(bytes.size / 2, UTF_16_SAMPLE_PAIRS)
        if (pairs == 0) return null
        var evenZeros = 0
        var oddZeros = 0
        for (pair in 0 until pairs) {
            if (bytes[pair * 2] == 0.toByte()) evenZeros++
            if (bytes[pair * 2 + 1] == 0.toByte()) oddZeros++
        }
        val evenRatio = evenZeros.toDouble() / pairs
        val oddRatio = oddZeros.toDouble() / pairs
        return when {
            oddRatio >= UTF_16_ZERO_RATIO && evenRatio <= UTF_16_OTHER_RATIO -> Charsets.UTF_16LE
            evenRatio >= UTF_16_ZERO_RATIO && oddRatio <= UTF_16_OTHER_RATIO -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (failure: CharacterCodingException) {
            false
        }
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun supported(name: String): Charset? =
        if (Charset.isSupported(name)) Charset.forName(name) else null
}
