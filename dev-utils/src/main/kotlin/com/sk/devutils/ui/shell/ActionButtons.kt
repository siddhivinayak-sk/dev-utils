package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import java.awt.Insets
import javax.swing.AbstractButton
import javax.swing.Action
import javax.swing.JButton

object ActionButtons {
    fun <T : AbstractButton> configure(button: T, icon: String, primary: Boolean = false): T = button.apply {
        val label = accessibleContext.accessibleName?.takeIf(String::isNotBlank) ?: text.orEmpty()
        accessibleContext.accessibleName = label
        toolTipText = toolTipText?.takeIf(String::isNotBlank) ?: label
        this.icon = ActionIcons.icon(icon)
        action?.putValue(Action.SMALL_ICON, this.icon)
        hideActionText = !primary
        if (!primary) {
            text = ""
            margin = Insets(4, 4, 4, 4)
            putClientProperty("JButton.buttonType", "toolBarButton")
        }
        isFocusable = true
    }

    fun button(key: String, icon: String, primary: Boolean = false, action: () -> Unit): JButton =
        configure(JButton(Messages.text(key)).apply {
            name = key
            addActionListener { action() }
        }, icon, primary)
}
