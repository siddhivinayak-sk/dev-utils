package com.sk.devutils.util.text

import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Base64

object EncodeActions {

    private val group = TextActionGroup.ENCODE_AND_CONVERT

    private val separatorParameter = TextActionParameter("separator", "Separator", " ")

    private val MORSE = linkedMapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.",
        'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.",
        'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-",
        'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-", '5' to ".....",
        '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '\'' to ".----.", '!' to "-.-.--", '/' to "-..-.",
        '(' to "-.--.", ')' to "-.--.-", '&' to ".-...", ':' to "---...", ';' to "-.-.-.", '=' to "-...-",
        '+' to ".-.-.", '-' to "-....-", '_' to "..--.-", '"' to ".-..-.", '$' to "...-..-", '@' to ".--.-."
    )
    private val MORSE_REVERSE = MORSE.entries.associate { it.value to it.key }

    private fun hexValue(c: Char): Int = Character.digit(c, 16)

    private fun hexToText(text: String, charset: Charset): String {
        val sink = SourceBytes()
        var high = -1
        var highPosition = -1
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                c.isWhitespace() || c == ',' || c == ':' -> Unit
                c == '0' && high == -1 && index + 1 < text.length && (text[index + 1] == 'x' || text[index + 1] == 'X') -> index++
                !TextCodecs.isHexDigit(c) ->
                    throw TextActionInputException("Invalid hexadecimal character '$c' at position $index", index)
                high < 0 -> {
                    high = hexValue(c)
                    highPosition = index
                }
                else -> {
                    sink.add(high * 16 + hexValue(c), highPosition)
                    high = -1
                }
            }
            index++
        }
        if (high >= 0) {
            throw TextActionInputException("Odd number of hexadecimal digits, the last digit is at position $highPosition", highPosition)
        }
        return TextCodecs.decodeStrict(sink, charset)
    }

    private fun binaryToText(text: String, charset: Charset): String {
        val sink = SourceBytes()
        var value = 0
        var count = 0
        var groupStart = -1
        for (index in text.indices) {
            val c = text[index]
            when {
                c.isWhitespace() -> Unit
                c != '0' && c != '1' ->
                    throw TextActionInputException("Invalid binary character '$c' at position $index", index)
                else -> {
                    if (count == 0) groupStart = index
                    value = value * 2 + (c - '0')
                    count++
                    if (count == 8) {
                        sink.add(value, groupStart)
                        value = 0
                        count = 0
                    }
                }
            }
        }
        if (count != 0) {
            throw TextActionInputException("Incomplete group of binary digits starting at position $groupStart", groupStart)
        }
        return TextCodecs.decodeStrict(sink, charset)
    }

    private fun codePoints(text: String, charset: Charset): List<Long> {
        val unicode = charset.name().startsWith("UTF")
        val out = ArrayList<Long>()
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val length = Character.charCount(cp)
            if (unicode) {
                out.add(cp.toLong())
            } else {
                val bytes = try {
                    TextCodecs.encodeStrict(text.substring(index, index + length), charset)
                } catch (failure: TextActionInputException) {
                    throw TextActionInputException(
                        "The character at position $index cannot be encoded as ${charset.name()}", index
                    )
                }
                out.add(bytes.fold(0L) { acc, b -> acc * 256 + (b.toInt() and 0xFF) })
            }
            index += length
        }
        return out
    }

    private fun toUnicodeEscapes(text: String, all: Boolean): String {
        val out = StringBuilder()
        for (c in text) {
            if (all || c == '\\' || c.code >= 0x80) out.append("\\u").append(String.format("%04X", c.code)) else out.append(c)
        }
        return out.toString()
    }

    private fun fromUnicodeEscapes(text: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c == '\\' && index + 1 < text.length && text[index + 1] == 'u') {
                val digits = text.drop(index + 2).take(4)
                if (digits.length < 4 || !digits.all { TextCodecs.isHexDigit(it) }) {
                    val bad = digits.indexOfFirst { !TextCodecs.isHexDigit(it) }.let { if (it < 0) digits.length else it }
                    throw TextActionInputException("Invalid unicode escape at position $index", index + 2 + bad)
                }
                out.append(digits.toInt(16).toChar())
                index += 6
            } else {
                out.append(c)
                index++
            }
        }
        return out.toString()
    }

    private fun toAscii(text: String, replacement: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder()
        var index = 0
        while (index < decomposed.length) {
            val cp = decomposed.codePointAt(index)
            index += Character.charCount(cp)
            when {
                cp < 0x80 -> out.append(cp.toChar())
                Character.getType(cp) == Character.NON_SPACING_MARK.toInt() -> Unit
                else -> out.append(replacement)
            }
        }
        return out.toString()
    }

    private fun base64Value(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '+', '-' -> 62
        '/', '_' -> 63
        else -> -1
    }

    private fun base64ToText(text: String, charset: Charset): String {
        val values = ArrayList<Int>()
        val positions = ArrayList<Int>()
        var padding = false
        for (index in text.indices) {
            val c = text[index]
            when {
                c.isWhitespace() -> Unit
                c == '=' -> padding = true
                padding -> throw TextActionInputException("Unexpected character '$c' after padding at position $index", index)
                base64Value(c) < 0 -> throw TextActionInputException("Invalid Base64 character '$c' at position $index", index)
                else -> {
                    values.add(base64Value(c))
                    positions.add(index)
                }
            }
        }
        if (values.size % 4 == 1) {
            val last = positions.last()
            throw TextActionInputException("Incomplete Base64 group, the last character is at position $last", last)
        }
        val sink = SourceBytes()
        var offset = 0
        while (offset < values.size) {
            val remaining = minOf(4, values.size - offset)
            var bits = 0
            for (k in 0 until 4) bits = (bits shl 6) or (if (k < remaining) values[offset + k] else 0)
            for (k in 0 until remaining - 1) sink.add((bits shr (16 - 8 * k)) and 0xFF, positions[offset + k])
            offset += 4
        }
        return TextCodecs.decodeStrict(sink, charset)
    }

    private fun isUnreserved(b: Int): Boolean =
        b in 'A'.code..'Z'.code || b in 'a'.code..'z'.code || b in '0'.code..'9'.code ||
            b == '-'.code || b == '.'.code || b == '_'.code || b == '~'.code

    private fun urlEncode(text: String, charset: Charset, plus: Boolean): String {
        val out = StringBuilder()
        for (b in TextCodecs.encodeStrict(text, charset)) {
            val value = b.toInt() and 0xFF
            when {
                isUnreserved(value) -> out.append(value.toChar())
                value == ' '.code && plus -> out.append('+')
                else -> out.append('%').append(String.format("%02X", value))
            }
        }
        return out.toString()
    }

    private fun urlDecode(text: String, charset: Charset, plus: Boolean): String {
        val sink = SourceBytes()
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                c == '%' -> {
                    val first = text.getOrNull(index + 1)
                    val second = text.getOrNull(index + 2)
                    if (first == null || second == null || !TextCodecs.isHexDigit(first) || !TextCodecs.isHexDigit(second)) {
                        val bad = when {
                            first == null || !TextCodecs.isHexDigit(first) -> index + 1
                            else -> index + 2
                        }
                        throw TextActionInputException("Invalid percent escape at position $index", minOf(bad, text.length))
                    }
                    sink.add(hexValue(first) * 16 + hexValue(second), index)
                    index += 3
                }
                c == '+' && plus -> {
                    sink.add(' '.code, index)
                    index++
                }
                c.code < 0x80 -> {
                    sink.add(c.code, index)
                    index++
                }
                else -> {
                    val cp = text.codePointAt(index)
                    val length = Character.charCount(cp)
                    val bytes = try {
                        TextCodecs.encodeStrict(text.substring(index, index + length), charset)
                    } catch (failure: TextActionInputException) {
                        throw TextActionInputException("The character at position $index cannot be encoded as ${charset.name()}", index)
                    }
                    sink.addAll(bytes, index)
                    index += length
                }
            }
        }
        return TextCodecs.decodeStrict(sink, charset)
    }

    private fun textToMorse(text: String): String {
        var position = 0
        return text.split('\n').joinToString("\n") { line ->
            line.split(' ').joinToString(" / ") { word ->
                val start = position
                position += word.length + 1
                word.mapIndexed { column, c ->
                    MORSE[c.uppercaseChar()] ?: throw TextActionInputException(
                        "No Morse code for '$c' at position ${start + column}", start + column
                    )
                }.joinToString(" ")
            }
        }
    }

    private fun morseToText(text: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                c == '\n' -> {
                    out.append('\n')
                    index++
                }
                c == ' ' || c == '\t' -> index++
                c == '/' -> {
                    out.append(' ')
                    index++
                }
                else -> {
                    var end = index
                    while (end < text.length && !text[end].isWhitespace() && text[end] != '/') end++
                    val token = text.substring(index, end)
                    out.append(MORSE_REVERSE[token] ?: throw TextActionInputException("Unknown Morse code '$token' at position $index", index))
                    index = end
                }
            }
        }
        return out.toString()
    }

    private fun yesNo(key: String, label: String): TextActionParameter =
        TextActionParameter(key, label, "no", TextParameterKind.CHOICE, listOf("no", "yes"))

    private fun obfuscate(context: ActionContext): String {
        val mask = context.params.text("mask")
        if (mask.codePointCount(0, mask.length) != 1) {
            throw TextActionInputException("Mask must be one visible Unicode character", parameter = "mask")
        }
        val maskCodePoint = mask.codePointAt(0)
        val type = Character.getType(maskCodePoint)
        if (Character.isISOControl(maskCodePoint) || Character.isWhitespace(maskCodePoint) ||
            Character.isSpaceChar(maskCodePoint) || type in setOf(
                Character.FORMAT.toInt(), Character.SURROGATE.toInt(), Character.UNASSIGNED.toInt(),
                Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt()
            )) {
            throw TextActionInputException("Mask must be one visible Unicode character", parameter = "mask")
        }
        fun splitsPair(offset: Int): Boolean = offset > 0 && offset < context.text.length &&
            Character.isHighSurrogate(context.text[offset - 1]) && Character.isLowSurrogate(context.text[offset])
        if (splitsPair(context.start) || splitsPair(context.end)) {
            throw TextActionInputException("Selection must not split a Unicode character")
        }
        val input = context.segment
        val total = input.codePointCount(0, input.length)
        val prefix = context.params.int("visiblePrefix")
        val suffix = context.params.int("visibleSuffix")
        if (prefix.toLong() + suffix > total) {
            throw TextActionInputException("Visible prefix and suffix exceed the selection length")
        }
        val preserveWhitespace = context.params.choice("preserveWhitespace") == "yes"
        val output = StringBuilder(input.length)
        var index = 0
        var character = 0
        while (index < input.length) {
            val cp = input.codePointAt(index)
            if (cp in 0xD800..0xDFFF) throw TextActionInputException("Input contains malformed Unicode", index)
            val visible = character < prefix || character >= total - suffix || cp == '\n'.code ||
                (preserveWhitespace && (Character.isWhitespace(cp) || Character.isSpaceChar(cp)))
            if (visible) output.appendCodePoint(cp) else output.append(mask)
            index += Character.charCount(cp)
            character++
        }
        return output.toString()
    }

    val actions: List<TextAction> = listOf(
        action(
            "convert.text.obfuscate", group, "Obfuscate Text",
            "Mask text; this is not encryption and the original input may be saved",
            listOf("mask", "obfuscation", "redact"),
            listOf(
                TextActionParameter("mask", "Mask character", "*", allowEmpty = false),
                TextActionParameter("visiblePrefix", "Visible characters at start", "0", TextParameterKind.INTEGER, min = 0),
                TextActionParameter("visibleSuffix", "Visible characters at end", "0", TextParameterKind.INTEGER, min = 0),
                TextActionParameter("preserveWhitespace", "Preserve whitespace", "yes", TextParameterKind.CHOICE, listOf("yes", "no"))
            ),
            removesContent = true
        ) { context -> obfuscate(context) },
        action(
            "convert.text.html", group, "Text to HTML", "Escape reserved characters as HTML entities",
            listOf("escape", "entities"),
            listOf(yesNo("wrapParagraphs", "Wrap paragraphs in <p>"), yesNo("lineBreaks", "Replace line breaks by <br>"))
        ) { context ->
            val escaped = EntityCodec.escape(context.segment)
            val breaks = context.params.choice("lineBreaks") == "yes"
            fun lines(value: String) = if (breaks) value.replace("\n", "<br>") else value
            if (context.params.choice("wrapParagraphs") == "yes") {
                escaped.split(Regex("\n{2,}")).joinToString("\n") { "<p>" + lines(it) + "</p>" }
            } else {
                lines(escaped)
            }
        },
        action(
            "convert.html.text", group, "HTML to Text", "Remove tags and decode HTML entities",
            listOf("unescape", "entities", "strip"),
            listOf(TextActionParameter("stripTags", "Remove tags", "yes", TextParameterKind.CHOICE, listOf("yes", "no")))
        ) { context ->
            EntityCodec.htmlToText(context.segment, context.params.choice("stripTags") == "yes")
        },
        action(
            "convert.text.hex", group, "Text to Hex", "Show the bytes of the text as hexadecimal",
            listOf("bytes", "hexadecimal"),
            listOf(
                CHARSET_PARAMETER, separatorParameter,
                TextActionParameter("case", "Letter case", "upper", TextParameterKind.CHOICE, listOf("upper", "lower"))
            )
        ) { context ->
            val format = if (context.params.choice("case") == "upper") "%02X" else "%02x"
            TextCodecs.encodeStrict(context.segment, context.params.charset())
                .joinToString(context.params.delimiter("separator")) { String.format(format, it.toInt() and 0xFF) }
        },
        action(
            "convert.hex.text", group, "Hex to Text", "Decode hexadecimal bytes to text",
            listOf("bytes", "hexadecimal"), listOf(CHARSET_PARAMETER)
        ) { hexToText(it.segment, it.params.charset()) },
        action(
            "convert.text.binary", group, "Text to Binary", "Show the bytes of the text as 8-bit binary groups",
            listOf("bits", "bytes"), listOf(CHARSET_PARAMETER, separatorParameter)
        ) { context ->
            TextCodecs.encodeStrict(context.segment, context.params.charset())
                .joinToString(context.params.delimiter("separator")) {
                    Integer.toBinaryString(it.toInt() and 0xFF).padStart(8, '0')
                }
        },
        action(
            "convert.binary.text", group, "Binary to Text", "Decode 8-bit binary groups to text",
            listOf("bits", "bytes"), listOf(CHARSET_PARAMETER)
        ) { binaryToText(it.segment, it.params.charset()) },
        action(
            "convert.text.codepoints", group, "Text to Decimal Code Points", "List the code point of each character in decimal",
            listOf("unicode", "ordinal", "decimal"), listOf(CHARSET_PARAMETER, separatorParameter)
        ) { context ->
            codePoints(context.segment, context.params.charset()).joinToString(context.params.delimiter("separator"))
        },
        action(
            "convert.text.unicode", group, "Text to Unicode Escapes", "Write characters as \\uXXXX escapes",
            listOf("escape", "utf-16"),
            listOf(TextActionParameter("scope", "Escape", "nonascii", TextParameterKind.CHOICE, listOf("nonascii", "all")))
        ) { toUnicodeEscapes(it.segment, it.params.choice("scope") == "all") },
        action(
            "convert.unicode.text", group, "Unicode Escapes to Text", "Turn \\uXXXX escapes back into characters",
            listOf("unescape", "utf-16")
        ) { fromUnicodeEscapes(it.segment) },
        action(
            "convert.text.ascii", group, "Text to ASCII", "Remove accents and replace other non-ASCII characters",
            listOf("transliterate", "diacritics", "accents"),
            listOf(TextActionParameter("replacement", "Replacement for unknown characters", "?"))
        ) { context ->
            val replacement = context.params.text("replacement")
            if (replacement.any { it.code >= 0x80 }) {
                throw TextActionInputException("The replacement must contain ASCII characters only", parameter = "replacement")
            }
            toAscii(context.segment, replacement)
        },
        action(
            "convert.text.base64", group, "Text to Base64", "Encode the bytes of the text as Base64",
            listOf("b64"),
            listOf(
                CHARSET_PARAMETER,
                TextActionParameter("variant", "Alphabet", "standard", TextParameterKind.CHOICE, listOf("standard", "url")),
                TextActionParameter("padding", "Padding", "yes", TextParameterKind.CHOICE, listOf("yes", "no"))
            )
        ) { context ->
            val bytes = TextCodecs.encodeStrict(context.segment, context.params.charset())
            var encoder = if (context.params.choice("variant") == "url") Base64.getUrlEncoder() else Base64.getEncoder()
            if (context.params.choice("padding") == "no") encoder = encoder.withoutPadding()
            encoder.encodeToString(bytes)
        },
        action(
            "convert.base64.text", group, "Base64 to Text", "Decode Base64, standard or URL-safe alphabet, to text",
            listOf("b64"), listOf(CHARSET_PARAMETER)
        ) { base64ToText(it.segment, it.params.charset()) },
        action(
            "convert.url.encode", group, "URL Encode", "Percent-encode all characters except letters, digits and - . _ ~",
            listOf("percent", "uri", "escape"),
            listOf(CHARSET_PARAMETER, TextActionParameter("space", "Space as", "percent", TextParameterKind.CHOICE, listOf("percent", "plus")))
        ) { urlEncode(it.segment, it.params.charset(), it.params.choice("space") == "plus") },
        action(
            "convert.url.decode", group, "URL Decode", "Decode percent-encoded text",
            listOf("percent", "uri", "unescape"),
            listOf(CHARSET_PARAMETER, TextActionParameter("space", "Plus sign as", "percent", TextParameterKind.CHOICE, listOf("percent", "plus")))
        ) { urlDecode(it.segment, it.params.charset(), it.params.choice("space") == "plus") },
        action(
            "convert.text.morse", group, "Text to Morse", "Encode letters, digits and common punctuation as Morse code",
            listOf("code", "dots")
        ) { textToMorse(it.segment) },
        action(
            "convert.morse.text", group, "Morse to Text", "Decode Morse code, with / between words",
            listOf("code", "dots")
        ) { morseToText(it.segment) }
    )
}
