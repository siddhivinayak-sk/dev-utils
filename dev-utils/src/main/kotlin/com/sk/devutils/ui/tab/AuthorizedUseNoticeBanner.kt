package com.sk.devutils.ui.tab

import com.formdev.flatlaf.util.UIScale
import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.UIManager

class AuthorizedUseNoticeBanner(private val onDismiss: () -> Unit) : JPanel(BorderLayout(GAP, 0)) {
    private val iconLabel = JLabel()
    private var styled = false

    val messageLabel = JLabel(Messages.text("security.notice.authorized"))
    val dismissButton = JButton(Messages.text("notice.dismiss"))

    init {
        val actions = JPanel(FlowLayout(FlowLayout.TRAILING, 0, 0)).apply {
            isOpaque = false
            add(dismissButton)
        }
        add(iconLabel, BorderLayout.WEST)
        add(messageLabel, BorderLayout.CENTER)
        add(actions, BorderLayout.EAST)
        dismissButton.toolTipText = Messages.text("security.notice.dismiss.tooltip")
        dismissButton.getAccessibleContext().accessibleDescription = dismissButton.toolTipText
        dismissButton.addActionListener { dismiss() }
        getAccessibleContext().accessibleName = Messages.text("security.notice.accessible")
        getAccessibleContext().accessibleDescription = messageLabel.text
        styled = true
        applyStyle()
    }

    fun dismiss() {
        if (!isVisible) return
        isVisible = false
        parent?.revalidate()
        parent?.repaint()
        onDismiss()
    }

    override fun updateUI() {
        super.updateUI()
        if (styled) applyStyle()
    }

    private fun applyStyle() {
        val accent = UIManager.getColor(ACCENT_COLOR_KEY) ?: ACCENT_FALLBACK
        val base = UIManager.getColor(PANEL_BACKGROUND_KEY) ?: Color.WHITE
        iconLabel.icon = UIManager.getIcon(INFO_ICON_KEY)?.let { ScaledIcon(it, UIScale.scale(ICON_SIZE)) }
        messageLabel.foreground = UIManager.getColor(LABEL_FOREGROUND_KEY)
        background = blend(base, accent)
        isOpaque = true
        val padding = UIScale.scale(PADDING)
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, UIScale.scale(ACCENT_WIDTH), 0, 0, accent),
            BorderFactory.createEmptyBorder(padding, padding, padding, padding)
        )
    }

    private class ScaledIcon(private val source: Icon, private val size: Int) : Icon {
        override fun getIconWidth(): Int = size

        override fun getIconHeight(): Int = size

        override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
            if (source.iconWidth <= 0 || source.iconHeight <= 0) return
            val scaled = graphics.create() as Graphics2D
            try {
                scaled.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                scaled.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                scaled.translate(x, y)
                scaled.scale(size.toDouble() / source.iconWidth, size.toDouble() / source.iconHeight)
                source.paintIcon(component, scaled, 0, 0)
            } finally {
                scaled.dispose()
            }
        }
    }

    private companion object {
        const val GAP = 8
        const val PADDING = 4
        const val ACCENT_WIDTH = 4
        const val ICON_SIZE = 16
        const val TINT = 0.12
        const val ACCENT_COLOR_KEY = "Actions.Blue"
        const val PANEL_BACKGROUND_KEY = "Panel.background"
        const val LABEL_FOREGROUND_KEY = "Label.foreground"
        const val INFO_ICON_KEY = "OptionPane.informationIcon"
        val ACCENT_FALLBACK = Color(0x38, 0x9F, 0xD6)

        fun blend(base: Color, accent: Color): Color {
            fun mix(from: Int, to: Int): Int = (from + (to - from) * TINT).toInt().coerceIn(0, 255)
            return Color(mix(base.red, accent.red), mix(base.green, accent.green), mix(base.blue, accent.blue))
        }
    }
}
