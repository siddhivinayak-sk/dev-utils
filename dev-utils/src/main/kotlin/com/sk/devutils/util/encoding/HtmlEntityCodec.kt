package com.sk.devutils.util.encoding
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import java.nio.charset.Charset
import java.nio.charset.CharsetEncoder
import java.util.Locale
import java.util.concurrent.CancellationException
enum class HtmlEntityMode { ENCODE, DECODE }
enum class HtmlEntitySet { NAMED, DECIMAL, HEXADECIMAL }
enum class HtmlEntityScope { RESERVED, NON_ASCII }
data class HtmlEntityEncoded(val text: String, val entities: Int, val numericFallbacks: Int)
data class HtmlEntityDecoded(val text: String, val resolved: Int, val unresolved: Int)
object HtmlEntityCodec {
    private const val CHECK_INTERVAL = 4_096
    private const val FIRST_NON_ASCII = 0x80
    private const val MAX_SIGNIFICANT_DIGITS = 8
    private const val HEX_RADIX = 16
    private const val DECIMAL_RADIX = 10
    private const val PERCENT = 100L
    private val RESERVED = setOf('&'.code, '<'.code, '>'.code, '"'.code, '\''.code)
    private sealed interface Reference {
        val end: Int
        class Resolved(val codePoints: IntArray, override val end: Int) : Reference
        class Unresolved(override val end: Int) : Reference
    }
    fun encode(
        text: String,
        entitySet: HtmlEntitySet,
        scope: HtmlEntityScope,
        target: Charset,
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ): HtmlEntityEncoded {
        val encoder = target.newEncoder()
        val out = StringBuilder(text.length + text.length / 4)
        var entities = 0
        var fallbacks = 0
        var index = 0
        var steps = 0
        while (index < text.length) {
            if (++steps % CHECK_INTERVAL == 0) checkpoint(cancellation, progress, index, text.length)
            val codePoint = text.codePointAt(index)
            val width = Character.charCount(codePoint)
            if (needsEntity(codePoint, text, index, width, scope, encoder)) {
                if (appendEntity(out, codePoint, entitySet)) fallbacks++
                entities++
            } else {
                out.append(text, index, index + width)
            }
            index += width
        }
        return HtmlEntityEncoded(out.toString(), entities, fallbacks)
    }
    fun decode(
        text: String,
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ): HtmlEntityDecoded {
        val out = StringBuilder(text.length)
        var resolved = 0
        var unresolved = 0
        var index = 0
        var steps = 0
        while (index < text.length) {
            if (++steps % CHECK_INTERVAL == 0) checkpoint(cancellation, progress, index, text.length)
            val ampersand = text.indexOf('&', index)
            if (ampersand < 0) {
                out.append(text, index, text.length)
                break
            }
            out.append(text, index, ampersand)
            when (val reference = referenceAt(text, ampersand)) {
                null -> {
                    out.append('&')
                    index = ampersand + 1
                }
                is Reference.Resolved -> {
                    reference.codePoints.forEach { out.appendCodePoint(it) }
                    resolved++
                    index = reference.end
                }
                is Reference.Unresolved -> {
                    out.append(text, ampersand, reference.end)
                    unresolved++
                    index = reference.end
                }
            }
        }
        return HtmlEntityDecoded(out.toString(), resolved, unresolved)
    }
    fun unrepresentableCount(text: String, target: Charset, cancellation: CancellationToken = CancellationToken.NEVER): Int {
        val encoder = target.newEncoder()
        var count = 0
        var index = 0
        var steps = 0
        while (index < text.length) {
            if (++steps % CHECK_INTERVAL == 0) checkpoint(cancellation, ProgressSink.IGNORED, index, text.length)
            val codePoint = text.codePointAt(index)
            val width = Character.charCount(codePoint)
            if (codePoint >= FIRST_NON_ASCII && !encoder.canEncode(text.subSequence(index, index + width))) count++
            index += width
        }
        return count
    }
    private fun needsEntity(
        codePoint: Int,
        text: String,
        index: Int,
        width: Int,
        scope: HtmlEntityScope,
        encoder: CharsetEncoder
    ): Boolean = when {
        codePoint in RESERVED -> true
        codePoint < FIRST_NON_ASCII -> false
        scope == HtmlEntityScope.NON_ASCII -> true
        else -> !encoder.canEncode(text.subSequence(index, index + width))
    }
    private fun appendEntity(out: StringBuilder, codePoint: Int, entitySet: HtmlEntitySet): Boolean {
        val name = if (entitySet == HtmlEntitySet.NAMED) HtmlEntityTable.nameFor(codePoint) else null
        when {
            name != null -> out.append('&').append(name).append(';')
            entitySet == HtmlEntitySet.HEXADECIMAL ->
                out.append("&#x").append(Integer.toHexString(codePoint).uppercase(Locale.ROOT)).append(';')
            else -> out.append("&#").append(codePoint).append(';')
        }
        return entitySet == HtmlEntitySet.NAMED && name == null
    }
    private fun referenceAt(text: String, ampersand: Int): Reference? {
        val bodyStart = ampersand + 1
        if (bodyStart >= text.length) return null
        return if (text[bodyStart] == '#') numericAt(text, bodyStart + 1) else namedAt(text, bodyStart)
    }
    private fun numericAt(text: String, start: Int): Reference? {
        val hex = start < text.length && (text[start] == 'x' || text[start] == 'X')
        val digitsStart = if (hex) start + 1 else start
        var end = digitsStart
        while (end < text.length && isAsciiDigit(text[end], hex)) end++
        if (end == digitsStart || end >= text.length || text[end] != ';') return null
        val significant = text.substring(digitsStart, end).trimStart('0')
        val value = when {
            significant.length > MAX_SIGNIFICANT_DIGITS -> null
            significant.isEmpty() -> 0L
            else -> significant.toLong(if (hex) HEX_RADIX else DECIMAL_RADIX)
        }
        return if (value == null || value < 1 || value > Character.MAX_CODE_POINT) {
            Reference.Unresolved(end + 1)
        } else {
            Reference.Resolved(intArrayOf(value.toInt()), end + 1)
        }
    }
    private fun namedAt(text: String, start: Int): Reference? {
        if (!isAsciiLetter(text[start])) return null
        val limit = minOf(text.length, start + HtmlEntityTable.longestName + 1)
        var end = start
        while (end < limit && (isAsciiLetter(text[end]) || text[end] in '0'..'9')) end++
        if (end >= text.length || text[end] != ';') return null
        val codePoints = HtmlEntityTable.codePointsFor(text.substring(start, end))
            ?: return Reference.Unresolved(end + 1)
        return Reference.Resolved(codePoints, end + 1)
    }
    private fun isAsciiLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'
    private fun isAsciiDigit(c: Char, hex: Boolean): Boolean =
        c in '0'..'9' || (hex && (c in 'a'..'f' || c in 'A'..'F'))
    private fun checkpoint(cancellation: CancellationToken, progress: ProgressSink, index: Int, length: Int) {
        if (cancellation.cancelled) throw CancellationException("The HTML entity operation was cancelled")
        progress.report((index * PERCENT / length).toInt())
    }
}
