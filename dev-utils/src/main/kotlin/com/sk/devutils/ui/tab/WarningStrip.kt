package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.RenderingHints
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.UIManager

class WarningStrip(private val collapsedLimit: Int = DEFAULT_COLLAPSED_LIMIT) : JPanel(BorderLayout()) {
    val title = JLabel()
    val toggle = JButton()
    private val list = JPanel()
    private val toggleRow = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0))

    var warnings: List<String> = emptyList()
        private set

    var expanded: Boolean = false
        private set

    private var styled = false

    val shownCount: Int
        get() = list.componentCount

    val hiddenCount: Int
        get() = (warnings.size - shownCount).coerceAtLeast(0)

    init {
        isVisible = false
        require(collapsedLimit > 0) { "The collapsed limit must be positive" }
        title.font = title.font.deriveFont(Font.BOLD)
        title.iconTextGap = GAP
        list.layout = BoxLayout(list, BoxLayout.Y_AXIS)
        list.isOpaque = false
        toggleRow.isOpaque = false
        toggle.accessibleContext.accessibleName = Messages.text("warnings.toggle.accessible")
        toggle.isBorderPainted = false
        toggle.isContentAreaFilled = false
        toggle.isFocusPainted = false
        toggle.margin = Insets(0, 0, 0, 0)
        toggle.addActionListener { setExpanded(!expanded) }
        toggleRow.add(toggle)
        add(title, BorderLayout.NORTH)
        add(list, BorderLayout.CENTER)
        add(toggleRow, BorderLayout.SOUTH)
    }

    fun showWarnings(values: List<String>) {
        warnings = values.toList()
        expanded = false
        rebuild()
    }

    fun setExpanded(value: Boolean) {
        if (warnings.size <= collapsedLimit) return
        expanded = value
        rebuild()
    }

    override fun updateUI() {
        super.updateUI()
        if (styled) applyStyle()
    }

    private fun rebuild() {
        list.removeAll()
        if (warnings.isEmpty()) {
            title.text = ""
            title.icon = null
            toggleRow.isVisible = false
            getAccessibleContext().accessibleName = null
            isVisible = false
        } else {
            val shown = if (expanded) warnings else warnings.take(collapsedLimit)
            shown.forEach { list.add(lineOf(it)) }
            title.text = Messages.text("warnings.title", warnings.size)
            val name = Messages.text("warnings.accessible", warnings.size)
            getAccessibleContext().accessibleName = name
            title.getAccessibleContext().accessibleName = name
            val hidden = warnings.size - shown.size
            toggleRow.isVisible = warnings.size > collapsedLimit
            toggle.text = if (expanded) Messages.text("warnings.showFewer") else Messages.text("warnings.showMore", hidden)
            toggle.getAccessibleContext().accessibleName = if (expanded) {
                Messages.text("warnings.showFewer.accessible")
            } else {
                Messages.text("warnings.showMore.accessible", hidden)
            }
            applyStyle()
            isVisible = true
        }
        revalidate()
        repaint()
    }

    private fun lineOf(text: String): JTextArea {
        val area = JTextArea(text)
        area.isEditable = false
        area.isFocusable = false
        area.isOpaque = false
        area.lineWrap = true
        area.wrapStyleWord = true
        area.border = BorderFactory.createEmptyBorder(LINE_GAP, ICON_INDENT, 0, 0)
        area.getAccessibleContext().accessibleName = Messages.text("warnings.item.accessible", text)
        return area
    }

    private fun applyStyle() {
        styled = true
        val accent = accentColor()
        val base = UIManager.getColor(PANEL_BACKGROUND_KEY) ?: Color.WHITE
        title.icon = WarningIcon(accent)
        title.foreground = accent
        toggle.foreground = accent
        background = blend(base, accent, TINT)
        isOpaque = true
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, ACCENT_WIDTH, 0, 0, accent),
            BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        )
    }

    private class WarningIcon(private val accent: Color) : Icon {
        override fun getIconWidth(): Int = ICON_SIZE

        override fun getIconHeight(): Int = ICON_SIZE

        override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
            val g = graphics.create() as Graphics2D
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = accent
                g.fillPolygon(
                    intArrayOf(x + ICON_SIZE / 2, x + ICON_SIZE - 1, x + 1),
                    intArrayOf(y + 1, y + ICON_SIZE - 2, y + ICON_SIZE - 2),
                    3
                )
                g.color = Color.WHITE
                g.stroke = BasicStroke(STROKE_WIDTH, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawLine(x + ICON_SIZE / 2, y + 6, x + ICON_SIZE / 2, y + 10)
                g.drawLine(x + ICON_SIZE / 2, y + 12, x + ICON_SIZE / 2, y + 12)
            } finally {
                g.dispose()
            }
        }
    }

    companion object {
        const val DEFAULT_COLLAPSED_LIMIT = 3
        private const val GAP = 6
        private const val PADDING = 6
        private const val ACCENT_WIDTH = 4
        private const val LINE_GAP = 2
        private const val ICON_INDENT = 22
        private const val ICON_SIZE = 16
        private const val STROKE_WIDTH = 1.6f
        private const val TINT = 0.16
        private const val AMBER_KEY = "Actions.Yellow"
        private const val PANEL_BACKGROUND_KEY = "Panel.background"
        private val AMBER_FALLBACK = Color(0xC7, 0x7C, 0x0E)

        fun accentColor(): Color = UIManager.getColor(AMBER_KEY) ?: AMBER_FALLBACK

        private fun blend(base: Color, accent: Color, ratio: Double): Color {
            fun mix(from: Int, to: Int): Int = (from + (to - from) * ratio).toInt().coerceIn(0, 255)
            return Color(mix(base.red, accent.red), mix(base.green, accent.green), mix(base.blue, accent.blue))
        }
    }
}
