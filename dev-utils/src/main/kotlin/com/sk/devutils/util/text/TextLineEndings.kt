package com.sk.devutils.util.text

import com.sk.devutils.persist.LineEnding

object TextLineEndings {

    fun detect(text: CharSequence): LineEnding? {
        var lf = 0
        var crlf = 0
        var cr = 0
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c == '\r') {
                if (index + 1 < text.length && text[index + 1] == '\n') {
                    crlf++
                    index++
                } else {
                    cr++
                }
            } else if (c == '\n') {
                lf++
            }
            index++
        }
        if (lf == 0 && crlf == 0 && cr == 0) return null
        return when (maxOf(lf, crlf, cr)) {
            crlf -> LineEnding.CRLF
            lf -> LineEnding.LF
            else -> LineEnding.CR
        }
    }

    fun separator(ending: LineEnding): String =
        when (ending) {
            LineEnding.LF -> "\n"
            LineEnding.CRLF -> "\r\n"
            LineEnding.CR -> "\r"
        }

    fun normalize(text: CharSequence): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val c = text[index]
            if (c == '\r') {
                out.append('\n')
                if (index + 1 < text.length && text[index + 1] == '\n') index++
            } else {
                out.append(c)
            }
            index++
        }
        return out.toString()
    }

    fun convert(text: CharSequence, ending: LineEnding): String {
        val normalized = normalize(text)
        return if (ending == LineEnding.LF) normalized else normalized.replace("\n", separator(ending))
    }

    fun normalizedIndex(text: CharSequence, index: Int): Int {
        val limit = index.coerceIn(0, text.length)
        var removed = 0
        var position = 0
        while (position + 1 < limit) {
            if (text[position] == '\r' && text[position + 1] == '\n') {
                removed++
                position++
            }
            position++
        }
        return limit - removed
    }
}
