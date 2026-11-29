package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.TextPosition
import java.text.ParseException
import java.util.concurrent.CancellationException

enum class EscapeDirection { ESCAPE, UNESCAPE }

data class EscapeSettings(
    val csvDelimiter: Char = ',',
    val csvQuote: Char = '"',
    val unicodeNonAsciiOnly: Boolean = true
)

class EscapeSyntaxException(
    val reason: String,
    val index: Int,
    val position: TextPosition
) : ParseException(reason, index)

enum class EscapeContext {
    JAVA,
    KOTLIN,
    JSON,
    CSV,
    XML,
    HTML,
    SQL,
    SHELL,
    REGEX,
    UNICODE;

    fun escape(
        text: String,
        settings: EscapeSettings = EscapeSettings(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): String = strategy().escape(EscapeScan(text, this, settings, cancellation))

    fun unescape(
        text: String,
        settings: EscapeSettings = EscapeSettings(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): String = strategy().unescape(EscapeScan(text, this, settings, cancellation))
}

private fun EscapeContext.strategy(): EscapeStrategy = when (this) {
    EscapeContext.JAVA -> BackslashEscapes.JAVA
    EscapeContext.KOTLIN -> BackslashEscapes.KOTLIN
    EscapeContext.JSON -> BackslashEscapes.JSON
    EscapeContext.CSV -> CsvEscapes
    EscapeContext.XML -> MarkupEscapes.XML
    EscapeContext.HTML -> MarkupEscapes.HTML
    EscapeContext.SQL -> SqlEscapes
    EscapeContext.SHELL -> ShellEscapes
    EscapeContext.REGEX -> RegexEscapes
    EscapeContext.UNICODE -> UnicodeEscapes
}

private interface EscapeStrategy {
    fun escape(scan: EscapeScan): String
    fun unescape(scan: EscapeScan): String
}

private class EscapeScan(
    val text: String,
    val context: EscapeContext,
    val settings: EscapeSettings,
    private val cancellation: CancellationToken
) {
    val out: StringBuilder = StringBuilder(text.length + text.length / 8 + 2)
    private var steps = 0

    fun poll() {
        steps++
        if (steps and POLL_MASK == 0 && cancellation.cancelled) throw CancellationException()
    }

    fun result(): String = out.toString()

    fun fail(index: Int, reasonKey: String, vararg args: String): Nothing =
        throw EscapeSyntaxException(Messages.text(reasonKey, *args), index, escapePositionOf(text, index))

    fun excerpt(start: Int, length: Int): String = text.substring(start, minOf(text.length, start + length))

    fun sequenceAt(start: Int): String {
        if (start + 1 >= text.length) return text.substring(start)
        return text.substring(start, start + 1 + Character.charCount(text.codePointAt(start + 1)))
    }

    fun decodeUnicode(start: Int, digitsAt: Int): Int {
        val value = hexValue(text, digitsAt, UNICODE_DIGITS)
        if (value < 0) fail(start, REASON_HEX, excerpt(start, digitsAt - start + UNICODE_DIGITS))
        out.append(value.toChar())
        return digitsAt + UNICODE_DIGITS
    }

    private companion object {
        const val POLL_MASK = 0xFFF
    }
}

private const val REASON_TRUNCATED = "utility.escape.reason.truncated"
private const val REASON_UNKNOWN = "utility.escape.reason.unknown"
private const val REASON_HEX = "utility.escape.reason.hex"
private const val REASON_REFERENCE = "utility.escape.reason.reference"
private const val REASON_ENTITY = "utility.escape.reason.entity"
private const val REASON_AMPERSAND = "utility.escape.reason.ampersand"
private const val REASON_SQL_QUOTE = "utility.escape.reason.sqlQuote"
private const val REASON_CSV_UNQUOTED = "utility.escape.reason.csvUnquoted"
private const val REASON_CSV_STRAY = "utility.escape.reason.csvStray"
private const val REASON_UNTERMINATED = "utility.escape.reason.unterminated"
private const val UNICODE_DIGITS = 4
private const val HEX_DIGITS = "0123456789ABCDEF"
private const val BACKSLASH = "\\"

private fun escapePositionOf(text: CharSequence, index: Int): TextPosition {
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

private fun StringBuilder.appendUnicodeEscape(c: Char): StringBuilder {
    append(BACKSLASH).append('u')
    val code = c.code
    for (shift in intArrayOf(12, 8, 4, 0)) append(HEX_DIGITS[(code shr shift) and 0xF])
    return this
}

private fun isLoneSurrogate(text: String, index: Int): Boolean {
    val c = text[index]
    return when {
        c.isHighSurrogate() -> index + 1 >= text.length || !text[index + 1].isLowSurrogate()
        c.isLowSurrogate() -> index == 0 || !text[index - 1].isHighSurrogate()
        else -> false
    }
}

private fun asciiDigit(c: Char, radix: Int): Int {
    val digit = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'z' -> c - 'a' + 10
        in 'A'..'Z' -> c - 'A' + 10
        else -> return -1
    }
    return if (digit < radix) digit else -1
}

private fun hexValue(text: String, start: Int, count: Int): Int {
    if (start + count > text.length) return -1
    var value = 0
    for (index in start until start + count) {
        val digit = asciiDigit(text[index], 16)
        if (digit < 0) return -1
        value = value * 16 + digit
    }
    return value
}

private fun isAsciiLetterOrDigit(c: Char): Boolean = asciiDigit(c, 36) >= 0

private class BackslashEscapes private constructor(
    private val escapes: Map<Char, String>,
    private val decodes: Map<Char, Char>,
    private val repeatedU: Boolean,
    private val octal: Boolean
) : EscapeStrategy {
    override fun escape(scan: EscapeScan): String {
        val text = scan.text
        for (index in text.indices) {
            scan.poll()
            val c = text[index]
            val mapped = escapes[c]
            when {
                mapped != null -> scan.out.append(mapped)
                Character.isISOControl(c) || isLoneSurrogate(text, index) -> scan.out.appendUnicodeEscape(c)
                else -> scan.out.append(c)
            }
        }
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            if (c == '\\') {
                index = decodeAt(scan, index)
            } else {
                scan.out.append(c)
                index++
            }
        }
        return scan.result()
    }

    private fun decodeAt(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        if (start + 1 >= text.length) scan.fail(start, REASON_TRUNCATED, BACKSLASH)
        val marker = text[start + 1]
        val simple = decodes[marker]
        return when {
            simple != null -> {
                scan.out.append(simple)
                start + 2
            }
            marker == 'u' -> scan.decodeUnicode(start, unicodeDigitsAt(text, start))
            octal && marker in '0'..'7' -> octalAt(scan, start)
            else -> scan.fail(start, REASON_UNKNOWN, scan.sequenceAt(start), scan.context.name)
        }
    }

    private fun unicodeDigitsAt(text: String, start: Int): Int {
        var digits = start + 2
        if (repeatedU) {
            while (digits < text.length && text[digits] == 'u') digits++
        }
        return digits
    }

    private fun octalAt(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        val maxDigits = if (text[start + 1] <= '3') 3 else 2
        var end = start + 1
        var value = 0
        while (end < text.length && end - start - 1 < maxDigits && text[end] in '0'..'7') {
            value = value * 8 + (text[end] - '0')
            end++
        }
        scan.out.append(value.toChar())
        return end
    }

    companion object {
        val JAVA = BackslashEscapes(
            escapes = mapOf(
                '\b' to "\\b", '\t' to "\\t", '\n' to "\\n", '\u000C' to "\\f",
                '\r' to "\\r", '"' to "\\\"", '\\' to "\\\\"
            ),
            decodes = mapOf(
                'b' to '\b', 't' to '\t', 'n' to '\n', 'f' to '\u000C', 'r' to '\r',
                's' to ' ', '"' to '"', '\'' to '\'', '\\' to '\\'
            ),
            repeatedU = true,
            octal = true
        )
        val KOTLIN = BackslashEscapes(
            escapes = mapOf(
                '\b' to "\\b", '\t' to "\\t", '\n' to "\\n", '\r' to "\\r",
                '"' to "\\\"", '\\' to "\\\\", '$' to "\\$"
            ),
            decodes = mapOf(
                'b' to '\b', 't' to '\t', 'n' to '\n', 'r' to '\r',
                '\'' to '\'', '"' to '"', '\\' to '\\', '$' to '$'
            ),
            repeatedU = false,
            octal = false
        )
        val JSON = BackslashEscapes(
            escapes = mapOf(
                '"' to "\\\"", '\\' to "\\\\", '\b' to "\\b", '\u000C' to "\\f",
                '\n' to "\\n", '\r' to "\\r", '\t' to "\\t"
            ),
            decodes = mapOf(
                '"' to '"', '\\' to '\\', '/' to '/', 'b' to '\b',
                'f' to '\u000C', 'n' to '\n', 'r' to '\r', 't' to '\t'
            ),
            repeatedU = false,
            octal = false
        )
    }
}

private object UnicodeEscapes : EscapeStrategy {
    private const val ASCII_LIMIT = 0x80

