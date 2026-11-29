package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.Verdict
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.UIManager

class VerdictBanner : JPanel(BorderLayout()) {
    val label = JLabel()

    var verdict: Verdict? = null
        private set

    val text: String
        get() = label.text.orEmpty()

    init {
        isVisible = false
        label.font = label.font.deriveFont(Font.BOLD)
        label.iconTextGap = GAP
        add(label, BorderLayout.CENTER)
    }

    fun showVerdict(verdict: Verdict?) {
        this.verdict = verdict
        if (verdict == null) {
            label.text = ""
            label.icon = null
            getAccessibleContext().accessibleName = null
            label.getAccessibleContext().accessibleName = null
            isVisible = false
        } else {
            label.text = textOf(verdict)
            val name = Messages.text("verdict.accessible", label.text)
            getAccessibleContext().accessibleName = name
            label.getAccessibleContext().accessibleName = name
            applyStyle(verdict.valid)
            isVisible = true
        }
        revalidate()
        repaint()
    }

    override fun updateUI() {
        super.updateUI()
        verdict?.let { applyStyle(it.valid) }
    }

    private fun applyStyle(valid: Boolean) {
        val accent = accentOf(valid)
        val base = UIManager.getColor(PANEL_BACKGROUND_KEY) ?: Color.WHITE
        label.icon = VerdictIcon(valid, accent)
        label.foreground = accent
        background = blend(base, accent, TINT)
        isOpaque = true
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, ACCENT_WIDTH, 0, 0, accent),
            BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        )
    }

    private class VerdictIcon(private val valid: Boolean, private val accent: Color) : Icon {
        override fun getIconWidth(): Int = ICON_SIZE

        override fun getIconHeight(): Int = ICON_SIZE

        override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
            val g = graphics.create() as Graphics2D
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = accent
                g.fillOval(x, y, ICON_SIZE, ICON_SIZE)
                g.color = Color.WHITE
                g.stroke = BasicStroke(STROKE_WIDTH, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                if (valid) {
                    g.drawPolyline(intArrayOf(x + 4, x + 7, x + 12), intArrayOf(y + 8, y + 11, y + 5), 3)
                } else {
                    g.drawLine(x + 5, y + 5, x + 11, y + 11)
                    g.drawLine(x + 11, y + 5, x + 5, y + 11)
                }
            } finally {
                g.dispose()
            }
        }
    }

    companion object {
        private const val GAP = 6
        private const val PADDING = 6
        private const val ACCENT_WIDTH = 4
        private const val ICON_SIZE = 16
        private const val STROKE_WIDTH = 2f
        private const val TINT = 0.18
        private const val VALID_COLOR_KEY = "Actions.Green"
        private const val INVALID_COLOR_KEY = "Actions.Red"
        private const val PANEL_BACKGROUND_KEY = "Panel.background"
        private val VALID_FALLBACK = Color(0x38, 0x8E, 0x3C)
        private val INVALID_FALLBACK = Color(0xC7, 0x22, 0x2A)

        fun textOf(verdict: Verdict): String = when {
            verdict.valid -> Messages.text("verdict.valid")
            verdict.reason.isNullOrBlank() -> Messages.text("verdict.invalid")
            else -> Messages.text("verdict.invalid.reason", verdict.reason)
        }

        fun accentOf(valid: Boolean): Color =
            if (valid) {
                UIManager.getColor(VALID_COLOR_KEY) ?: VALID_FALLBACK
            } else {
                UIManager.getColor(INVALID_COLOR_KEY) ?: INVALID_FALLBACK
            }

        private fun blend(base: Color, accent: Color, ratio: Double): Color {
            fun mix(from: Int, to: Int): Int = (from + (to - from) * ratio).toInt().coerceIn(0, 255)
            return Color(mix(base.red, accent.red), mix(base.green, accent.green), mix(base.blue, accent.blue))
        }
    }
}
