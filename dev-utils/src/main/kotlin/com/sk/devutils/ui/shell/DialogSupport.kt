package com.sk.devutils.ui.shell

import java.awt.Component
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

object DialogSupport {
    const val ESCAPE_KEY = "dev-utils.dialog.escape"

    private val icons: List<Image> by lazy { AppIcons.windowImages() }

    fun prepare(dialog: JDialog, owner: Window?, defaultButton: JButton? = null) {
        if (icons.isNotEmpty()) dialog.iconImages = icons
        bindEscape(dialog)
        if (defaultButton != null) dialog.rootPane.defaultButton = defaultButton
        if (dialog.accessibleContext.accessibleName.isNullOrBlank()) {
            dialog.accessibleContext.accessibleName = dialog.title.orEmpty()
        }
        dialog.setLocationRelativeTo(owner)
    }

    fun windowOf(parent: Component?): Window? =
        when (parent) {
            null -> null
            is Window -> parent
            else -> SwingUtilities.getWindowAncestor(parent)
        }

    fun create(pane: JOptionPane, parent: Component?, title: String): JDialog {
        val dialog = pane.createDialog(parent, title)
        prepare(dialog, windowOf(parent))
        return dialog
    }

    fun message(parent: Component?, message: Any, title: String, messageType: Int = JOptionPane.INFORMATION_MESSAGE) {
        val pane = JOptionPane(message, messageType, JOptionPane.DEFAULT_OPTION)
        display(pane, parent, title)
    }

    fun confirm(
        parent: Component?,
        message: Any,
        title: String,
        optionType: Int = JOptionPane.YES_NO_OPTION,
        messageType: Int = JOptionPane.QUESTION_MESSAGE
    ): Int {
        val pane = JOptionPane(message, messageType, optionType)
        display(pane, parent, title)
        return pane.value as? Int ?: JOptionPane.CLOSED_OPTION
    }

    fun input(
        parent: Component?,
        message: Any,
        title: String,
        initialValue: String? = null,
        messageType: Int = JOptionPane.QUESTION_MESSAGE,
        choices: Array<String>? = null
    ): String? {
        val pane = JOptionPane(message, messageType, JOptionPane.OK_CANCEL_OPTION)
        pane.wantsInput = true
        if (choices != null) pane.selectionValues = choices
        if (initialValue != null) pane.initialSelectionValue = initialValue
        display(pane, parent, title)
        if (pane.value != JOptionPane.OK_OPTION) return null
        return pane.inputValue as? String
    }

    fun display(pane: JOptionPane, parent: Component?, title: String) {
        if (GraphicsEnvironment.isHeadless()) throw java.awt.HeadlessException()
        val dialog = create(pane, parent, title)
        dialog.isVisible = true
        dialog.dispose()
    }

    private fun bindEscape(dialog: JDialog) {
        val root = dialog.rootPane
        val stroke = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        val inputs = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
        if (inputs.get(stroke) != null) return
        inputs.put(stroke, ESCAPE_KEY)
        root.actionMap.put(
            ESCAPE_KEY,
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent?) {
                    dialog.dispatchEvent(WindowEvent(dialog, WindowEvent.WINDOW_CLOSING))
                }
            }
        )
    }
}

open class AppFileChooser(directory: java.io.File? = null) : javax.swing.JFileChooser(directory) {
    override fun createDialog(parent: Component?): JDialog {
        val dialog = super.createDialog(parent)
        DialogSupport.prepare(dialog, DialogSupport.windowOf(parent))
        return dialog
    }
}
