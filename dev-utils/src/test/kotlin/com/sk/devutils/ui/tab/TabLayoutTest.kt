package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.compare.TextCompareTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import javax.swing.JComboBox
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TabLayoutTest {

    private class ReportUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "report",
            displayName = "Report",
            category = UtilityCategory.INSPECTION,
            summary = "report",
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice("mode", "A rather long option label", listOf("AN-EXTREMELY-LONG-CHOICE-VALUE-THAT-IS-WIDE"), "AN-EXTREMELY-LONG-CHOICE-VALUE-THAT-IS-WIDE")
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val text = String(request.input, request.charset)
            val verdict = if (text == "bad") Verdict.invalid("bad input") else null
            return UtilityResult(
                "{\"input\":\"$text\",\"items\":[1,2]}".toByteArray(),
                SyntaxStyle.NONE,
                mapOf("length" to text.length.toString()),
                emptyList(),
                PreviewModel.KeyValueTable(listOf("input" to text)),
                verdict = verdict
            )
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun outputTabIsShownByDefaultAndTheUsersChoiceIsKept() {
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab(ReportUtility(), "first"), executor)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                val tabs = resultTabs(view)
                assertEquals("Output", tabs.getTitleAt(tabs.selectedIndex))
                assertEquals(listOf("Output", "Preview", "Details", "History"), (0 until tabs.tabCount).map(tabs::getTitleAt))
                tabs.selectedIndex = tabs.indexOfTab("Preview")
                view.inputEditor.text = "second"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                val tabs = resultTabs(view)
                assertEquals("Preview", tabs.getTitleAt(tabs.selectedIndex))
                tabs.selectedIndex = tabs.indexOfTab("Output")
                view.inputEditor.text = "bad"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                val tabs = resultTabs(view)
                assertEquals("Details", tabs.getTitleAt(tabs.selectedIndex))
                view.inputEditor.text = "fine"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                val tabs = resultTabs(view)
                assertEquals("Output", tabs.getTitleAt(tabs.selectedIndex))
                view.close()
            }
        }
    }

    @Test
    fun structuredOutputCanBeFormattedFromTheOutputToolbar() {
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab(ReportUtility(), "x"), executor)
                assertFalse(view.outputEditor.formatAvailable)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.outputEditor.formatAvailable)
                assertTrue(view.outputEditor.formatStructured())
                assertEquals("{\n  \"input\": \"x\",\n  \"items\": [\n    1,\n    2\n  ]\n}", view.outputEditor.text)
                view.outputEditor.receive("plain words")
                assertFalse(view.outputEditor.formatAvailable)
                view.close()
            }
        }
    }

    @Test
    fun optionalSchemaEditorIsHiddenUntilToggledOrFilled() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab(JsonFormatterTool(), "{}"), executor)
                val toggle = assertNotNull(view.secondaryToggle)
                assertEquals("JSON Schema", toggle.text)
                assertFalse(toggle.isSelected)
                assertFalse(view.secondaryInputVisible)
                assertFalse(isInside(assertNotNull(view.secondaryInputPanel), view))
                toggle.doClick()
                assertTrue(view.secondaryInputVisible)
                assertTrue(isInside(assertNotNull(view.secondaryInputPanel), view))
                assertTrue(isInside(assertNotNull(view.primaryInputPanel), view))
                toggle.doClick()
                assertFalse(view.secondaryInputVisible)
                assertTrue(isInside(assertNotNull(view.primaryInputPanel), view))
                view.close()

                val restored = UtilityTab(2, JsonFormatterTool(), "J", "{}", emptyMap(), "UTF-8", LineEnding.LF).apply {
                    secondaryText = "{\"type\":\"object\"}"
                }
                val filled = UtilityTabView(restored, executor)
                assertTrue(filled.secondaryInputVisible)
                assertTrue(assertNotNull(filled.secondaryToggle).isSelected)
                filled.close()

                val compare = UtilityTabView(tab(TextCompareTool(), "left"), executor)
                assertNull(compare.secondaryToggle)
                assertTrue(compare.secondaryInputVisible)
                assertTrue(isInside(assertNotNull(compare.secondaryInputPanel), compare))
                compare.close()
            }
        }
    }

    @Test
    fun optionsPanelShrinksFieldsInsteadOfScrollingSideways() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab(ReportUtility(), "x"), executor)
                val panel = assertNotNull(view.optionsPanel)
                val form = view.optionForm
                val scroll = assertNotNull(ancestor<JScrollPane>(form))
                assertEquals(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER, scroll.horizontalScrollBarPolicy)
                assertTrue(form.scrollableTracksViewportWidth)
                val combo = descendants(form).filterIsInstance<JComboBox<*>>().single()
                val label = assertNotNull(form.labelFor("mode"))
                assertTrue(panel.minimumSize.width < combo.preferredSize.width + label.preferredSize.width, "${panel.minimumSize}")
                assertTrue(panel.minimumSize.width >= label.preferredSize.width + OptionForm.MIN_FIELD_WIDTH)
                val split = assertNotNull(ancestor<JSplitPane>(panel))
                assertTrue(split.rightComponent.minimumSize.width <= 400, "${split.rightComponent.minimumSize}")
                form.setSize(Dimension(panel.minimumSize.width, form.preferredSize.height))
                form.doLayout()
                assertTrue(combo.width >= OptionForm.MIN_FIELD_WIDTH - 1, "combo width ${combo.width}")
                assertTrue(combo.x + combo.width <= form.width, "combo ends at ${combo.x + combo.width} of ${form.width}")
                assertEquals(label.preferredSize.width, label.width)
                view.close()
            }
        }
    }

    @Test
    fun editorFooterFitsNarrowWidthsWithoutOverlap() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab(ReportUtility(), "x"), executor)
                val editor = view.inputEditor
                editor.setSize(260, 300)
                layoutTree(editor)
                val combos = descendants(editor).filterIsInstance<JComboBox<*>>()
                assertEquals(2, combos.size)
                val metrics = descendants(editor).filterIsInstance<javax.swing.JLabel>()
                    .first { it.text.orEmpty().startsWith("Chars:") }
                val metricsEnd = SwingUtilities.convertPoint(metrics.parent, metrics.x + metrics.width, 0, editor).x
                val comboStart = combos.minOf { SwingUtilities.convertPoint(it.parent, it.x, 0, editor).x }
                assertTrue(metricsEnd <= comboStart, "metrics end $metricsEnd overlaps combos at $comboStart")
                assertTrue(metrics.toolTipText.orEmpty().contains("Detected:"))
                view.close()
            }
        }
    }

    private fun tab(utility: Utility, input: String) =
        UtilityTab(1, utility, utility.descriptor.displayName, input, emptyMap(), "UTF-8", LineEnding.LF)

    private fun resultTabs(view: UtilityTabView): JTabbedPane =
        descendants(view).filterIsInstance<JTabbedPane>().first { pane -> (0 until pane.tabCount).any { pane.getTitleAt(it) == "History" } }

    private fun isInside(component: Component, root: Component): Boolean = SwingUtilities.isDescendingFrom(component, root)

    private inline fun <reified T : Component> ancestor(component: Component): T? =
        SwingUtilities.getAncestorOfClass(T::class.java, component) as? T

    private fun descendants(root: Component): List<Component> =
        listOf(root) + ((root as? Container)?.components?.flatMap(::descendants) ?: emptyList())

    private fun layoutTree(component: Component) {
        component.doLayout()
        (component as? Container)?.components?.forEach(::layoutTree)
    }

    private fun awaitIdle(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            var done = false
            SwingUtilities.invokeAndWait { done = condition() }
            if (done) {
                SwingUtilities.invokeAndWait {}
                return
            }
            Thread.sleep(10)
        }
        throw AssertionError("condition not reached")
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
}
