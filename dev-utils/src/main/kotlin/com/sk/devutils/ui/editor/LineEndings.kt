package com.sk.devutils.ui.editor

import com.sk.devutils.persist.LineEnding

data class LineEndingCounts(val lf: Int, val crlf: Int, val cr: Int) {
    val total: Int
        get() = lf + crlf + cr

    val mixed: Boolean
        get() = listOf(lf, crlf, cr).count { it > 0 } > 1
}

object LineEndings {
    private const val CR = '\r'
    private const val LF = '\n'

    fun separator(ending: LineEnding): String = when (ending) {
        LineEnding.LF -> "\n"
        LineEnding.CRLF -> "\r\n"
        LineEnding.CR -> "\r"
    }

    fun count(text: CharSequence): LineEndingCounts {
        var lf = 0
        var crlf = 0
        var cr = 0
        var index = 0
        while (index < text.length) {
            when (text[index]) {
                CR -> if (index + 1 < text.length && text[index + 1] == LF) {
                    crlf++
                    index++
                } else {
                    cr++
                }
                LF -> lf++
            }
            index++
        }
        return LineEndingCounts(lf, crlf, cr)
    }

    fun detect(text: CharSequence, fallback: LineEnding = LineEnding.LF): LineEnding {
        val counts = count(text)
        if (counts.total == 0) return fallback
        return listOf(LineEnding.LF to counts.lf, LineEnding.CRLF to counts.crlf, LineEnding.CR to counts.cr)
            .maxWith(compareBy<Pair<LineEnding, Int>> { it.second }.thenBy { if (it.first == fallback) 1 else 0 })
            .first
    }

    fun hasLineBreak(text: CharSequence): Boolean = text.any { it == CR || it == LF }

    fun normalize(text: CharSequence): String = convert(text, LineEnding.LF)

    fun convert(text: CharSequence, target: LineEnding): String {
        val separator = separator(target)
        val result = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val current = text[index]
            when (current) {
                CR -> {
                    result.append(separator)
                    if (index + 1 < text.length && text[index + 1] == LF) index++
                }
                LF -> result.append(separator)
                else -> result.append(current)
            }
            index++
        }
        return result.toString()
    }
}
