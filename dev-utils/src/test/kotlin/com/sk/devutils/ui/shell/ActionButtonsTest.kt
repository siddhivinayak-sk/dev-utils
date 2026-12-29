package com.sk.devutils.ui.shell

import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JMenuItem
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ActionButtonsTest {
    @Test
    fun `icon toolbar controls preserve labelled menu actions and disabled state`() {
        SwingUtilities.invokeAndWait {
            var copies = 0
            val action = object : AbstractAction("Copy output") {
                override fun actionPerformed(e: ActionEvent) { copies++ }
            }.apply {
                putValue(Action.SHORT_DESCRIPTION, "Copy all output to the clipboard")
                isEnabled = false
            }
            val button = ActionButtons.configure(JButton(action), ActionIcons.COPY)
            val menu = JMenuItem(action)
            assertEquals("", button.text)
            assertFalse(button.isEnabled)
            assertEquals("Copy output", button.accessibleContext.accessibleName)
            assertEquals("Copy all output to the clipboard", button.toolTipText)
            assertEquals("Copy output", menu.text)
            assertSame(menu.icon, button.icon)
            action.isEnabled = true
            button.doClick()
            menu.doClick()
            assertEquals(2, copies)
            assertTrue(button.isFocusable)
            assertSame(ActionIcons.copy(), button.icon)
        }
    }
}
