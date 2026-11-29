package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.encoding.EscapeContext
import com.sk.devutils.util.encoding.EscapeSettings
import com.sk.devutils.util.encoding.EscapeSyntaxException
import com.sk.devutils.util.encoding.HtmlEntityCodec
import com.sk.devutils.util.encoding.UrlDecoding
import com.sk.devutils.util.encoding.UrlPercentCodec
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

enum class MagicDecoderScheme(val markerBased: Boolean) {
    BASE64(false),
    BASE64URL(false),
    BASE32(false),
    HEX(false),
    URL_PERCENT(true),
    HTML_ENTITY(true),
    UNICODE_ESCAPE(true)
}

enum class MagicDecoderSignal(val weight: Int) {
    SHAPE(35),
    STRUCTURE(15),
    TEXT(30),
    MOSTLY_TEXT(15),
    NESTED(10),
    LENGTH(10),
    MARKERS(10),
    SHORT(-20),
    PLAIN_WORD(-25),
    SPACES(-15)
}

data class MagicDecoderCandidate(
    val scheme: MagicDecoderScheme,
    val confidence: Int,
    val signals: List<MagicDecoderSignal>,
    val bytes: ByteArray,
    val text: String?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MagicDecoderCandidate) return false
        return scheme == other.scheme &&
            confidence == other.confidence &&
            signals == other.signals &&
            bytes.contentEquals(other.bytes) &&
            text == other.text
    }

    override fun hashCode(): Int {
        var result = scheme.hashCode()
        result = 31 * result + confidence
        result = 31 * result + signals.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + (text?.hashCode() ?: 0)
        return result
    }
}

object MagicDecoderDetector {
    const val MIN_CONFIDENCE = 30
    const val PEEL_CONFIDENCE = 50
    const val MIN_ENCODED_LENGTH = 4
    const val SHORT_LENGTH = 8
    const val LONG_LENGTH = 16
    const val TEXT_RATIO = 0.95
    const val MOSTLY_TEXT_RATIO = 0.75
    const val WORD_RATIO = 0.4
    const val MAX_CONFIDENCE = 100

    private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val BASE64URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val HEX_DIGITS = "0123456789abcdefABCDEF"
    private const val BASE64_QUARTET = 4
    private const val BASE32_OCTET = 8
    private const val MAX_BASE64_PADDING = 2
    private const val MAX_BASE32_PADDING = 6
    private const val ASCII_LIMIT = 0x80
    private val PERCENT_ESCAPE = Regex("%[0-9A-Fa-f]{2}")
    private val UNICODE_ESCAPE = Regex("\\\\u[0-9A-Fa-f]{4}")
    private val BASE64_SPARE_BITS = mapOf(2 to 0x0F, 3 to 0x03)
    private val BASE32_SPARE_BITS = mapOf(2 to 0x03, 4 to 0x0F, 5 to 0x01, 7 to 0x07)
    private val BASE32_INVALID_REMAINDERS = setOf(1, 3, 6)
    private val ranking = compareByDescending<MagicDecoderCandidate> { it.confidence }.thenBy { it.scheme.ordinal }

    private class Shape(val bytes: ByteArray, val signals: List<MagicDecoderSignal>)

    fun detect(text: String, cancellation: CancellationToken = CancellationToken.NEVER): List<MagicDecoderCandidate> =
        MagicDecoderScheme.entries
            .mapNotNull { evaluate(text, it, cancellation, true) }
            .filter { it.confidence >= MIN_CONFIDENCE }
            .sortedWith(ranking)

    fun evaluate(
        text: String,
        scheme: MagicDecoderScheme,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): MagicDecoderCandidate? = evaluate(text, scheme, cancellation, true)

    fun best(
        text: String,
        minimum: Int,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): MagicDecoderCandidate? = detect(text, cancellation).firstOrNull { it.confidence >= minimum }

    private fun evaluate(
        text: String,
        scheme: MagicDecoderScheme,
        cancellation: CancellationToken,
        probeNested: Boolean
    ): MagicDecoderCandidate? {
        if (cancellation.cancelled) throw CancellationException(MagicDecoderTool.ID)
        val shape = shapeOf(text, scheme, cancellation) ?: return null
        if (shape.bytes.isEmpty()) return null
        val decoded = strictUtf8(shape.bytes)
        if (decoded == text) return null
        val signals = shape.signals.toMutableList()
        textSignal(decoded)?.let { signals += it }
        if (probeNested && decoded != null && looksEncoded(decoded, cancellation)) signals += MagicDecoderSignal.NESTED
        val confidence = signals.sumOf { it.weight }.coerceIn(0, MAX_CONFIDENCE)
        return MagicDecoderCandidate(scheme, confidence, signals, shape.bytes, decoded)
    }

