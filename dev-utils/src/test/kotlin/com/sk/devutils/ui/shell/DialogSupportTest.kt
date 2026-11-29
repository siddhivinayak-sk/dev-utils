package com.sk.devutils.ui.shell

import java.awt.Component
import java.awt.GraphicsEnvironment
import java.awt.Point
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JFrame
import javax.swing.JOptionPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach

class DialogSupportTest {

    @BeforeEach
    fun requireDisplay() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "DialogSupportTest needs a display")
    }

    private class ExposedChooser : AppFileChooser() {
        fun build(parent: Component?): JDialog = createDialog(parent)
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private fun escapeAction(dialog: JDialog) =
        assertNotNull(
            dialog.rootPane.actionMap.get(
                dialog.rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("ESCAPE"))
            )
        )

    private fun withOwner(block: (JFrame) -> Unit) = onEdt {
        val owner = JFrame("owner")
        try {
            owner.setBounds(OWNER_X, OWNER_Y, OWNER_WIDTH, OWNER_HEIGHT)
            owner.isVisible = true
            block(owner)
        } finally {
            owner.dispose()
        }
    }

    @Test
    fun `prepare sets the application icon, accessible name, default button and centers on the owner`() = withOwner { owner ->
        val dialog = JDialog(owner, "Sample")
        val button = JButton("OK")
        dialog.contentPane.add(button)
        dialog.setSize(DIALOG_WIDTH, DIALOG_HEIGHT)
        DialogSupport.prepare(dialog, owner, button)
        assertTrue(dialog.iconImages.isNotEmpty())
        assertEquals("Sample", dialog.accessibleContext.accessibleName)
        assertSame(button, dialog.rootPane.defaultButton)
        val center = Point(dialog.x + dialog.width / 2, dialog.y + dialog.height / 2)
        assertTrue(owner.bounds.contains(center), "dialog center $center is outside ${owner.bounds}")
        dialog.dispose()
    }

    @Test
    fun `Escape closes a dialog through its window closing path`() = withOwner { owner ->
        val dialog = JDialog(owner, "Closable")
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.pack()
        DialogSupport.prepare(dialog, owner)
        assertTrue(dialog.isDisplayable)
        escapeAction(dialog).actionPerformed(null)
        assertFalse(dialog.isDisplayable)
    }

    @Test
    fun `prepare keeps an Escape binding that the dialog already has`() = withOwner { owner ->
        val dialog = JDialog(owner, "Custom")
        val stroke = KeyStroke.getKeyStroke("ESCAPE")
        dialog.rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(stroke, "custom")
        DialogSupport.prepare(dialog, owner)
        assertEquals("custom", dialog.rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(stroke))
        dialog.dispose()
    }

    @Test
    fun `option pane dialogs are owned by the window and carry the icon and Escape binding`() = withOwner { owner ->
        val pane = JOptionPane("Message", JOptionPane.INFORMATION_MESSAGE)
        val dialog = DialogSupport.create(pane, owner.contentPane, "Title")
        assertSame(owner, dialog.owner)
        assertTrue(dialog.iconImages.isNotEmpty())
        assertEquals("Title", dialog.accessibleContext.accessibleName)
        escapeAction(dialog)
        dialog.dispose()
    }

    @Test
    fun `file chooser dialogs are prepared`() = withOwner { owner ->
        val dialog = ExposedChooser().build(owner)
        assertSame(owner, dialog.owner)
        assertTrue(dialog.iconImages.isNotEmpty())
        escapeAction(dialog)
        dialog.dispose()
    }

    @Test
    fun `windowOf resolves windows, components and null`() = withOwner { owner ->
        assertSame(owner, DialogSupport.windowOf(owner))
        assertSame(owner, DialogSupport.windowOf(owner.contentPane))
        assertEquals(null, DialogSupport.windowOf(null))
    }

    private companion object {
        const val OWNER_X = 120
        const val OWNER_Y = 120
        const val OWNER_WIDTH = 480
        const val OWNER_HEIGHT = 320
        const val DIALOG_WIDTH = 200
        const val DIALOG_HEIGHT = 100
    }
}
