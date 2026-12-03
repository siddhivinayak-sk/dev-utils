package com.sk.devutils.util.text

import java.util.regex.Matcher
import java.util.regex.Pattern

enum class SearchMode(val key: String) {
    NORMAL("normal"),
    EXTENDED("extended"),
    REGEX("regex");

    companion object {
        fun fromKey(key: String): SearchMode = entries.first { it.key == key }
    }
}

data class SearchSpec(
    val pattern: String,
    val mode: SearchMode = SearchMode.NORMAL,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val dotAll: Boolean = false,
    val wrap: Boolean = true
) {
    fun compile(): Pattern {
        val source = when (mode) {
            SearchMode.NORMAL -> Pattern.quote(pattern)
            SearchMode.EXTENDED -> Pattern.quote(TextSearch.unescapeExtended(pattern))
            SearchMode.REGEX -> pattern
        }
        var flags = 0
        if (!matchCase) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        if (dotAll) flags = flags or Pattern.DOTALL
        if (mode == SearchMode.REGEX) flags = flags or Pattern.MULTILINE
        val plain = Pattern.compile(source, flags)
        if (!wholeWord) return plain
        return Pattern.compile("(?<![\\p{L}\\p{N}_])(?:$source)(?![\\p{L}\\p{N}_])", flags)
    }

    fun template(replacement: String, compiled: Pattern): ReplacementTemplate = when (mode) {
        SearchMode.NORMAL -> ReplacementTemplate.literal(replacement)
        SearchMode.EXTENDED -> ReplacementTemplate.literal(TextSearch.unescapeExtended(replacement))
        SearchMode.REGEX -> ReplacementTemplate.parse(replacement, compiled.matcher("").groupCount())
    }
}

data class SearchMatch(
    val start: Int,
    val end: Int,
    val line: Int,
    val column: Int,
    val lineText: String,
    val text: String
)

data class ReplaceOutcome(val output: String, val count: Int)

class LineIndex(text: CharSequence) {
    private val starts: IntArray
    private val textLength = text.length

    init {
        var lines = 1
        for (index in 0 until text.length) if (text[index] == '\n') lines++
        starts = IntArray(lines)
        var next = 1
        for (index in 0 until text.length) if (text[index] == '\n') starts[next++] = index + 1
    }

    val count: Int get() = starts.size

    fun lineOf(offset: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= offset) low = mid else high = mid - 1
        }
        return low
    }

    fun start(line: Int): Int = starts[line]

    fun end(line: Int): Int = if (line + 1 < starts.size) starts[line + 1] - 1 else textLength
}

class ReplacementTemplate private constructor(private val parts: List<Part>) {

    private enum class CaseShift { NONE, UPPER, LOWER }

    private sealed interface Part {
        data class Literal(val text: String) : Part
        data class Group(val index: Int) : Part
        data class Named(val name: String) : Part
        data class Shift(val shift: CaseShift) : Part
    }

    fun expand(matcher: Matcher, out: StringBuilder) {
        var shift = CaseShift.NONE
        for (part in parts) {
            val piece = when (part) {
                is Part.Literal -> part.text
                is Part.Group -> matcher.group(part.index).orEmpty()
                is Part.Named -> try {
                    matcher.group(part.name).orEmpty()
                } catch (failure: IllegalArgumentException) {
                    throw TextActionInputException(
                        "The replacement refers to the unknown group '${part.name}'",
                        parameter = "replacement"
                    )
                }
                is Part.Shift -> {
                    shift = part.shift
                    continue
                }
            }
            out.append(
                when (shift) {
                    CaseShift.NONE -> piece
                    CaseShift.UPPER -> piece.uppercase()
                    CaseShift.LOWER -> piece.lowercase()
                }
            )
        }
    }

    companion object {
        fun literal(text: String): ReplacementTemplate = ReplacementTemplate(listOf(Part.Literal(text)))

        fun parse(raw: String, groupCount: Int): ReplacementTemplate {
            val parts = ArrayList<Part>()
            val pending = StringBuilder()
            fun flush() {
                if (pending.isNotEmpty()) {
                    parts.add(Part.Literal(pending.toString()))
                    pending.setLength(0)
                }
            }
            fun group(number: Int) {
                if (number > groupCount) {
                    throw TextActionInputException(
                        "The replacement refers to group $number but the pattern has only $groupCount",
                        parameter = "replacement"
                    )
                }
                flush()
                parts.add(Part.Group(number))
            }
            var index = 0
            while (index < raw.length) {
                val c = raw[index]
                val next = raw.getOrNull(index + 1)
                if (c == '\\' && next != null) {
                    index += 2
                    when (next) {
                        'U' -> { flush(); parts.add(Part.Shift(CaseShift.UPPER)) }
                        'L' -> { flush(); parts.add(Part.Shift(CaseShift.LOWER)) }
                        'E' -> { flush(); parts.add(Part.Shift(CaseShift.NONE)) }
                        'n' -> pending.append('\n')
                        'r' -> pending.append('\r')
                        't' -> pending.append('\t')
                        '\\' -> pending.append('\\')
                        in '0'..'9' -> group(next - '0')
                        else -> pending.append('\\').append(next)
                    }
                } else if (c == '$' && next != null && next.isDigit()) {
                    var number = next - '0'
                    index += 2
                    while (index < raw.length && raw[index].isDigit() && number * 10 + (raw[index] - '0') <= groupCount) {
                        number = number * 10 + (raw[index] - '0')
                        index++
                    }
                    group(number)
                } else if (c == '$' && next == '{') {
                    val close = raw.indexOf('}', index + 2)
                    if (close < 0) {
                        throw TextActionInputException("The replacement has an unterminated \${", index, "replacement")
                    }
                    flush()
                    parts.add(Part.Named(raw.substring(index + 2, close)))
                    index = close + 1
                } else {
                    pending.append(c)
                    index++
                }
            }
            flush()
            return ReplacementTemplate(parts)
        }
    }
}

