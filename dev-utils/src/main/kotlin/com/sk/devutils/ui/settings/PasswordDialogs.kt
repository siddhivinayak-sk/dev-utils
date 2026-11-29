package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.Color
import java.awt.Component
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.KeyboardFocusManager
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.UIManager

object PasswordDialogs {

    fun ask(parent: Component?, title: String, message: String?, problem: String?, labelKeys: List<String>): List<CharArray>? {
        val fields = labelKeys.map { key ->
            JPasswordField(FIELD_COLUMNS).apply { accessibleContext.accessibleName = Messages.text(key) }
        }
        val panel = JPanel(GridBagLayout())
        var row = 0
        message?.let { text ->
            panel.add(JLabel(wrapped(text)), span(row++))
        }
        problem?.let { text ->
            val label = JLabel(wrapped(text))
            label.foreground = UIManager.getColor(ERROR_COLOR_KEY) ?: FALLBACK_ERROR_COLOR
            label.accessibleContext.accessibleName = text
            panel.add(label, span(row++))
        }
        fields.forEachIndexed { index, field ->
            val label = JLabel(Messages.text(labelKeys[index]))
            label.labelFor = field
            panel.add(label, cell(0, row, 0.0))
            panel.add(field, cell(1, row, 1.0))
            row++
        }
        val pane = JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION)
        val dialog = DialogSupport.create(pane, owner(parent), title)
        dialog.accessibleContext.accessibleName = title
        dialog.addWindowFocusListener(object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent?) {
                fields.firstOrNull()?.requestFocusInWindow()
            }
        })
        try {
            dialog.isVisible = true
        } finally {
            dialog.dispose()
        }
        val accepted = pane.value == JOptionPane.OK_OPTION
        val values = if (accepted) fields.map { it.password } else null
        fields.forEach { it.text = "" }
        return values
    }

    fun inform(parent: Component?, title: String, message: String) {
        DialogSupport.message(owner(parent), message, title, JOptionPane.INFORMATION_MESSAGE)
    }

    fun owner(parent: Component?): Component? {
        val active = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        return if (active != null && active.isShowing) active else parent
    }

    private fun wrapped(text: String): String =
        "<html><body style='width: ${TEXT_WIDTH}px'>" +
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") +
            "</body></html>"

    private fun span(row: Int): GridBagConstraints =
        cell(0, row, 1.0).apply { gridwidth = 2 }

    private fun cell(column: Int, row: Int, weight: Double): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = column
            gridy = row
            weightx = weight
            anchor = GridBagConstraints.LINE_START
            fill = if (weight > 0) GridBagConstraints.HORIZONTAL else GridBagConstraints.NONE
            insets = Insets(GAP, GAP, GAP, GAP)
        }

    private const val FIELD_COLUMNS = 24
    private const val TEXT_WIDTH = 320
    private const val GAP = 4
    private const val ERROR_COLOR_KEY = "Component.error.focusedBorderColor"
    private val FALLBACK_ERROR_COLOR = Color(0xC0, 0x30, 0x30)
}
