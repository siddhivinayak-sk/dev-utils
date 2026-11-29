package com.sk.devutils.ui.diff

import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JComponent
import javax.swing.UIManager

internal class DiffLineGutter(private val area: DiffTextArea) : JComponent() {
    private var labels: List<String> = emptyList()
    private var widestLabel: String = ""

    init {
        isOpaque = true
        area.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                revalidate()
                repaint()
            }
        })
    }

    fun showLabels(values: List<String>) {
        labels = values
        widestLabel = values.maxByOrNull { it.length }.orEmpty()
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val metrics = getFontMetrics(area.font)
        return Dimension(metrics.stringWidth(widestLabel) + 2 * HORIZONTAL_PADDING, area.preferredSize.height)
    }

    override fun paintComponent(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            val clip = canvas.clipBounds ?: Rectangle(0, 0, width, height)
            canvas.color = UIManager.getColor("Panel.background") ?: background ?: Color.LIGHT_GRAY
            canvas.fillRect(clip.x, clip.y, clip.width, clip.height)
            desktopHints()?.let(canvas::addRenderingHints)
            canvas.font = area.font
            canvas.color = UIManager.getColor("Label.disabledForeground") ?: Color.GRAY
            val metrics = canvas.fontMetrics
            for (row in area.visibleRows(clip)) {
                val label = labels.getOrNull(row) ?: continue
                val bounds = area.rowRectangle(row) ?: continue
                val baseline = bounds.y + metrics.ascent
                canvas.drawString(label, width - HORIZONTAL_PADDING - metrics.stringWidth(label), baseline)
            }
        } finally {
            canvas.dispose()
        }
    }

    private fun desktopHints(): Map<RenderingHints.Key, Any>? {
        val hints = Toolkit.getDefaultToolkit().getDesktopProperty(DESKTOP_HINTS_PROPERTY) as? Map<*, *> ?: return null
        return hints.entries
            .mapNotNull { entry -> (entry.key as? RenderingHints.Key)?.let { key -> entry.value?.let { key to it } } }
            .toMap()
    }

    private companion object {
        const val HORIZONTAL_PADDING = 6
        const val DESKTOP_HINTS_PROPERTY = "awt.font.desktophints"
    }
}
