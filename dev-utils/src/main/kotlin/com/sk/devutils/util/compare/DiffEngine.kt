package com.sk.devutils.util.compare

import com.github.difflib.DiffUtils
import com.github.difflib.algorithm.DiffAlgorithmListener
import com.github.difflib.algorithm.myers.MyersDiff
import com.github.difflib.patch.AbstractDelta
import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.util.concurrent.CancellationException
import kotlin.math.min

class DiffCancelledException : CancellationException("The comparison was cancelled")

object DiffEngine {
    private val LINE_BREAK = Regex("\r\n|\r|\n")

    fun compare(
        left: String,
        right: String,
        options: DiffOptions = DiffOptions(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): DiffReport {
        if (left == right) {
            checkCancelled(cancellation)
            val lines = splitLines(left)
            return ReportBuilder(lines, lines, options, cancellation).finish()
        }
        val leftLines = splitLines(left)
        val rightLines = splitLines(right)
        val leftKeys = leftLines.map { normalizeLine(it, options) }
        checkCancelled(cancellation)
        val rightKeys = rightLines.map { normalizeLine(it, options) }
        val builder = ReportBuilder(leftLines, rightLines, options, cancellation)
        diff(leftKeys, rightKeys, cancellation).forEach(builder::append)
        return builder.finish()
    }

    fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split(LINE_BREAK)
        return if (lines.last().isEmpty()) lines.dropLast(1) else lines
    }