    private fun looksEncoded(text: String, cancellation: CancellationToken): Boolean =
        MagicDecoderScheme.entries.any { scheme ->
            val probe = evaluate(text, scheme, cancellation, false)
            probe != null && probe.confidence >= PEEL_CONFIDENCE
        }

    private fun shapeOf(text: String, scheme: MagicDecoderScheme, cancellation: CancellationToken): Shape? =
        when (scheme) {
            MagicDecoderScheme.URL_PERCENT -> percentShape(text, cancellation)
            MagicDecoderScheme.HTML_ENTITY -> htmlShape(text, cancellation)
            MagicDecoderScheme.UNICODE_ESCAPE -> unicodeShape(text, cancellation)
            else -> baseShape(text, scheme)
        }

    private fun baseShape(text: String, scheme: MagicDecoderScheme): Shape? {
        val compact = text.filterNot { it.isWhitespace() }
        val data = compact.trimEnd('=')
        val padding = compact.length - data.length
        if (data.length < MIN_ENCODED_LENGTH || !conforms(scheme, data, padding, compact.length)) return null
        val decoded = EncodingCodec.decode(text, coreScheme(scheme)) as? DecodeResult.Success ?: return null
        val signals = mutableListOf(MagicDecoderSignal.SHAPE)
        if (structured(scheme, data, compact.length)) signals += MagicDecoderSignal.STRUCTURE
        if (compact.length < SHORT_LENGTH) signals += MagicDecoderSignal.SHORT
        if (compact.length >= LONG_LENGTH) signals += MagicDecoderSignal.LENGTH
        if (plainWord(scheme, data)) signals += MagicDecoderSignal.PLAIN_WORD
        if (scheme != MagicDecoderScheme.HEX && text.trim().any { it == ' ' || it == '\t' }) {
            signals += MagicDecoderSignal.SPACES
        }
        return Shape(decoded.bytes, signals)
    }

    private fun conforms(scheme: MagicDecoderScheme, data: String, padding: Int, length: Int): Boolean =
        when (scheme) {
            MagicDecoderScheme.BASE64 -> base64Conforms(data, padding, length, BASE64_ALPHABET)
            MagicDecoderScheme.BASE64URL ->
                base64Conforms(data, padding, length, BASE64URL_ALPHABET) && data.any { it == '-' || it == '_' }
            MagicDecoderScheme.BASE32 -> base32Conforms(data, padding, length)
            else -> padding == 0 && data.length % 2 == 0 && data.all { it in HEX_DIGITS }
        }

    private fun base64Conforms(data: String, padding: Int, length: Int, alphabet: String): Boolean =
        padding <= MAX_BASE64_PADDING &&
            data.length % BASE64_QUARTET != 1 &&
            (padding == 0 || length % BASE64_QUARTET == 0) &&
            data.all { it in alphabet }

    private fun base32Conforms(data: String, padding: Int, length: Int): Boolean {
        val letters = data.filter { it.isLetter() }
        val uniformCase = letters.all { it.isUpperCase() } || letters.all { it.isLowerCase() }
        return padding <= MAX_BASE32_PADDING &&
            uniformCase &&
            data.length % BASE32_OCTET !in BASE32_INVALID_REMAINDERS &&
            (padding == 0 || length % BASE32_OCTET == 0) &&
            data.all { it.uppercaseChar() in BASE32_ALPHABET }
    }

    private fun structured(scheme: MagicDecoderScheme, data: String, length: Int): Boolean =
        when (scheme) {
            MagicDecoderScheme.BASE64 ->
                length % BASE64_QUARTET == 0 && canonicalTail(data, BASE64_ALPHABET, BASE64_QUARTET, BASE64_SPARE_BITS)
            MagicDecoderScheme.BASE64URL ->
                canonicalTail(data, BASE64URL_ALPHABET, BASE64_QUARTET, BASE64_SPARE_BITS)
            MagicDecoderScheme.BASE32 ->
                length % BASE32_OCTET == 0 &&
                    canonicalTail(data.uppercase(), BASE32_ALPHABET, BASE32_OCTET, BASE32_SPARE_BITS)
            else -> data.none { it in 'a'..'f' } || data.none { it in 'A'..'F' }
        }

