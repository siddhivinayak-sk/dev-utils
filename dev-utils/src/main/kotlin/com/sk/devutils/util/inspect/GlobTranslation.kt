package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

enum class GlobSemantics(val separator: Char, val separatorRegex: String, val regexFlags: Int) {
    UNIX('/', "/", 0),
    WINDOWS('\\', "\\\\", Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE);

    val caseSensitive: Boolean get() = (regexFlags and Pattern.CASE_INSENSITIVE) == 0

    fun normalize(candidate: String): String = if (this == WINDOWS) candidate.replace('/', '\\') else candidate
}

class GlobSyntaxException(
    val reason: String,
    val glob: String,
    val globIndex: Int,
    cause: Throwable?
) : PatternSyntaxException(reason, glob, globIndex) {
    init {
        if (cause != null) initCause(cause)
    }
}

object GlobTranslator {
    fun toRegex(glob: String, semantics: GlobSemantics): String = GlobScanner(glob, semantics).translate()

    fun compile(glob: String, semantics: GlobSemantics): Pattern {
        val regex = toRegex(glob, semantics)
        return try {
            Pattern.compile(regex, semantics.regexFlags)
        } catch (invalid: PatternSyntaxException) {
            val reason = Messages.text("utility.glob.reason.regex", invalid.description.orEmpty())
            throw GlobSyntaxException(reason, glob, -1, invalid)
        }
    }

    fun matches(pattern: Pattern, candidate: String, semantics: GlobSemantics): Boolean =
        pattern.matcher(semantics.normalize(candidate)).matches()
}

private class GlobScanner(private val glob: String, private val semantics: GlobSemantics) {
    private val regex = StringBuilder("^")
    private var index = 0
    private var groupStart = -1
    private val notSeparator = "[^" + semantics.separatorRegex + "]"

    fun translate(): String {
        while (index < glob.length) {
            when (val c = glob[index++]) {
                '\\' -> escape()
                '/' -> regex.append(semantics.separatorRegex)
                '[' -> characterClass()
                '{' -> openGroup()
                '}' -> closeGroup()
                ',' -> regex.append(if (groupStart >= 0) ")|(?:" else ",")
                '*' -> star()
                '?' -> regex.append(notSeparator)
                else -> literal(c)
            }
        }
        if (groupStart >= 0) fail("utility.glob.reason.unclosedGroup", groupStart)
        return regex.append('$').toString()
    }

    private fun peek(): Char = if (index < glob.length) glob[index] else END

    private fun escape() {
        if (index == glob.length) fail("utility.glob.reason.noEscape", index - 1)
        val next = glob[index++]
        if (next in GLOB_META || next in REGEX_META) regex.append('\\')
        regex.append(next)
    }

    private fun characterClass() {
        val start = index - 1
        regex.append("[[^").append(semantics.separatorRegex).append("]&&[")
        if (peek() == '^') {
            regex.append("\\^")
            index++
        } else {
            if (peek() == '!') {
                regex.append('^')
                index++
            }
            if (peek() == '-') {
                regex.append('-')
                index++
            }
        }
        var hasRangeStart = false
        var last = END
        var c = END
        while (index < glob.length) {
            c = glob[index++]
            if (c == ']') break
            if (c == '/' || (semantics == GlobSemantics.WINDOWS && c == '\\')) {
                fail("utility.glob.reason.separatorInClass", index - 1, c.toString())
            }
            if (c == '\\' || c == '[' || (c == '&' && peek() == '&')) regex.append('\\')
            regex.append(c)
            if (c == '-') {
                if (!hasRangeStart) fail("utility.glob.reason.invalidRange", index - 1)
                c = peek()
                index++
                if (c == END || c == ']') break
                if (c < last) fail("utility.glob.reason.invalidRange", index - 3)
                regex.append(c)
                hasRangeStart = false
            } else {
                hasRangeStart = true
                last = c
            }
        }
        if (c != ']') fail("utility.glob.reason.unclosedClass", start)
        regex.append("]]")
    }

    private fun openGroup() {
        if (groupStart >= 0) fail("utility.glob.reason.nestedGroup", index - 1)
        regex.append("(?:(?:")
        groupStart = index - 1
    }

    private fun closeGroup() {
        if (groupStart >= 0) {
            regex.append("))")
            groupStart = -1
        } else {
            regex.append('}')
        }
    }

    private fun star() {
        if (peek() == '*') {
            regex.append(".*")
            index++
        } else {
            regex.append(notSeparator).append('*')
        }
    }

    private fun literal(c: Char) {
        if (c in REGEX_META) regex.append('\\')
        regex.append(c)
    }

    private fun fail(reasonKey: String, at: Int, vararg args: String): Nothing {
        val reason = Messages.text(reasonKey, *args)
        throw GlobSyntaxException(reason, glob, at.coerceIn(0, glob.length), null)
    }

    private companion object {
        const val REGEX_META = ".^$+{[]|()"
        const val GLOB_META = "\\*?[{"
        const val END = '\u0000'
    }
}
