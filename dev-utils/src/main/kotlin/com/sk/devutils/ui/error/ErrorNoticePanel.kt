package com.sk.devutils.ui.error

import com.sk.devutils.i18n.Messages
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.UIManager

class ErrorNoticePanel : JPanel(BorderLayout(GAP, GAP)) {
    private val iconLabel = JLabel()
    private val titleLabel = JLabel()
    private val bodyArea = JTextArea()
    private val dismissButton = JButton(Messages.text("notice.dismiss"))
    private val dismissListeners = mutableListOf<() -> Unit>()

    var notice: ErrorNotice? = null
        private set

    init {
        isVisible = false
        titleLabel.font = titleLabel.font.deriveFont(Font.BOLD)
        bodyArea.accessibleContext.accessibleName = Messages.text("notice.body.accessible")
        bodyArea.isEditable = false
        bodyArea.lineWrap = true
        bodyArea.wrapStyleWord = true
        bodyArea.isOpaque = false
        bodyArea.border = BorderFactory.createEmptyBorder()
        val textColumn = JPanel(BorderLayout(0, GAP)).apply {
            isOpaque = false
            add(titleLabel, BorderLayout.NORTH)
            add(bodyArea, BorderLayout.CENTER)
        }
        val actionColumn = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(dismissButton, BorderLayout.NORTH)
        }
        val iconColumn = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(iconLabel, BorderLayout.NORTH)
        }
        add(iconColumn, BorderLayout.WEST)
        add(textColumn, BorderLayout.CENTER)
        add(actionColumn, BorderLayout.EAST)
        dismissButton.addActionListener { dismiss() }
    }

    fun showNotice(notice: ErrorNotice) {
        this.notice = notice
        titleLabel.text = Messages.text(TITLE_KEY_PREFIX + notice.kind.name.lowercase(Locale.ROOT))
        bodyArea.text = bodyText(notice)
        bodyArea.caretPosition = 0
        bodyArea.accessibleContext.accessibleName = titleLabel.text
        applyStyle(notice.kind)
        isVisible = true
        revalidate()
        repaint()
    }

    fun dismiss() {
        if (notice == null) return
        notice = null
        bodyArea.text = ""
        isVisible = false
        revalidate()
        repaint()
        dismissListeners.toList().forEach { it() }
    }

    fun addDismissListener(listener: () -> Unit) {
        dismissListeners += listener
    }

    override fun updateUI() {
        super.updateUI()
        notice?.let { applyStyle(it.kind) }
    }

    private fun applyStyle(kind: FailureKind) {
        val integrity = kind == FailureKind.INTEGRITY
        val accent = if (integrity) {
            UIManager.getColor(INTEGRITY_COLOR_KEY) ?: INTEGRITY_FALLBACK
        } else {
            UIManager.getColor(WARNING_COLOR_KEY) ?: WARNING_FALLBACK
        }
        val base = UIManager.getColor(PANEL_BACKGROUND_KEY) ?: Color.WHITE
        iconLabel.icon = UIManager.getIcon(if (integrity) ERROR_ICON_KEY else WARNING_ICON_KEY)
        titleLabel.foreground = if (integrity) accent else UIManager.getColor(LABEL_FOREGROUND_KEY)
        background = blend(base, accent, if (integrity) INTEGRITY_TINT else WARNING_TINT)
        isOpaque = true
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, if (integrity) STRONG_ACCENT else ACCENT_WIDTH, 0, 0, accent),
            BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        )
    }

    companion object {
        private const val GAP = 6
        private const val PADDING = 8
        private const val ACCENT_WIDTH = 4
        private const val STRONG_ACCENT = 6
        private const val WARNING_TINT = 0.12
        private const val INTEGRITY_TINT = 0.22
        private const val TITLE_KEY_PREFIX = "notice.title."
        private const val INTEGRITY_COLOR_KEY = "Actions.Red"
        private const val WARNING_COLOR_KEY = "Actions.Yellow"
        private const val PANEL_BACKGROUND_KEY = "Panel.background"
        private const val LABEL_FOREGROUND_KEY = "Label.foreground"
        private const val ERROR_ICON_KEY = "OptionPane.errorIcon"
        private const val WARNING_ICON_KEY = "OptionPane.warningIcon"
        private val INTEGRITY_FALLBACK = Color(0xC7, 0x22, 0x2A)
        private val WARNING_FALLBACK = Color(0xD9, 0x9A, 0x00)

        fun bodyText(notice: ErrorNotice): String {
            val lines = mutableListOf(notice.message, notice.remediation)
            notice.position?.let {
                lines += Messages.text("notice.position", it.line.toString(), it.column.toString())
            }
            return lines.joinToString("\n")
        }

        private fun blend(base: Color, accent: Color, ratio: Double): Color {
            fun mix(from: Int, to: Int): Int = (from + (to - from) * ratio).toInt().coerceIn(0, 255)
            return Color(mix(base.red, accent.red), mix(base.green, accent.green), mix(base.blue, accent.blue))
        }
    }
}