    override fun escape(scan: EscapeScan): String {
        val nonAsciiOnly = scan.settings.unicodeNonAsciiOnly
        for (c in scan.text) {
            scan.poll()
            if (!nonAsciiOnly || c.code >= ASCII_LIMIT || c == '\\') {
                scan.out.appendUnicodeEscape(c)
            } else {
                scan.out.append(c)
            }
        }
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            if (c == '\\' && index + 1 < text.length && text[index + 1] == 'u') {
                index = scan.decodeUnicode(index, index + 2)
            } else {
                scan.out.append(c)
                index++
            }
        }
        return scan.result()
    }
}

private object CsvEscapes : EscapeStrategy {
    override fun escape(scan: EscapeScan): String {
        val quote = scan.settings.csvQuote
        val delimiter = scan.settings.csvDelimiter
        val text = scan.text
        val needsQuotes = text.any { it == quote || it == delimiter || it == '\r' || it == '\n' }
        if (!needsQuotes) return text
        scan.out.append(quote)
        for (c in text) {
            scan.poll()
            if (c == quote) scan.out.append(quote)
            scan.out.append(c)
        }
        scan.out.append(quote)
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val quote = scan.settings.csvQuote
        val text = scan.text
        if (text.isEmpty() || text[0] != quote) {
            val stray = text.indexOf(quote)
            if (stray >= 0) scan.fail(stray, REASON_CSV_UNQUOTED, quote.toString())
            return text
        }
        var index = 1
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            when {
                c != quote -> {
                    scan.out.append(c)
                    index++
                }
                index == text.length - 1 -> return scan.result()
                text[index + 1] != quote -> scan.fail(index, REASON_CSV_STRAY)
                else -> {
                    scan.out.append(quote)
                    index += 2
                }
            }
        }
        scan.fail(0, REASON_UNTERMINATED)
    }
}