object TextSearch {

    fun unescapeExtended(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val c = value[index]
            val next = value.getOrNull(index + 1)
            if (c != '\\' || next == null) {
                out.append(c)
                index++
                continue
            }
            when (next) {
                'n' -> { out.append('\n'); index += 2 }
                'r' -> { out.append('\r'); index += 2 }
                't' -> { out.append('\t'); index += 2 }
                '0' -> { out.append('\u0000'); index += 2 }
                '\\' -> { out.append('\\'); index += 2 }
                'x' -> {
                    val hex = value.substring(index + 2, minOf(index + 4, value.length))
                    if (hex.length == 2 && hex.all(TextCodecs::isHexDigit)) {
                        out.append(hex.toInt(16).toChar())
                        index += 4
                    } else {
                        out.append(c).append(next)
                        index += 2
                    }
                }
                else -> { out.append(c).append(next); index += 2 }
            }
        }
        return out.toString()
    }

    fun findAll(text: CharSequence, pattern: Pattern, start: Int = 0, end: Int = text.length): List<SearchMatch> {
        val index = LineIndex(text)
        val matcher = regionMatcher(text, pattern, start, end)
        val matches = ArrayList<SearchMatch>()
        while (matcher.find()) matches.add(toMatch(text, index, matcher.start(), matcher.end()))
        return matches
    }

    fun count(text: CharSequence, pattern: Pattern, start: Int = 0, end: Int = text.length): Int {
        val matcher = regionMatcher(text, pattern, start, end)
        var total = 0
        while (matcher.find()) total++
        return total
    }

    fun next(text: CharSequence, pattern: Pattern, from: Int, wrap: Boolean): SearchMatch? {
        val origin = from.coerceIn(0, text.length)
        val index = LineIndex(text)
        val forward = regionMatcher(text, pattern, origin, text.length)
        if (forward.find()) return toMatch(text, index, forward.start(), forward.end())
        if (!wrap) return null
        val again = regionMatcher(text, pattern, 0, text.length)
        return if (again.find()) toMatch(text, index, again.start(), again.end()) else null
    }

    fun previous(text: CharSequence, pattern: Pattern, before: Int, wrap: Boolean): SearchMatch? {
        val limit = before.coerceIn(0, text.length)
        val index = LineIndex(text)
        val matcher = regionMatcher(text, pattern, 0, text.length)
        var candidate: IntRange? = null
        var last: IntRange? = null
        while (matcher.find()) {
            last = matcher.start()..<matcher.end()
            if (matcher.start() < limit) candidate = last
        }
        val chosen = candidate ?: if (wrap) last else null
        return chosen?.let { toMatch(text, index, it.first, it.last + 1) }
    }

    fun replaceAll(
        text: CharSequence,
        pattern: Pattern,
        template: ReplacementTemplate,
        start: Int = 0,
        end: Int = text.length,
        limit: Int = Int.MAX_VALUE
    ): ReplaceOutcome {
        val matcher = regionMatcher(text, pattern, start, end)
        val out = StringBuilder()
        var last = 0
        var count = 0
        while (count < limit && matcher.find()) {
            out.append(text, last, matcher.start())
            template.expand(matcher, out)
            last = matcher.end()
            count++
        }
        if (count == 0) return ReplaceOutcome(text.toString(), 0)
        out.append(text, last, text.length)
        return ReplaceOutcome(out.toString(), count)
    }

    fun replaceNext(
        text: CharSequence,
        pattern: Pattern,
        template: ReplacementTemplate,
        from: Int,
        wrap: Boolean
    ): ReplaceOutcome {
        val match = next(text, pattern, from, wrap) ?: return ReplaceOutcome(text.toString(), 0)
        return replaceAll(text, pattern, template, match.start, text.length, 1)
    }

    fun listing(matches: List<SearchMatch>, header: String): String {
        val out = StringBuilder(header)
        for (match in matches) {
            out.append('\n').append(match.line).append(':').append(match.column).append('\t').append(match.lineText)
        }
        return out.toString()
    }

    fun regionMatcher(text: CharSequence, pattern: Pattern, start: Int, end: Int): Matcher {
        val matcher = pattern.matcher(text)
        matcher.region(start.coerceIn(0, text.length), end.coerceIn(0, text.length))
        matcher.useTransparentBounds(true)
        matcher.useAnchoringBounds(false)
        return matcher
    }

    private fun toMatch(text: CharSequence, index: LineIndex, start: Int, end: Int): SearchMatch {
        val line = index.lineOf(start)
        return SearchMatch(
            start,
            end,
            line + 1,
            start - index.start(line) + 1,
            text.subSequence(index.start(line), index.end(line)).toString(),
            text.subSequence(start, end).toString()
        )
    }
}
