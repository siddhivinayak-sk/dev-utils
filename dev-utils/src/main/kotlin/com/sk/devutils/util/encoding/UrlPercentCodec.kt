package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.ParseException
import java.util.concurrent.CancellationException

internal class UrlPercentEscapeException(
    val position: TextPosition,
    val index: Int,
    val reason: String
) : ParseException(Messages.text("utility.url.escape.failure", position.line.toString(), position.column.toString(), reason), index)

internal sealed interface UrlDecoding {
    class Decoded(val text: String) : UrlDecoding
    data class Invalid(val index: Int, val reason: String) : UrlDecoding
}

internal object UrlPercentCodec {
    private const val FULL_URL_PRESERVED = ":/?#[]@!$&'()*+,;="
    private const val ASCII_LIMIT = 0x80
    private const val CORE_INCOMPLETE_PREFIX = "incomplete"

    fun encodeComponent(text: String, charset: Charset, cancellation: CancellationToken): String {
        checkCancelled(cancellation)
        return EncodingCodec.encode(encodeStrict(text, charset), EncodingScheme.URL_PERCENT)
    }

    fun encodeFullUrl(text: String, charset: Charset, cancellation: CancellationToken): String {
        val builder = StringBuilder(text.length)
        var start = 0
        for (index in text.indices) {
            val character = text[index]
            if (character in FULL_URL_PRESERVED) {
                if (start < index) builder.append(encodeComponent(text.substring(start, index), charset, cancellation))
                builder.append(character)
                start = index + 1
            }
        }
        if (start < text.length) builder.append(encodeComponent(text.substring(start), charset, cancellation))
        return builder.toString()
    }

    fun decode(text: String, charset: Charset, plusAsSpace: Boolean, cancellation: CancellationToken): UrlDecoding {
        val output = ByteArrayOutputStream(text.length)
        var start = 0
        var index = 0
        while (index < text.length) {
            if (text[index].code < ASCII_LIMIT) {
                index++
                continue
            }
            decodeAscii(text, start, index, plusAsSpace, output)?.let { return it }
            var end = index
            while (end < text.length && text[end].code >= ASCII_LIMIT) end++
            output.write(encodeStrict(text.substring(index, end), charset))
            checkCancelled(cancellation)
            start = end
            index = end
        }
        decodeAscii(text, start, text.length, plusAsSpace, output)?.let { return it }
        return UrlDecoding.Decoded(decodeStrict(output.toByteArray(), charset))
    }

    fun decodeOrThrow(
        text: String,
        charset: Charset,
        plusAsSpace: Boolean,
        cancellation: CancellationToken,
        source: String,
        offset: Int
    ): String = when (val decoding = decode(text, charset, plusAsSpace, cancellation)) {
        is UrlDecoding.Decoded -> decoding.text
        is UrlDecoding.Invalid -> {
            val index = offset + decoding.index
            throw UrlPercentEscapeException(positionAt(source, index), index, decoding.reason)
        }
    }

    fun positionAt(text: CharSequence, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        var line = 1
        var lineStart = 0
        for (offset in 0 until end) {
            if (text[offset] == '\n') {
                line++
                lineStart = offset + 1
            }
        }
        return TextPosition(line, end - lineStart + 1)
    }

    fun encodeStrict(text: String, charset: Charset): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    fun decodeStrict(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(Messages.text("utility.url.cancelled"))
    }

    private fun decodeAscii(
        text: String,
        start: Int,
        end: Int,
        plusAsSpace: Boolean,
        output: ByteArrayOutputStream
    ): UrlDecoding.Invalid? {
        if (start >= end) return null
        val raw = text.substring(start, end)
        val segment = if (plusAsSpace) raw.replace('+', ' ') else raw
        return when (val result = EncodingCodec.decode(segment, EncodingScheme.URL_PERCENT)) {
            is DecodeResult.Success -> {
                output.write(result.bytes)
                null
            }
            is DecodeResult.Failure -> invalidAt(text, start + result.error.position, result.error.reason)
        }
    }

    private fun invalidAt(text: String, index: Int, coreReason: String): UrlDecoding.Invalid {
        val reason = if (coreReason.startsWith(CORE_INCOMPLETE_PREFIX)) {
            Messages.text("utility.url.escape.incomplete")
        } else {
            Messages.text("utility.url.escape.digit", text[index].toString())
        }
        return UrlDecoding.Invalid(index, reason)
    }
}
