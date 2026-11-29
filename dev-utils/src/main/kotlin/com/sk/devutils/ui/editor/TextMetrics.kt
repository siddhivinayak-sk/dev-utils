package com.sk.devutils.ui.editor

import com.sk.devutils.persist.LineEnding
import java.nio.charset.Charset

data class ContentMetrics(val chars: Long, val bytes: Long, val lines: Int)

data class CaretMetrics(val line: Int, val column: Int, val selectedChars: Long)

data class EditorStatus(
    val content: ContentMetrics,
    val caret: CaretMetrics,
    val lineEnding: LineEnding,
    val detectedLineEnding: LineEnding,
    val charset: Charset,
    val detectedCharset: Charset
)

object TextMetrics {

    fun measure(normalized: CharSequence, lineEnding: LineEnding, charset: Charset): ContentMetrics {
        val breaks = normalized.count { it == '\n' }
        val separator = LineEndings.separator(lineEnding)
        val chars = normalized.length.toLong() + breaks.toLong() * (separator.length - 1)
        val logical = if (lineEnding == LineEnding.LF || breaks == 0) normalized else LineEndings.convert(normalized, lineEnding)
        return ContentMetrics(chars, EditorCharsets.byteLength(logical, charset), breaks + 1)
    }

    fun selectedChars(normalizedSelection: CharSequence, lineEnding: LineEnding): Long {
        val extra = LineEndings.separator(lineEnding).length - 1
        val breaks = if (extra > 0) normalizedSelection.count { it == '\n' } else 0
        return normalizedSelection.length.toLong() + breaks.toLong() * extra
    }
}
