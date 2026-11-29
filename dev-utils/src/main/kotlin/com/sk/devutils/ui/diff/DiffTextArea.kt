package com.sk.devutils.ui.diff

import com.sk.devutils.util.compare.DiffLineKind
import com.sk.devutils.util.compare.DiffSpan
import java.awt.Color
import java.awt.Graphics
import java.awt.Point
import java.awt.Rectangle
import java.awt.Shape
import javax.swing.JTextArea
import javax.swing.UIManager
import javax.swing.text.BadLocationException
import javax.swing.text.DefaultHighlighter
import javax.swing.text.Highlighter
import javax.swing.text.JTextComponent
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal data class DiffRowStyle(val kind: DiffLineKind?, val spans: List<DiffSpan> = emptyList())

internal class DiffTextArea : JTextArea() {
    private var styles: List<DiffRowStyle> = emptyList()

    var palette: DiffPalette = DiffPalette.LIGHT
        set(value) {
            field = value
            repaint()
        }

    var currentRows: IntRange = IntRange.EMPTY
        set(value) {
            field = value
            repaint()
        }

    init {
        highlighter = DefaultHighlighter()
        isEditable = false
        lineWrap = false
        highlighter.addHighlight(0, 0, RowPainter())
    }

    override fun updateUI() {
        super.updateUI()
        val themed = UIManager.getColor("TextArea.background")
        if (themed != null) background = Color(themed.rgb)
    }

    fun showRows(texts: List<String>, rowStyles: List<DiffRowStyle>) {
        styles = rowStyles
        currentRows = IntRange.EMPTY
        text = texts.joinToString(LINE_SEPARATOR)
        caretPosition = 0
    }

    fun rowRectangle(row: Int): Rectangle? =
        try {
            modelToView2D(getLineStartOffset(row))?.bounds
        } catch (invalid: BadLocationException) {
            null
        }

    fun visibleRows(clip: Rectangle): IntRange {
        if (styles.isEmpty()) return IntRange.EMPTY
        return try {
            val first = getLineOfOffset(viewToModel2D(Point(0, clip.y)).coerceIn(0, document.length))
            val last = getLineOfOffset(viewToModel2D(Point(0, clip.y + clip.height)).coerceIn(0, document.length))
            first..min(last, styles.lastIndex)
        } catch (invalid: BadLocationException) {
            IntRange.EMPTY
        }
    }

    private fun paintRows(graphics: Graphics) {
        val clip = graphics.clipBounds ?: Rectangle(0, 0, width, height)
        for (row in visibleRows(clip)) {
            try {
                paintRow(graphics, row, clip)
            } catch (invalid: BadLocationException) {
                return
            }
        }
    }

    private fun paintRow(graphics: Graphics, row: Int, clip: Rectangle) {
        val lineStart = getLineStartOffset(row)
        val lineEnd = getLineEndOffset(row)
        val origin = modelToView2D(lineStart) ?: return
        val top = origin.y.toInt()
        val rowHeight = ceil(origin.height).toInt()
        val style = styles[row]
        palette.lineColor(style.kind)?.let { color ->
            graphics.color = color
            graphics.fillRect(clip.x, top, clip.width, rowHeight)
        }
        palette.emphasisColor(style.kind)?.let { color ->
            graphics.color = color
            style.spans.forEach { span ->
                val startX = modelToView2D(min(lineStart + span.start, lineEnd))?.x?.toInt() ?: return@forEach
                val endX = modelToView2D(min(lineStart + span.end, lineEnd))?.x?.toInt() ?: return@forEach
                graphics.fillRect(startX, top, max(MIN_SPAN_WIDTH, endX - startX), rowHeight)
            }
        }
        if (row in currentRows) {
            graphics.color = palette.currentMarker
            graphics.fillRect(0, top, CURRENT_MARKER_WIDTH, rowHeight)
        }
    }

    private inner class RowPainter : Highlighter.HighlightPainter {
        override fun paint(graphics: Graphics, start: Int, end: Int, bounds: Shape, component: JTextComponent) {
            paintRows(graphics)
        }
    }

    private companion object {
        const val LINE_SEPARATOR = "\n"
        const val MIN_SPAN_WIDTH = 2
        const val CURRENT_MARKER_WIDTH = 3
    }
}