    fun normalizeLine(line: String, options: DiffOptions): String {
        if (!options.ignoreWhitespace && !options.ignoreCase) return line
        val normalized = StringBuilder(line.length)
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            index += Character.charCount(codePoint)
            if (options.ignoreWhitespace && isSpace(codePoint)) continue
            normalized.appendCodePoint(if (options.ignoreCase) foldCase(codePoint) else codePoint)
        }
        return normalized.toString()
    }

    fun changedSpans(
        left: String,
        right: String,
        options: DiffOptions,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): Pair<List<DiffSpan>, List<DiffSpan>> {
        if (options.granularity == DiffGranularity.LINE) return emptyList<DiffSpan>() to emptyList()
        val leftTokens = tokenize(left, options)
        val rightTokens = tokenize(right, options)
        val leftSpans = ArrayList<DiffSpan>()
        val rightSpans = ArrayList<DiffSpan>()
        diff(leftTokens.map { it.key }, rightTokens.map { it.key }, cancellation).forEach { delta ->
            spanOf(leftTokens, delta.source.position, delta.source.size())?.let(leftSpans::add)
            spanOf(rightTokens, delta.target.position, delta.target.size())?.let(rightSpans::add)
        }
        return leftSpans to rightSpans
    }

    internal fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw DiffCancelledException()
    }

    private fun <T> diff(
        source: List<T>,
        target: List<T>,
        cancellation: CancellationToken
    ): List<AbstractDelta<T>> {
        checkCancelled(cancellation)
        return DiffUtils.diff(source, target, MyersDiff<T>(), CancellationListener(cancellation)).deltas
    }

    private fun spanOf(tokens: List<Token>, position: Int, size: Int): DiffSpan? =
        if (size == 0) null else DiffSpan(tokens[position].start, tokens[position + size - 1].end)

    private fun tokenize(line: String, options: DiffOptions): List<Token> {
        val tokens = ArrayList<Token>()
        var start = 0
        while (start < line.length) {
            val end = tokenEnd(line, start, options.granularity)
            val first = line.codePointAt(start)
            if (!(options.ignoreWhitespace && isSpace(first))) {
                val text = line.substring(start, end)
                tokens.add(Token(start, end, if (options.ignoreCase) normalizeLine(text, CASE_ONLY) else text))
            }
            start = end
        }
        return tokens
    }

    private fun tokenEnd(line: String, start: Int, granularity: DiffGranularity): Int {
        val first = line.codePointAt(start)
        val firstEnd = start + Character.charCount(first)
        if (granularity == DiffGranularity.CHARACTER) return firstEnd
        val wordRun = isWordPart(first)
        val spaceRun = isSpace(first)
        if (!wordRun && !spaceRun) return firstEnd
        var end = firstEnd
        while (end < line.length) {
            val next = line.codePointAt(end)
            if ((wordRun && !isWordPart(next)) || (spaceRun && !isSpace(next))) break
            end += Character.charCount(next)
        }
        return end
    }

    private fun isWordPart(codePoint: Int): Boolean =
        Character.isLetterOrDigit(codePoint) || codePoint == UNDERSCORE

    private fun isSpace(codePoint: Int): Boolean =
        Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)

    private fun foldCase(codePoint: Int): Int = Character.toLowerCase(Character.toUpperCase(codePoint))

    private const val UNDERSCORE = '_'.code
    private val CASE_ONLY = DiffOptions(ignoreCase = true)

    private data class Token(val start: Int, val end: Int, val key: String)

    private class CancellationListener(private val cancellation: CancellationToken) : DiffAlgorithmListener {
        override fun diffStart() {
            checkCancelled(cancellation)
        }

        override fun diffStep(value: Int, max: Int) {
            checkCancelled(cancellation)
        }

        override fun diffEnd() {
            checkCancelled(cancellation)
        }
    }

    private class ReportBuilder(
        private val leftLines: List<String>,
        private val rightLines: List<String>,
        private val options: DiffOptions,
        private val cancellation: CancellationToken
    ) {
        private val rows = ArrayList<DiffRow>(maxOf(leftLines.size, rightLines.size))
        private val hunks = ArrayList<DiffHunk>()
        private var leftIndex = 0
        private var rightIndex = 0

        fun append(delta: AbstractDelta<String>) {
            val sourceStart = delta.source.position
            val sourceSize = delta.source.size()
            val targetStart = delta.target.position
            val targetSize = delta.target.size()
            appendEqualUntil(sourceStart)
            val firstRow = rows.size
            val paired = min(sourceSize, targetSize)
            for (offset in 0 until paired) {
                checkCancelled(cancellation)
                appendChanged(sourceStart + offset, targetStart + offset)
            }
            for (offset in paired until sourceSize) {
                rows.add(DiffRow(DiffLineKind.REMOVED, lineAt(leftLines, sourceStart + offset), null))
            }
            for (offset in paired until targetSize) {
                rows.add(DiffRow(DiffLineKind.ADDED, null, lineAt(rightLines, targetStart + offset)))
            }
            hunks.add(DiffHunk(firstRow, rows.size - firstRow))
            leftIndex = sourceStart + sourceSize
            rightIndex = targetStart + targetSize
        }

        fun finish(): DiffReport {
            appendEqualUntil(leftLines.size)
            return DiffReport(rows, hunks)
        }

        private fun appendChanged(leftAt: Int, rightAt: Int) {
            val leftText = leftLines[leftAt]
            val rightText = rightLines[rightAt]
            val (leftSpans, rightSpans) = changedSpans(leftText, rightText, options, cancellation)
            rows.add(
                DiffRow(
                    DiffLineKind.CHANGED,
                    DiffLine(leftAt + 1, leftText, leftSpans),
                    DiffLine(rightAt + 1, rightText, rightSpans)
                )
            )
        }

        private fun appendEqualUntil(leftEnd: Int) {
            while (leftIndex < leftEnd && rightIndex < rightLines.size) {
                checkCancelled(cancellation)
                rows.add(DiffRow(DiffLineKind.EQUAL, lineAt(leftLines, leftIndex), lineAt(rightLines, rightIndex)))
                leftIndex++
                rightIndex++
            }
        }

        private fun lineAt(lines: List<String>, index: Int): DiffLine = DiffLine(index + 1, lines[index])
    }
}
