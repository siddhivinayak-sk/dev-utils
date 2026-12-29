package com.sk.devutils.ui.text

import com.sk.devutils.util.text.TextActionGroup
import com.sk.devutils.util.text.TextSuiteSession
import com.sk.devutils.util.text.TextSuiteUtility
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextSuiteCaseTabsTest {
    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

    @Test
    fun `all case formats use the whole input and the selected tab can be applied`() {
        val catalog = TextSuiteUtility().catalog()
        lateinit var panel: TextSuitePanel
        lateinit var tabs: JTabbedPane
        SwingUtilities.invokeAndWait {
            panel = TextSuitePanel(TextSuiteSession(catalog))
            panel.setInput("hello world")
            val components = components(panel)
            val input = components.filterIsInstance<JTextArea>().single { it.accessibleContext.accessibleName == "Input text" }
            input.select(0, 5)
            tabs = components.filterIsInstance<JTabbedPane>().single()
            components.filterIsInstance<JButton>().single { it.text == "All case formats" }.doClick()
        }
        try {
            val deadline = System.nanoTime() + 10_000_000_000L
            var ready = false
            while (!ready && System.nanoTime() < deadline) {
                SwingUtilities.invokeAndWait { ready = tabs.tabCount == catalog.byGroup(TextActionGroup.CASE).size + 1 }
                if (!ready) Thread.sleep(10)
            }
            assertTrue(ready, "Case results did not complete")
            SwingUtilities.invokeAndWait {
                tabs.selectedIndex = tabs.indexOfTab("UPPERCASE")
                assertEquals("HELLO WORLD", panel.outputText)
                tabs.selectedIndex = tabs.indexOfTab("camelCase")
                assertEquals("helloWorld", panel.outputText)
                panel.applyOutput()
                assertEquals("helloWorld", panel.inputText)
                panel.undo()
                assertEquals("hello world", panel.inputText)
                panel.setInput("changed")
                val replace = components(panel).filterIsInstance<JButton>().single { it.accessibleContext.accessibleName == "Replace input with output" }
                assertFalse(replace.isEnabled)
            }
        } finally {
            SwingUtilities.invokeAndWait { panel.close() }
        }
    }
}
