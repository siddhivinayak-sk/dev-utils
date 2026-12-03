package com.sk.devutils.util.text

object TextSelections {

    private const val OPENERS = "([{"
    private const val CLOSERS = ")]}"

    fun selectAll(text: CharSequence): IntRange = 0..<text.length

    fun selectLine(text: CharSequence, caret: Int): IntRange {
        val position = caret.coerceIn(0, text.length)
        var start = position
        while (start > 0 && text[start - 1] != '\n') start--
        var end = position
        while (end < text.length && text[end] != '\n') end++
        return start..<end
    }

    fun selectWord(text: CharSequence, caret: Int): IntRange? {
        val position = caret.coerceIn(0, text.length)
        val anchor = when {
            position < text.length && isWordChar(text[position]) -> position
            position > 0 && isWordChar(text[position - 1]) -> position - 1
            else -> return null
        }
        var start = anchor
        while (start > 0 && isWordChar(text[start - 1])) start--
        var end = anchor + 1
        while (end < text.length && isWordChar(text[end])) end++
        return start..<end
    }

    fun selectParagraph(text: CharSequence, caret: Int): IntRange? {
        val index = LineIndex(text)
        val current = index.lineOf(caret.coerceIn(0, text.length))
        if (isBlank(text, index, current)) return null
        var first = current
        while (first > 0 && !isBlank(text, index, first - 1)) first--
        var last = current
        while (last < index.count - 1 && !isBlank(text, index, last + 1)) last++
        return index.start(first)..<index.end(last)
    }

    fun selectBetweenBrackets(text: CharSequence, caret: Int): IntRange? {
        val position = caret.coerceIn(0, text.length)
        return bracketPairs(text)
            .filter { it.first < position && position <= it.second }
            .minByOrNull { it.second - it.first }
            ?.let { (it.first + 1)..<it.second }
    }

    fun matchBrace(text: CharSequence, caret: Int): Int? {
        val position = caret.coerceIn(0, text.length)
        val pairs = bracketPairs(text)
        for (candidate in listOf(position, position - 1)) {
            if (candidate < 0 || candidate >= text.length) continue
            pairs.firstOrNull { it.first == candidate }?.let { return it.second }
            pairs.firstOrNull { it.second == candidate }?.let { return it.first }
        }
        return null
    }

    fun invertLines(text: CharSequence, selection: IntRange): List<IntRange> {
        val index = LineIndex(text)
        val first = index.lineOf(selection.first.coerceIn(0, text.length))
        val last = index.lineOf(maxOf(selection.first, selection.last).coerceIn(0, text.length))
        val out = ArrayList<IntRange>()
        if (first > 0) out.add(0..<index.end(first - 1))
        if (last < index.count - 1) out.add(index.start(last + 1)..<index.end(index.count - 1))
        return out
    }

    private fun bracketPairs(text: CharSequence): List<Pair<Int, Int>> {
        val stack = ArrayList<Int>()
        val pairs = ArrayList<Pair<Int, Int>>()
        for (offset in 0 until text.length) {
            val c = text[offset]
            if (OPENERS.indexOf(c) >= 0) {
                stack.add(offset)
            } else {
                val closer = CLOSERS.indexOf(c)
                if (closer >= 0 && stack.isNotEmpty() && text[stack.last()] == OPENERS[closer]) {
                    pairs.add(stack.removeAt(stack.size - 1) to offset)
                }
            }
        }
        return pairs
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    private fun isBlank(text: CharSequence, index: LineIndex, line: Int): Boolean {
        for (offset in index.start(line) until index.end(line)) if (!text[offset].isWhitespace()) return false
        return true
    }
}
