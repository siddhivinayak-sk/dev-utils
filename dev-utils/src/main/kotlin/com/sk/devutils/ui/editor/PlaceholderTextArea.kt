package com.sk.devutils.ui.editor

import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseEvent
import javax.swing.UIManager
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea

class PlaceholderTextArea(rows: Int, columns: Int) : RSyntaxTextArea(rows, columns) {

    internal var hoverTextAt: ((Int) -> String?)? = null

    var placeholder: String? = null
        set(value) {
            field = value?.takeIf { it.isNotBlank() }
            getAccessibleContext().accessibleDescription = field
            repaint()
        }

    val showingPlaceholder: Boolean
        get() = placeholder != null && document.length == 0

    override fun getToolTipText(event: MouseEvent): String? {
        val lookup = hoverTextAt ?: return super.getToolTipText(event)
        val position = viewToModel2D(event.point)
        for (offset in listOf(position, position - 1)) {
            if (offset !in 0 until document.length) continue
            val start = modelToView2D(offset) ?: continue
            val end = modelToView2D(offset + 1) ?: continue
            val right = if (start.y == end.y) end.x else start.x + getFontMetrics(font).charWidth(document.getText(offset, 1)[0])
            if (event.x >= minOf(start.x, right) && event.x < maxOf(start.x, right) &&
                event.y >= start.y && event.y < start.y + start.height) {
                lookup(offset)?.let { return it }
            }
        }
        return super.getToolTipText(event)
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val text = placeholder ?: return
        if (document.length != 0) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.font = font
            g.color = placeholderColor()
            val metrics = g.fontMetrics
            val border = insets
            val x = border.left
            var y = border.top + metrics.ascent
            text.split('\n').forEach { line ->
                g.drawString(line, x, y)
                y += metrics.height
            }
        } finally {
            g.dispose()
        }
    }

    private fun placeholderColor(): Color =
        UIManager.getColor("TextComponent.placeholderForeground")
            ?: UIManager.getColor("TextField.placeholderForeground")
            ?: UIManager.getColor("textInactiveText")
            ?: FALLBACK

    private companion object {
        val FALLBACK = Color(0x8C, 0x8C, 0x8C)
    }
}