    private fun canonicalTail(data: String, alphabet: String, group: Int, spareBits: Map<Int, Int>): Boolean {
        val mask = spareBits[data.length % group] ?: return true
        return (alphabet.indexOf(data.last()) and mask) == 0
    }

    private fun plainWord(scheme: MagicDecoderScheme, data: String): Boolean =
        if (scheme == MagicDecoderScheme.HEX) {
            data.all { it in '0'..'9' } || data.none { it in '0'..'9' }
        } else {
            data.all { it in 'a'..'z' || it in 'A'..'Z' }
        }

    private fun coreScheme(scheme: MagicDecoderScheme): EncodingScheme =
        when (scheme) {
            MagicDecoderScheme.BASE64 -> EncodingScheme.BASE64
            MagicDecoderScheme.BASE64URL -> EncodingScheme.BASE64URL
            MagicDecoderScheme.BASE32 -> EncodingScheme.BASE32
            else -> EncodingScheme.HEX
        }

    private fun percentShape(text: String, cancellation: CancellationToken): Shape? {
        val escapes = PERCENT_ESCAPE.findAll(text).count()
        if (escapes == 0) return null
        val bytes = percentBytes(text, cancellation) ?: return null
        val signals = mutableListOf(MagicDecoderSignal.SHAPE)
        if (text.none { it == ' ' }) signals += MagicDecoderSignal.STRUCTURE
        if (escapes >= 2) signals += MagicDecoderSignal.MARKERS
        return Shape(bytes, signals)
    }

    private fun percentBytes(text: String, cancellation: CancellationToken): ByteArray? {
        if (text.all { it.code < ASCII_LIMIT }) {
            return (EncodingCodec.decode(text, EncodingScheme.URL_PERCENT) as? DecodeResult.Success)?.bytes
        }
        return try {
            val decoding = UrlPercentCodec.decode(text, Charsets.UTF_8, false, cancellation)
            (decoding as? UrlDecoding.Decoded)?.text?.toByteArray(Charsets.UTF_8)
        } catch (undecodable: CharacterCodingException) {
            null
        }
    }

    private fun htmlShape(text: String, cancellation: CancellationToken): Shape? {
        val decoded = HtmlEntityCodec.decode(text, cancellation)
        if (decoded.resolved == 0) return null
        val signals = mutableListOf(MagicDecoderSignal.SHAPE)
        if (decoded.unresolved == 0) signals += MagicDecoderSignal.STRUCTURE
        if (decoded.resolved >= 2) signals += MagicDecoderSignal.MARKERS
        return Shape(decoded.text.toByteArray(Charsets.UTF_8), signals)
    }

    private fun unicodeShape(text: String, cancellation: CancellationToken): Shape? {
        val escapes = UNICODE_ESCAPE.findAll(text).count()
        if (escapes == 0) return null
        val decoded = try {
            EscapeContext.UNICODE.unescape(text, EscapeSettings(), cancellation)
        } catch (invalid: EscapeSyntaxException) {
            return null
        }
        val signals = mutableListOf(MagicDecoderSignal.SHAPE)
        if (text.count { it == '\\' } == escapes) signals += MagicDecoderSignal.STRUCTURE
        if (escapes >= 2) signals += MagicDecoderSignal.MARKERS
        return Shape(decoded.toByteArray(Charsets.UTF_8), signals)
    }

    private fun textSignal(decoded: String?): MagicDecoderSignal? {
        if (decoded.isNullOrEmpty()) return null
        val printable = decoded.count { !Character.isISOControl(it) || it == '\t' || it == '\n' || it == '\r' }
        val wordy = decoded.count { it.isLetterOrDigit() || it.isWhitespace() }
        val ratio = printable.toDouble() / decoded.length
        return when {
            wordy.toDouble() / decoded.length < WORD_RATIO -> null
            ratio >= TEXT_RATIO -> MagicDecoderSignal.TEXT
            ratio >= MOSTLY_TEXT_RATIO -> MagicDecoderSignal.MOSTLY_TEXT
            else -> null
        }
    }

    private fun strictUtf8(bytes: ByteArray): String? =
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (undecodable: CharacterCodingException) {
            null
        }
}
