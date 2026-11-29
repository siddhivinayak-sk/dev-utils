package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.validate.YamlValidatorTool
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.AbstractButton
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UtilityTabHelpTest {

    private val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)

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

    private fun view(executor: UtilityExecutor, utility: com.sk.devutils.util.spi.Utility): UtilityTabView =
        UtilityTabView(UtilityTab(1, utility, "T", "", emptyMap(), "UTF-8", LineEnding.LF), executor, shortcuts = scheme)

    private fun helpButton(view: UtilityTabView): AbstractButton =
        view.toolBar.components.filterIsInstance<AbstractButton>().last()

    @Test
    fun everyTabEndsItsToolbarWithTheHelpButtonAndTooltip() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                listOf(JsonFormatterTool(), YamlValidatorTool(), Base64Tool()).forEach { utility ->
                    val view = view(executor, utility)
                    val button = helpButton(view)
                    assertEquals("help", button.name)
                    assertEquals("Help for ${utility.descriptor.displayName} (F1)", button.toolTipText)
                    assertNotNull(button.icon)
                    assertEquals("Help", button.accessibleContext.accessibleName)
                    assertEquals("help", (view.toolBar.components.last { it is AbstractButton } as AbstractButton).name)
                    view.close()
                }
            }
        }
    }

    @Test
    fun theButtonAndF1ToggleThePanelOnTheRight() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = view(executor, Base64Tool())
                assertFalse(view.helpVisible)
                helpButton(view).doClick()
                assertTrue(view.helpVisible)
                assertEquals("base64", view.helpPanel?.currentPageId)
                assertTrue(view.helpPanel?.html.orEmpty().contains("Encode"))
                helpButton(view).doClick()
                assertFalse(view.helpVisible)
                val f1 = KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0)
                val key = view.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(f1)
                assertNotNull(key)
                view.actionMap.get(key).actionPerformed(null)
                assertTrue(view.helpVisible)
                view.actionMap.get(key).actionPerformed(null)
                assertFalse(view.helpVisible)
                view.close()
            }
        }
    }

    @Test
    fun theOptionInfoIconOpensHelpAtTheOptionEntry() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = view(executor, Base64Tool())
                val icon = assertNotNull(view.optionForm.helpIconFor("variant"))
                assertTrue(icon.toolTipText.orEmpty().isNotBlank())
                icon.mouseListeners.forEach {
                    it.mouseClicked(MouseEvent(icon, MouseEvent.MOUSE_CLICKED, 0L, 0, 1, 1, 1, false))
                }
                assertTrue(view.helpVisible)
                assertEquals("base64", view.helpPanel?.currentPageId)
                assertEquals("variant", view.helpPanel?.currentAnchor)
                assertTrue(view.helpPanel?.html.orEmpty().contains("name=\"variant\""))
                view.close()
            }
        }
    }

    @Test
    fun theTryThisExampleLinkLoadsTheExampleIntoTheTab() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = view(executor, Base64Tool())
                view.showHelp()
                view.helpPanel?.handleLink("devutils:example/decode-text")
                assertEquals("SGVsbG8sIERldiBVdGlscyE=", view.inputEditor.text)
                assertEquals("DECODE", view.optionForm.state.values["mode"])
                view.close()
            }
        }
    }
}
