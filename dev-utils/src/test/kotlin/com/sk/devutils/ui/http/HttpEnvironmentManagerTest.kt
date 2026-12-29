package com.sk.devutils.ui.http

import java.awt.Component
import java.awt.Container
import java.awt.Window
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

class HttpEnvironmentManagerTest {
    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

    @Test
    fun managerCreatesEditsRenamesAndDeletesEnvironments() {
        assumeTrue(System.getProperty("devutils.uiTests") == "true")
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            val panel = HttpClientPanel()
            val manage = components(panel).filterIsInstance<JButton>().single { it.name == "http.env.manage" }
            assertTrue(manage.text.isNotBlank())
            SwingUtilities.invokeLater {
                val dialog = Window.getWindows().filterIsInstance<JDialog>().single { it.isShowing && it.title == manage.text }
                fun press(key: String) = components(dialog).filterIsInstance<JButton>().single { it.name == key }.doClick(0)
                fun answer(work: (JOptionPane) -> Unit) {
                    SwingUtilities.invokeLater {
                        try {
                            val child = Window.getWindows().filterIsInstance<JDialog>().single { it.isShowing && it !== dialog }
                            work(components(child).filterIsInstance<JOptionPane>().single())
                        } catch (error: Throwable) {
                            failure = error
                            Window.getWindows().filterIsInstance<JDialog>().filter { it.isShowing && it !== dialog }.forEach { it.dispose() }
                        }
                    }
                }
                try {
                    answer { it.inputValue = "Local"; it.value = JOptionPane.OK_OPTION }
                    press("http.env.new")
                    failure?.let { throw it }
                    assertEquals("Local", panel.session.environments.activeName)
                    answer {
                        components(it).filterIsInstance<JTextArea>().single().text = "base=https://example.test\nsecret:token=value"
                        it.value = JOptionPane.OK_OPTION
                    }
                    press("http.env.edit")
                    failure?.let { throw it }
                    assertEquals("https://example.test", panel.session.environments.activeValues()["base"])
                    assertTrue(panel.session.environments.active!!.variables.single { it.name == "token" }.secret)
                    answer { it.inputValue = "Development"; it.value = JOptionPane.OK_OPTION }
                    press("http.env.rename")
                    failure?.let { throw it }
                    assertEquals("Development", panel.session.environments.activeName)
                    assertEquals("value", panel.session.environments.activeValues()["token"])
                    answer { it.value = JOptionPane.YES_OPTION }
                    press("http.env.delete")
                    failure?.let { throw it }
                    assertTrue(panel.session.environments.environments.isEmpty())
                    assertNull(panel.session.environments.activeName)
                } catch (error: Throwable) {
                    failure = error
                } finally {
                    dialog.dispose()
                }
            }
            try {
                manage.doClick(0)
            } finally {
                panel.close()
            }
        }
        failure?.let { throw it }
    }
}
