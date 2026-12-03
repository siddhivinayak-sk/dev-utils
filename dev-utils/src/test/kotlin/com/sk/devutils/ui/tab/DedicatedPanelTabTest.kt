package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DedicatedPanelTabTest {

    private class PanelUtility(id: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id,
            category = UtilityCategory.DATA,
            summary = id,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class ClosablePanel : JPanel(), AutoCloseable {
        var closed = false

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `dedicated panel replaces the editors, disables run and is closed with the tab`() {
        val panel = ClosablePanel()
        val factory = UtilityPanelFactory { id -> panel.takeIf { id == "dedicated" } }
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tabFor(PanelUtility("dedicated")), executor, panels = factory)
                assertTrue(SwingUtilities.isDescendingFrom(panel, view))
                assertFalse(SwingUtilities.isDescendingFrom(view.inputEditor, view))
                assertFalse(view.acceptsInput)
                assertFalse(view.run())
                assertFalse(view.loadExample())
                assertTrue(buttons(view).none { it.name == ToolbarSpec.RUN })
                assertTrue(buttons(view).any { it.name == ToolbarSpec.HELP })
                view.close()
                assertTrue(panel.closed)
            }
        }
    }

    @Test
    fun `utilities without a dedicated panel keep the generic layout`() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tabFor(PanelUtility("plain")), executor, panels = UtilityPanelFactory { null })
                assertTrue(SwingUtilities.isDescendingFrom(view.inputEditor, view))
                assertTrue(view.acceptsInput)
                assertTrue(buttons(view).any { it.name == ToolbarSpec.RUN })
                assertNull(UtilityPanelFactory.NONE.create("plain"))
                view.close()
            }
        }
    }

    private fun tabFor(utility: Utility): UtilityTab =
        UtilityTab(1, utility, utility.descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)

    private fun buttons(container: Container): List<JButton> =
        container.components.flatMap { child: Component ->
            when (child) {
                is JButton -> listOf(child)
                is Container -> buttons(child)
                else -> emptyList()
            }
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
