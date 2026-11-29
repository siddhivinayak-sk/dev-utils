package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import java.util.Locale
import java.util.regex.Pattern

data class RegexExplanationStep(val token: String, val description: String)

object RegexExplainer {
    fun explain(pattern: String, flags: Int, groupCount: Int): List<RegexExplanationStep> {
        if (flags and Pattern.LITERAL != 0) {
            return listOf(RegexExplanationStep(pattern, regexExplainText("literalPattern", pattern)))
        }
        return RegexExplainScanner(pattern, flags, groupCount).scan()
    }
}

private fun regexExplainText(key: String, vararg args: Any): String =
    Messages.text("utility.regex.explain.$key", *args)

private class RegexExplainScanner(
    private val pattern: String,
    flags: Int,
    private val groupCount: Int
) {
    private val comments = flags and Pattern.COMMENTS != 0
    private val multiline = flags and Pattern.MULTILINE != 0
    private val dotAll = flags and Pattern.DOTALL != 0
    private val steps = ArrayList<RegexExplanationStep>()
    private val literalRaw = StringBuilder()
    private val literalValue = StringBuilder()
    private var index = 0
    private var groupNumber = 0

    fun scan(): List<RegexExplanationStep> {
        while (index < pattern.length) scanOne()
        flushLiteral()
        return steps
    }

    private fun scanOne() {
        val current = pattern[index]
        when {
            comments && current.isWhitespace() -> index++
            comments && current == '#' -> skipComment()
            current == '\\' -> escape()
            current == '[' -> characterClass()
            current == '(' -> groupOpen()
            current == ')' -> single("group.end")
            current == '|' -> single("alternation")
            current == '^' -> single(if (multiline) "startLine" else "startInput")
            current == '$' -> single(if (multiline) "endLine" else "endInput")
            current == '.' -> single(if (dotAll) "dotAll" else "dot")
            quantifierLength(index) > 0 -> quantifier()
            else -> literal(current.toString(), 1)
        }
    }

    private fun single(key: String) {
        val token = pattern.substring(index, index + 1)
        index++
        emit(token, regexExplainText(key))
    }

    private fun emit(token: String, description: String) {
        flushLiteral()
        steps += RegexExplanationStep(token, description)
    }

    private fun literal(value: String, consumed: Int) {
        val raw = pattern.substring(index, index + consumed)
        index += consumed
        if (quantifierLength(index) > 0) {
            emit(raw, regexExplainText("literal", value))
        } else {
            literalRaw.append(raw)
            literalValue.append(value)
        }
    }

    private fun flushLiteral() {
        if (literalRaw.isEmpty()) return
        steps += RegexExplanationStep(literalRaw.toString(), regexExplainText("literal", literalValue.toString()))
        literalRaw.setLength(0)
        literalValue.setLength(0)
    }

    private fun skipComment() {
        val end = pattern.indexOf('\n', index)
        index = if (end < 0) pattern.length else end + 1
    }

    private fun quantifierLength(at: Int): Int {
        if (at >= pattern.length) return 0
        val base = when (pattern[at]) {
            '*', '+', '?' -> 1
            '{' -> braceLength(at)
            else -> 0
        }
        if (base == 0) return 0
        val suffix = at + base
        return if (suffix < pattern.length && (pattern[suffix] == '?' || pattern[suffix] == '+')) base + 1 else base
    }

    private fun braceLength(at: Int): Int {
        val matcher = BRACE.matcher(pattern).region(at, pattern.length)
        return if (matcher.lookingAt()) matcher.end() - at else 0
    }

    private fun quantifier() {
        val length = quantifierLength(index)
        val token = pattern.substring(index, index + length)
        index += length
        val baseEnd = if (token[0] == '{') token.indexOf('}') + 1 else 1
        val count = countText(token.substring(0, baseEnd))
        val mode = when (token.substring(baseEnd)) {
            "?" -> "quantifier.lazy"
            "+" -> "quantifier.possessive"
            else -> "quantifier.greedy"
        }
        emit(token, regexExplainText(mode, count))
    }

    private fun countText(base: String): String = when (base) {
        "*" -> regexExplainText("count.zeroOrMore")
        "+" -> regexExplainText("count.oneOrMore")
        "?" -> regexExplainText("count.optional")
        else -> {
            val bounds = base.substring(1, base.length - 1)
            val comma = bounds.indexOf(',')
            when {
                comma < 0 -> regexExplainText("count.exactly", bounds)
                comma == bounds.length - 1 -> regexExplainText("count.atLeast", bounds.substring(0, comma))
                else -> regexExplainText("count.between", bounds.substring(0, comma), bounds.substring(comma + 1))
            }
        }
    }

    private fun characterClass() {
        val end = classEnd(index)
        val token = pattern.substring(index, end)
        index = end
        val negated = token.startsWith("[^")
        val body = token.substring(if (negated) 2 else 1, if (token.endsWith("]")) token.length - 1 else token.length)
        val key = when {
            body.contains("&&") || body.contains('[') -> "classComplex"
            negated -> "classNegated"
            else -> "class"
        }
        emit(token, regexExplainText(key, body))
    }

    private fun classEnd(start: Int): Int {
        var position = start + 1
        if (position < pattern.length && pattern[position] == '^') position++
        if (position < pattern.length && pattern[position] == ']') position++
        var depth = 1
        while (position < pattern.length) {
            when (pattern[position]) {
                '\\' -> position++
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return position + 1
                }
            }
            position++
        }
        return pattern.length
    }

    private fun groupOpen() {
        if (!pattern.startsWith("(?", index)) {
            groupNumber++
            index++
            emit("(", regexExplainText("group.capture", groupNumber.toString()))
            return
        }
        val prefix = GROUP_PREFIXES.firstOrNull { pattern.startsWith(it.first, index) }
        if (prefix != null) {
            index += prefix.first.length
            emit(prefix.first, regexExplainText(prefix.second))
            return
        }
        if (pattern.startsWith("(?<", index)) {
            namedGroup()
            return
        }
        inlineFlags()
    }

    private fun namedGroup() {
        val close = pattern.indexOf('>', index)
        val end = if (close < 0) pattern.length else close + 1
        val token = pattern.substring(index, end)
        val name = token.removePrefix("(?<").removeSuffix(">")
        index = end
        groupNumber++
        emit(token, regexExplainText("group.named", name, groupNumber.toString()))
    }

    private fun inlineFlags() {
        var position = index + 2
        while (position < pattern.length && pattern[position] in INLINE_FLAG_CHARACTERS) position++
        val terminator = if (position < pattern.length) pattern[position] else ' '
        val flags = pattern.substring(index + 2, position)
        val key = when (terminator) {
            ')' -> "group.flags"
            ':' -> "group.flagsScoped"
            else -> "group.unknown"
        }
        val end = if (terminator == ')' || terminator == ':') position + 1 else index + 2
        val token = pattern.substring(index, end)
        index = end
        emit(token, regexExplainText(key, flags))
    }

    private fun escape() {
        if (index + 1 >= pattern.length) {
            index++
            emit("\\", regexExplainText("escape.unknown", "\\"))
            return
        }
        val letter = pattern[index + 1]
        when (letter) {
            in SIMPLE_ESCAPES -> simpleEscape(letter)
            in NAMED_CHARACTER_ESCAPES -> fixedEscape(2, regexExplainText("escape.char.$letter"))
            '0' -> codeEscape(2 + octalLength(index + 2), 8, index + 2)
            'x' -> hexEscape()
            'u' -> codeEscape(minOf(6, pattern.length - index), 16, index + 2)
            'c' -> controlEscape()
            'p', 'P' -> propertyEscape(letter == 'P')
            'N' -> bracedEscape('{', '}', "escape.namedChar")
            'k' -> bracedEscape('<', '>', "escape.namedBackreference")
            'Q' -> quotedEscape()
            in '1'..'9' -> backreference()
            else -> if (letter.isLetterOrDigit()) {
                fixedEscape(2, regexExplainText("escape.unknown", "\\$letter"))
            } else {
                literal(letter.toString(), 2)
            }
        }
    }

    private fun simpleEscape(letter: Char) {
        if (letter == 'b' && pattern.startsWith("{g}", index + 2)) {
            fixedEscape(5, regexExplainText("escape.graphemeBoundary"))
        } else {
            fixedEscape(2, regexExplainText("escape.$letter"))
        }
    }

    private fun fixedEscape(length: Int, description: String) {
        val end = minOf(index + length, pattern.length)
        val token = pattern.substring(index, end)
        index = end
        emit(token, description)
    }

    private fun octalLength(start: Int): Int {
        var length = 0
        while (length < 3 && start + length < pattern.length && pattern[start + length] in '0'..'7') length++
        if (length == 3 && pattern[start] > '3') length = 2
        return length
    }

    private fun hexEscape() {
        if (pattern.startsWith("{", index + 2)) {
            val close = pattern.indexOf('}', index + 3)
            val end = if (close < 0) pattern.length else close + 1
            codeEscape(end - index, 16, index + 3, end - 1)
        } else {
            codeEscape(minOf(4, pattern.length - index), 16, index + 2)
        }
    }

    private fun codeEscape(length: Int, radix: Int, digitsStart: Int, digitsEnd: Int = index + length) {
        val digits = pattern.substring(digitsStart, maxOf(digitsStart, minOf(digitsEnd, pattern.length)))
        val codePoint = digits.toIntOrNull(radix)
        if (codePoint == null || !Character.isValidCodePoint(codePoint)) {
            fixedEscape(length, regexExplainText("escape.unknown", pattern.substring(index, minOf(index + length, pattern.length))))
        } else {
            fixedEscape(length, describeCodePoint(codePoint))
        }
    }

    private fun controlEscape() {
        if (index + 2 >= pattern.length) {
            fixedEscape(2, regexExplainText("escape.unknown", "\\c"))
            return
        }
        fixedEscape(3, describeCodePoint(pattern[index + 2].code xor CONTROL_MASK))
    }

    private fun describeCodePoint(codePoint: Int): String {
        val hex = String.format(Locale.ROOT, "%04X", codePoint)
        return if (Character.isISOControl(codePoint) || Character.isWhitespace(codePoint)) {
            regexExplainText("escape.code", hex)
        } else {
            regexExplainText("escape.codeVisible", hex, String(Character.toChars(codePoint)))
        }
    }

    private fun propertyEscape(negated: Boolean) {
        val key = if (negated) "escape.notProperty" else "escape.property"
        if (pattern.startsWith("{", index + 2)) {
            bracedEscape('{', '}', key)
        } else {
            val name = if (index + 2 < pattern.length) pattern.substring(index + 2, index + 3) else ""
            fixedEscape(3, regexExplainText(key, name))
        }
    }

    private fun bracedEscape(open: Char, close: Char, key: String) {
        if (index + 2 >= pattern.length || pattern[index + 2] != open) {
            fixedEscape(2, regexExplainText("escape.unknown", pattern.substring(index, index + 2)))
            return
        }
        val closing = pattern.indexOf(close, index + 3)
        val end = if (closing < 0) pattern.length else closing + 1
        val name = pattern.substring(index + 3, if (closing < 0) pattern.length else closing)
        fixedEscape(end - index, regexExplainText(key, name))
    }

    private fun quotedEscape() {
        val close = pattern.indexOf("\\E", index + 2)
        val contentEnd = if (close < 0) pattern.length else close
        val end = if (close < 0) pattern.length else close + 2
        val token = pattern.substring(index, end)
        val content = pattern.substring(index + 2, contentEnd)
        index = end
        emit(token, regexExplainText("literal", content))
    }

    private fun backreference() {
        var end = index + 2
        var reference = pattern[index + 1] - '0'
        while (end < pattern.length && pattern[end].isDigit()) {
            val extended = reference * 10 + (pattern[end] - '0')
            if (extended > groupCount) break
            reference = extended
            end++
        }
        fixedEscape(end - index, regexExplainText("escape.backreference", reference.toString()))
    }

    private companion object {
        const val CONTROL_MASK = 0x40
        const val INLINE_FLAG_CHARACTERS = "idmsuxcU-"
        const val SIMPLE_ESCAPES = "dDwWsShHvVRXbBAzZG"
        const val NAMED_CHARACTER_ESCAPES = "tnrfae"
        val BRACE: Pattern = Pattern.compile("\\{\\d+(?:,\\d*)?}")
        val GROUP_PREFIXES: List<Pair<String, String>> = listOf(
            "(?:" to "group.nonCapture",
            "(?=" to "group.lookahead",
            "(?!" to "group.negativeLookahead",
            "(?<=" to "group.lookbehind",
            "(?<!" to "group.negativeLookbehind",
            "(?>" to "group.atomic"
        )
    }
}
