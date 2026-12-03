package com.sk.devutils.util.text

import java.util.regex.Pattern

object TextMarks {

    fun markAllMatches(text: CharSequence, spec: SearchSpec): List<IntRange> =
        TextSearch.findAll(text, spec.compile()).map { it.start..<it.end }

    fun markLinesContaining(text: CharSequence, spec: SearchSpec, invert: Boolean = false): Set<Int> =
        linesContaining(text, spec.compile(), invert)

    fun bookmarkLinesContaining(text: CharSequence, spec: SearchSpec, invert: Boolean = false): Set<Int> =
        linesContaining(text, spec.compile(), invert)

    fun removeAll(): Set<Int> = emptySet()

    fun invert(lineCount: Int, marks: Set<Int>): Set<Int> = (1..lineCount).filterTo(sortedSetOf()) { it !in marks }

    fun next(marks: Set<Int>, currentLine: Int, wrap: Boolean): Int? =
        marks.filter { it > currentLine }.minOrNull() ?: if (wrap) marks.minOrNull() else null

    fun previous(marks: Set<Int>, currentLine: Int, wrap: Boolean): Int? =
        marks.filter { it < currentLine }.maxOrNull() ?: if (wrap) marks.maxOrNull() else null

    fun parse(raw: String): Set<Int> {
        val out = sortedSetOf<Int>()
        for (token in raw.split(',', ' ', ';').filter { it.isNotBlank() }) {
            val bounds = token.trim().split('-')
            val first = bounds[0].toIntOrNull()
            val last = if (bounds.size == 2) bounds[1].toIntOrNull() else first
            if (bounds.size > 2 || first == null || last == null || first < 1 || last < first) {
                throw TextActionInputException("'$token' is not a line number or range", parameter = "marks")
            }
            for (line in first..last) out.add(line)
        }
        return out
    }

    fun format(marks: Set<Int>): String = marks.sorted().joinToString(",")

    private fun linesContaining(text: CharSequence, pattern: Pattern, invert: Boolean): Set<Int> {
        val index = LineIndex(text)
        val matcher = pattern.matcher(text)
        val out = sortedSetOf<Int>()
        for (line in 0 until index.count) {
            matcher.region(index.start(line), index.end(line))
            if (matcher.find() != invert) out.add(line + 1)
        }
        return out
    }
}
