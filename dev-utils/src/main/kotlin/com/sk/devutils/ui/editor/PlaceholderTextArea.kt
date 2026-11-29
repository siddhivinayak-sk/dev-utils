package com.sk.devutils.ui.editor

import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.UIManager
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea

class PlaceholderTextArea(rows: Int, columns: Int) : RSyntaxTextArea(rows, columns) {

    var placeholder: String? = null
        set(value) {
            field = value?.takeIf { it.isNotBlank() }
            getAccessibleContext().accessibleDescription = field
            repaint()
        }

    val showingPlaceholder: Boolean
        get() = placeholder != null && document.length == 0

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
