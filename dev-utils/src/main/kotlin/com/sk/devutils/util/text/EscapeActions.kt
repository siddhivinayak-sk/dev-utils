package com.sk.devutils.util.text

import java.util.regex.Pattern

internal object EntityCodec {

    private val XML_NAMES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")
    private val HTML_NAMES = XML_NAMES + mapOf(
        "nbsp" to "\u00A0", "copy" to "\u00A9", "reg" to "\u00AE", "trade" to "\u2122", "hellip" to "\u2026",
        "mdash" to "\u2014", "ndash" to "\u2013", "euro" to "\u20AC", "laquo" to "\u00AB", "raquo" to "\u00BB",
        "lsquo" to "\u2018", "rsquo" to "\u2019", "ldquo" to "\u201C", "rdquo" to "\u201D", "bull" to "\u2022",
        "deg" to "\u00B0", "plusmn" to "\u00B1", "times" to "\u00D7", "divide" to "\u00F7", "pound" to "\u00A3",
        "yen" to "\u00A5", "cent" to "\u00A2", "sect" to "\u00A7", "para" to "\u00B6", "middot" to "\u00B7"
    )
    private val ENTITY = Pattern.compile("&(#[xX][0-9A-Fa-f]+|#[0-9]+|[A-Za-z][A-Za-z0-9]*);")
    private val TAG = Pattern.compile("</?[A-Za-z][^>]*>|<!--.*?-->", Pattern.DOTALL)
    private val BREAK = Regex("(?i)^<br[\\s/>]")

    fun escape(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    fun htmlToText(text: String, stripTags: Boolean): String = convert(text, HTML_NAMES, strict = false, stripTags = stripTags)

    fun xmlToText(text: String): String = convert(text, XML_NAMES, strict = true, stripTags = false)

    private fun tagText(tag: String): String =
        if (BREAK.containsMatchIn(tag) || tag.startsWith("</p", ignoreCase = true)) "\n" else ""

    private fun resolve(reference: String, names: Map<String, String>, strict: Boolean, position: Int): String? {
        if (reference.startsWith("#")) {
            val codePoint = if (reference[1] == 'x' || reference[1] == 'X') {
                reference.substring(2).toIntOrNull(16)
            } else {
                reference.substring(1).toIntOrNull()
            }
            if (codePoint == null || codePoint <= 0 || codePoint > 0x10FFFF || codePoint in 0xD800..0xDFFF) {
                throw TextActionInputException("Invalid character reference at position $position", position)
            }
            return String(Character.toChars(codePoint))
        }
        val named = names[reference]
        if (named == null && strict) {
            throw TextActionInputException("Unknown entity '&$reference;' at position $position", position)
        }
        return named
    }

    private fun convert(text: String, names: Map<String, String>, strict: Boolean, stripTags: Boolean): String {
        val out = StringBuilder(text.length)
        val entity = ENTITY.matcher(text)
        val tag = TAG.matcher(text)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (stripTags && c == '<') {
                tag.region(index, text.length)
                if (tag.lookingAt()) {
                    out.append(tagText(tag.group()))
                    index = tag.end()
                    continue
                }
            }
            if (c == '&') {
                entity.region(index, text.length)
                if (entity.lookingAt()) {
                    out.append(resolve(entity.group(1), names, strict, index) ?: entity.group())
                    index = entity.end()
                    continue
                }
                if (strict) throw TextActionInputException("Invalid entity at position $index", index)
            }
            out.append(c)
            index++
        }
        return out.toString()
    }
}

object EscapeActions {

    private val group = TextActionGroup.ENCODE_AND_CONVERT
    private const val REGEX_META = "\\^$.|?*+()[]{}"

    private fun hex4(c: Char): String = String.format("\\u%04X", c.code)