private class MarkupEscapes private constructor(
    private val escapes: Map<Char, String>,
    private val entities: Map<String, Int>,
    private val strict: Boolean
) : EscapeStrategy {
    override fun escape(scan: EscapeScan): String {
        val text = scan.text
        for (index in text.indices) {
            scan.poll()
            val c = text[index]
            val mapped = escapes[c]
            when {
                mapped != null -> scan.out.append(mapped)
                needsReference(text, index) ->
                    scan.out.append("&#x").append(Integer.toHexString(c.code).uppercase()).append(';')
                else -> scan.out.append(c)
            }
        }
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            if (c == '&') {
                index = referenceAt(scan, index)
            } else {
                scan.out.append(c)
                index++
            }
        }
        return scan.result()
    }

    private fun needsReference(text: String, index: Int): Boolean {
        val c = text[index]
        val control = Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r'
        return control || isLoneSurrogate(text, index)
    }

    private fun referenceAt(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        var end = start + 1
        while (end < text.length && end - start <= MAX_REFERENCE_LENGTH && isReferenceChar(text[end])) end++
        if (end >= text.length || text[end] != ';' || end == start + 1) {
            if (strict) scan.fail(start, REASON_AMPERSAND)
            scan.out.append('&')
            return start + 1
        }
        val name = text.substring(start + 1, end)
        val reference = "&$name;"
        val codePoint = if (name[0] == '#') {
            numericValue(name)
        } else {
            entities[name] ?: scan.fail(start, REASON_ENTITY, reference, scan.context.name)
        }
        if (!Character.isValidCodePoint(codePoint)) scan.fail(start, REASON_REFERENCE, reference)
        scan.out.appendCodePoint(codePoint)
        return end + 1
    }

    private fun isReferenceChar(c: Char): Boolean = c == '#' || isAsciiLetterOrDigit(c)

    private fun numericValue(name: String): Int {
        val hex = name.length > 1 && (name[1] == 'x' || name[1] == 'X')
        val digits = name.substring(if (hex) 2 else 1)
        val radix = if (hex) 16 else 10
        if (digits.isEmpty() || digits.length > MAX_REFERENCE_DIGITS) return -1
        var value = 0L
        for (c in digits) {
            val digit = asciiDigit(c, radix)
            if (digit < 0) return -1
            value = value * radix + digit
        }
        return if (value > Character.MAX_CODE_POINT) -1 else value.toInt()
    }

    companion object {
        private const val MAX_REFERENCE_LENGTH = 32
        private const val MAX_REFERENCE_DIGITS = 8
        private val XML_ENTITIES = mapOf("amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39)
        private val HTML_ENTITIES = XML_ENTITIES + mapOf(
            "nbsp" to 160, "copy" to 169, "reg" to 174, "trade" to 8482, "hellip" to 8230,
            "mdash" to 8212, "ndash" to 8211, "lsquo" to 8216, "rsquo" to 8217, "ldquo" to 8220,
            "rdquo" to 8221, "laquo" to 171, "raquo" to 187, "euro" to 8364, "pound" to 163,
            "yen" to 165, "cent" to 162, "sect" to 167, "deg" to 176, "plusmn" to 177,
            "times" to 215, "divide" to 247, "middot" to 183, "bull" to 8226
        )
        private val XML_ESCAPES = mapOf(
            '&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "&quot;", '\'' to "&apos;"
        )
        val XML = MarkupEscapes(XML_ESCAPES, XML_ENTITIES, strict = true)
        val HTML = MarkupEscapes(XML_ESCAPES + ('\'' to "&#39;"), HTML_ENTITIES, strict = false)
    }
}

