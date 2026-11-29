package com.sk.devutils.util.compare

import com.sk.devutils.util.spi.PreviewModel

enum class DiffGranularity { LINE, WORD, CHARACTER }

data class DiffOptions(
    val ignoreWhitespace: Boolean = false,
    val ignoreCase: Boolean = false,
    val granularity: DiffGranularity = DiffGranularity.LINE
)

enum class DiffLineKind { EQUAL, ADDED, REMOVED, CHANGED }

data class DiffSpan(val start: Int, val end: Int) {
    init {
        require(start in 0..end) { "start must be between 0 and end" }
    }
}

data class DiffLine(val number: Int, val text: String, val spans: List<DiffSpan> = emptyList())

data class DiffRow(val kind: DiffLineKind, val left: DiffLine?, val right: DiffLine?)

data class DiffHunk(val firstRow: Int, val rowCount: Int) {
    val endRow: Int
        get() = firstRow + rowCount
}

data class InlineRow(
    val kind: DiffLineKind,
    val leftNumber: Int?,
    val rightNumber: Int?,
    val text: String,
    val spans: List<DiffSpan> = emptyList()
)

data class InlineView(val rows: List<InlineRow>, val hunkRanges: List<IntRange>)

data class DiffReport(val rows: List<DiffRow>, val hunks: List<DiffHunk>) {
    val added: Int = rows.count { it.kind == DiffLineKind.ADDED }
    val removed: Int = rows.count { it.kind == DiffLineKind.REMOVED }
    val changed: Int = rows.count { it.kind == DiffLineKind.CHANGED }
    val identical: Boolean
        get() = hunks.isEmpty()
    val leftLineCount: Int
        get() = rows.count { it.left != null }
    val rightLineCount: Int
        get() = rows.count { it.right != null }

    fun toPreviewModel(): PreviewModel.DiffResult = PreviewModel.DiffResult(added, removed, changed)

    fun inlineView(): InlineView {
        val inline = ArrayList<InlineRow>(rows.size)
        val ranges = ArrayList<IntRange>(hunks.size)
        var rowIndex = 0
        for (hunk in hunks) {
            while (rowIndex < hunk.firstRow) {
                inline.add(equalInlineRow(rows[rowIndex]))
                rowIndex++
            }
            val start = inline.size
            val hunkRows = rows.subList(hunk.firstRow, hunk.endRow)
            hunkRows.forEach { row ->
                row.left?.let { inline.add(InlineRow(row.kind, it.number, null, it.text, it.spans)) }
            }
            hunkRows.forEach { row ->
                row.right?.let { inline.add(InlineRow(row.kind, null, it.number, it.text, it.spans)) }
            }
            ranges.add(start until inline.size)
            rowIndex = hunk.endRow
        }
        while (rowIndex < rows.size) {
            inline.add(equalInlineRow(rows[rowIndex]))
            rowIndex++
        }
        return InlineView(inline, ranges)
    }

    private fun equalInlineRow(row: DiffRow): InlineRow =
        InlineRow(row.kind, row.left?.number, row.right?.number, row.left?.text ?: row.right?.text.orEmpty())

    companion object {
        val EMPTY: DiffReport = DiffReport(emptyList(), emptyList())
    }
}