    private fun escapeBackslash(text: String, java: Boolean): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\b' -> out.append("\\b")
                c == '\t' -> out.append("\\t")
                c == '\n' -> out.append("\\n")
                c == '\u000C' -> out.append("\\f")
                c == '\r' -> out.append("\\r")
                java && c == '\'' -> out.append("\\'")
                c.code < 0x20 -> out.append(hex4(c))
                java && c.code > 0x7E -> out.append(hex4(c))
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun unescapeBackslash(text: String, java: Boolean): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c != '\\') {
                out.append(c)
                index++
                continue
            }
            if (index + 1 >= text.length) {
                throw TextActionInputException("Incomplete escape sequence at position $index", index)
            }
            val next = text[index + 1]
            val simple = when (next) {
                '"' -> '"'
                '\\' -> '\\'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                '/' -> if (java) null else '/'
                '\'' -> if (java) '\'' else null
                else -> null
            }
            if (simple != null) {
                out.append(simple)
                index += 2
            } else if (next == 'u') {
                var start = index + 2
                while (java && start < text.length && text[start] == 'u') start++
                val digits = text.substring(start, minOf(start + 4, text.length))
                if (digits.length < 4 || !digits.all { TextCodecs.isHexDigit(it) }) {
                    throw TextActionInputException("Invalid unicode escape at position $index", index)
                }
                out.append(digits.toInt(16).toChar())
                index = start + 4
            } else if (java && next in '0'..'7') {
                val maxDigits = if (next <= '3') 3 else 2
                var end = index + 1
                while (end < text.length && end < index + 1 + maxDigits && text[end] in '0'..'7') end++
                out.append(text.substring(index + 1, end).toInt(8).toChar())
                index = end
            } else {
                throw TextActionInputException("Invalid escape sequence '\\$next' at position $index", index)
            }
        }
        return out.toString()
    }

    private fun escapeCsv(text: String, delimiter: String): String =
        if (text.contains(delimiter) || text.contains('"') || text.contains('\n') || text.contains('\r')) {
            "\"" + text.replace("\"", "\"\"") + "\""
        } else {
            text
        }

    private fun unescapeCsv(text: String): String {
        if (!text.startsWith("\"")) return text
        if (text.length < 2 || !text.endsWith("\"")) {
            throw TextActionInputException("The quoted field is not closed", text.length)
        }
        val out = StringBuilder()
        var index = 1
        val last = text.length - 1
        while (index < last) {
            val c = text[index]
            if (c == '"') {
                if (index + 1 < last && text[index + 1] == '"') {
                    out.append('"')
                    index += 2
                    continue
                }
                throw TextActionInputException("Unescaped quote at position $index", index)
            }
            out.append(c)
            index++
        }
        return out.toString()
    }

    private fun escapeRegex(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            if (c in REGEX_META) out.append('\\')
            out.append(c)
        }
        return out.toString()
    }

    private fun unescapeRegex(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c != '\\') {
                out.append(c)
                index++
                continue
            }
            val next = text.getOrNull(index + 1)
            if (next == null || next.isLetterOrDigit()) {
                throw TextActionInputException("The backslash at position $index does not escape a special character", index)
            }
            out.append(next)
            index += 2
        }
        return out.toString()
    }

    private fun xmlEscape(text: String): String = EntityCodec.escape(text).replace("&#39;", "&apos;")

    private val csvDelimiter =
        TextActionParameter("delimiter", "Field delimiter", ",", allowEmpty = false)

    val actions: List<TextAction> = listOf(
        action("escape.json", group, "Escape JSON String", "Escape quotes, backslashes and control characters for a JSON string", listOf("quote", "string")) {
            escapeBackslash(it.segment, java = false)
        },
        action("unescape.json", group, "Unescape JSON String", "Resolve JSON string escape sequences", listOf("unquote", "string")) {
            unescapeBackslash(it.segment, java = false)
        },
        action("escape.java", group, "Escape Java String", "Escape quotes, backslashes, control and non-ASCII characters for a Java string", listOf("quote", "string")) {
            escapeBackslash(it.segment, java = true)
        },
        action("unescape.java", group, "Unescape Java String", "Resolve Java string escape sequences including octal and unicode", listOf("unquote", "string")) {
            unescapeBackslash(it.segment, java = true)
        },
        action("escape.csv", group, "Escape CSV Field", "Quote the text as one CSV field when it needs quoting", listOf("quote", "field"), listOf(csvDelimiter)) {
            escapeCsv(it.segment, it.params.delimiter("delimiter"))
        },
        action("unescape.csv", group, "Unescape CSV Field", "Remove the quotes of one CSV field and restore doubled quotes", listOf("unquote", "field")) {
            unescapeCsv(it.segment)
        },
        action("escape.regex", group, "Escape Regular Expression", "Add a backslash before regular expression special characters", listOf("quote", "pattern")) {
            escapeRegex(it.segment)
        },
        action("unescape.regex", group, "Unescape Regular Expression", "Remove backslashes before special characters", listOf("unquote", "pattern")) {
            unescapeRegex(it.segment)
        },
        action("escape.xml", group, "Escape XML", "Replace & < > \" and ' by XML entities", listOf("entities", "markup")) {
            xmlEscape(it.segment)
        },
        action("unescape.xml", group, "Unescape XML", "Resolve XML entities and character references", listOf("entities", "markup")) {
            EntityCodec.xmlToText(it.segment)
        }
    )
}