private object SqlEscapes : EscapeStrategy {
    override fun escape(scan: EscapeScan): String {
        for (c in scan.text) {
            scan.poll()
            if (c == '\'') scan.out.append('\'')
            scan.out.append(c)
        }
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            if (c == '\'') {
                if (index + 1 >= text.length || text[index + 1] != '\'') scan.fail(index, REASON_SQL_QUOTE)
                index++
            }
            scan.out.append(c)
            index++
        }
        return scan.result()
    }
}

private object ShellEscapes : EscapeStrategy {
    private const val DOUBLE_QUOTE_ESCAPABLE = "$`\"\\\n"

    override fun escape(scan: EscapeScan): String {
        scan.out.append('\'')
        for (c in scan.text) {
            scan.poll()
            if (c == '\'') scan.out.append("'\\''") else scan.out.append(c)
        }
        scan.out.append('\'')
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            index = when (text[index]) {
                '\'' -> singleQuoted(scan, index)
                '"' -> doubleQuoted(scan, index)
                '\\' -> backslashed(scan, index)
                else -> {
                    scan.out.append(text[index])
                    index + 1
                }
            }
        }
        return scan.result()
    }

    private fun singleQuoted(scan: EscapeScan, start: Int): Int {
        val close = scan.text.indexOf('\'', start + 1)
        if (close < 0) scan.fail(start, REASON_UNTERMINATED)
        scan.out.append(scan.text, start + 1, close)
        return close + 1
    }

    private fun doubleQuoted(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        var index = start + 1
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            when {
                c == '"' -> return index + 1
                c == '\\' && index + 1 < text.length && text[index + 1] in DOUBLE_QUOTE_ESCAPABLE -> {
                    if (text[index + 1] != '\n') scan.out.append(text[index + 1])
                    index += 2
                }
                else -> {
                    scan.out.append(c)
                    index++
                }
            }
        }
        scan.fail(start, REASON_UNTERMINATED)
    }

    private fun backslashed(scan: EscapeScan, start: Int): Int {
        if (start + 1 >= scan.text.length) scan.fail(start, REASON_TRUNCATED, BACKSLASH)
        val next = scan.text[start + 1]
        if (next != '\n') scan.out.append(next)
        return start + 2
    }
}

private object RegexEscapes : EscapeStrategy {
    private const val METACHARACTERS = "\\^$.|?*+()[]{}"
    private const val HEX_ESCAPE_DIGITS = 2
    private val CONTROL_ESCAPES = mapOf(
        't' to '\t', 'n' to '\n', 'r' to '\r', 'f' to '\u000C', 'a' to '\u0007', 'e' to '\u001B'
    )

    override fun escape(scan: EscapeScan): String {
        for (c in scan.text) {
            scan.poll()
            if (c in METACHARACTERS) scan.out.append('\\')
            scan.out.append(c)
        }
        return scan.result()
    }

    override fun unescape(scan: EscapeScan): String {
        val text = scan.text
        var index = 0
        while (index < text.length) {
            scan.poll()
            val c = text[index]
            if (c == '\\') {
                index = escapeAt(scan, index)
            } else {
                scan.out.append(c)
                index++
            }
        }
        return scan.result()
    }

    private fun escapeAt(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        if (start + 1 >= text.length) scan.fail(start, REASON_TRUNCATED, BACKSLASH)
        val marker = text[start + 1]
        val control = CONTROL_ESCAPES[marker]
        return when {
            control != null -> {
                scan.out.append(control)
                start + 2
            }
            marker == 'Q' -> quotedAt(scan, start)
            marker == 'u' -> scan.decodeUnicode(start, start + 2)
            marker == 'x' -> hexAt(scan, start)
            isAsciiLetterOrDigit(marker) -> scan.fail(start, REASON_UNKNOWN, scan.sequenceAt(start), scan.context.name)
            else -> {
                scan.out.append(marker)
                start + 2
            }
        }
    }

    private fun quotedAt(scan: EscapeScan, start: Int): Int {
        val text = scan.text
        val close = text.indexOf("\\E", start + 2)
        val end = if (close < 0) text.length else close
        scan.out.append(text, start + 2, end)
        return if (close < 0) text.length else close + 2
    }

    private fun hexAt(scan: EscapeScan, start: Int): Int {
        val value = hexValue(scan.text, start + 2, HEX_ESCAPE_DIGITS)
        if (value < 0) scan.fail(start, REASON_HEX, scan.excerpt(start, 2 + HEX_ESCAPE_DIGITS))
        scan.out.append(value.toChar())
        return start + 2 + HEX_ESCAPE_DIGITS
    }
}
