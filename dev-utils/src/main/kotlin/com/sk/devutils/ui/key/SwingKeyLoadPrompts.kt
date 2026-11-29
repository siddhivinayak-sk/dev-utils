package com.sk.devutils.ui.key

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.OptionFormBuilder
import java.awt.BorderLayout
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.SwingUtilities
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener

class SwingKeyLoadPrompts(private val parent: () -> Component? = ::activeWindow) : KeyLoadPrompts {

    override fun password(fileName: String, retry: Boolean): CharArray? = onEventThread {
        val field = JPasswordField(PASSWORD_COLUMNS)
        field.putClientProperty(FlatClientProperties.STYLE, OptionFormBuilder.REVEAL_STYLE)
        field.accessibleContext.accessibleName = Messages.text("option.key.password.accessible", fileName)
        val prompt = Messages.text(if (retry) "option.key.password.retry" else "option.key.password.prompt", fileName)
        val label = JLabel(prompt)
        label.labelFor = field
        val panel = JPanel(BorderLayout(0, GAP)).apply {
            add(label, BorderLayout.NORTH)
            add(field, BorderLayout.CENTER)
        }
        focusWhenShown(field)
        val choice = DialogSupport.confirm(
            parent(),
            panel,
            Messages.text("option.key.password.title"),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE
        )
        val password = if (choice == JOptionPane.OK_OPTION) field.password else null
        field.text = ""
        password
    }

    override fun alias(fileName: String, choices: List<String>): String? = onEventThread {
        val combo = JComboBox(choices.toTypedArray())
        combo.accessibleContext.accessibleName = Messages.text("option.key.alias.accessible")
        val label = JLabel(Messages.text("option.key.alias.prompt", fileName))
        label.labelFor = combo
        val panel = JPanel(BorderLayout(0, GAP)).apply {
            add(label, BorderLayout.NORTH)
            add(combo, BorderLayout.CENTER)
        }
        focusWhenShown(combo)
        val choice = DialogSupport.confirm(
            parent(),
            panel,
            Messages.text("option.key.alias.title"),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE
        )
        if (choice == JOptionPane.OK_OPTION) combo.selectedItem as? String else null
    }

    private fun focusWhenShown(component: JComponent) {
        component.addAncestorListener(object : AncestorListener {
            override fun ancestorAdded(event: AncestorEvent) {
                component.removeAncestorListener(this)
                SwingUtilities.invokeLater { component.requestFocusInWindow() }
            }

            override fun ancestorRemoved(event: AncestorEvent) = Unit

            override fun ancestorMoved(event: AncestorEvent) = Unit
        })
    }

    private fun <T> onEventThread(block: () -> T?): T? {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val answer = AtomicReference<T?>()
        return try {
            SwingUtilities.invokeAndWait { answer.set(block()) }
            answer.get()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (failure: InvocationTargetException) {
            null
        }
    }

    private companion object {
        const val PASSWORD_COLUMNS = 24
        const val GAP = 6

        fun activeWindow(): Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    }
}
