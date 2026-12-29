package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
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
import java.awt.Container
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DetailsAndWarningsTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    private class NoisyUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "noisy",
            displayName = "Noisy",
            category = UtilityCategory.ENCODING,
            summary = "noisy",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val count = String(request.input, request.charset).toIntOrNull() ?: 0
            val details = linkedMapOf("originalSize" to "35021", "verified" to "true", "mystery" to "x")
            return UtilityResult(request.input, SyntaxStyle.NONE, details, List(count) { "Problem ${it + 1}" }, null)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun detailsPanelCopiesTextAndJsonAndReportsIt() {
        val copied = mutableListOf<String>()
        val messages = mutableListOf<String>()
        onEdt {
            val panel = DetailsPanel(
                "base64",
                linkedMapOf("variant" to "STANDARD", "decodedBytes" to "17", "verified" to "true"),
                copied::add,
                messages::add
            )
            assertEquals("", panel.textButton.text)
            assertEquals("", panel.jsonButton.text)
            assertEquals("Copy the details as JSON", panel.jsonButton.accessibleContext.accessibleName)
            assertEquals("Copy the details as text", panel.textButton.accessibleContext.accessibleName)
            assertEquals(3, panel.table.rowCount)
            assertEquals("Variant", panel.table.getValueAt(0, 0))
            assertEquals("17 B (17 bytes)", panel.table.getValueAt(1, 1))
            assertEquals("Yes", panel.table.getValueAt(2, 1))
            panel.textButton.doClick(0)
            panel.jsonButton.doClick(0)
            panel.copyRow(1)
            assertEquals("Variant: STANDARD\nDecoded size: 17 B (17 bytes)\nVerified: Yes", copied[0])
            assertEquals(
                "{\n  \"variant\" : \"STANDARD\",\n  \"decodedBytes\" : \"17\",\n  \"verified\" : \"true\"\n}",
                copied[1]
            )
            assertEquals("17 B (17 bytes)", copied[2])
            assertEquals(
                listOf("Copied the details as text", "Copied the details as JSON", "Copied the value of Decoded size"),
                messages
            )
        }
    }

    @Test
    fun warningStripIsHiddenWhenEmptyAndCollapsesLongLists() {
        onEdt {
            val strip = WarningStrip(collapsedLimit = 2)
            assertFalse(strip.isVisible)
            strip.showWarnings(listOf("one"))
            assertTrue(strip.isVisible)
            assertEquals("1 warning", strip.title.text)
            assertEquals(1, strip.shownCount)
            assertFalse(strip.toggle.parent.isVisible)
            assertEquals("Warnings: 1", strip.accessibleContext.accessibleName)
            strip.showWarnings(listOf("one", "two", "three", "four", "five"))
            assertEquals("5 warnings", strip.title.text)
            assertEquals(2, strip.shownCount)
            assertEquals(3, strip.hiddenCount)
            assertEquals("and 3 more", strip.toggle.text)
            assertEquals("Show 3 more warnings", strip.toggle.accessibleContext.accessibleName)
            strip.toggle.doClick(0)
            assertTrue(strip.expanded)
            assertEquals(5, strip.shownCount)
            assertEquals("Show fewer", strip.toggle.text)
            strip.toggle.doClick(0)
            assertFalse(strip.expanded)
            assertEquals(2, strip.shownCount)
            strip.showWarnings(emptyList())
            assertFalse(strip.isVisible)
            assertEquals(0, strip.shownCount)
        }
    }

    @Test
    fun tabShowsWarningsAboveTheOutputClearsThemOnRunAndRestoresThemOnReopen() {
        val tab = UtilityTab(7, NoisyUtility(), "Noisy", "4", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.warningStrip.isVisible)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.warningStrip.isVisible)
                assertEquals(listOf("Problem 1", "Problem 2", "Problem 3", "Problem 4"), view.warningStrip.warnings)
                assertEquals(3, view.warningStrip.shownCount)
                val panel = assertNotNull(findDetailsPanel(view))
                assertEquals("Original size", panel.rows[0].label)
                assertEquals("34.2 KB (35,021 bytes)", panel.rows[0].value)
                assertEquals("Yes", panel.rows[1].value)
                assertEquals("Mystery", panel.rows[2].label)
                view.close()
                val reopened = UtilityTabView(tab, executor)
                assertTrue(reopened.warningStrip.isVisible)
                assertEquals(4, reopened.warningStrip.warnings.size)
                reopened.inputEditor.text = "0"
                assertTrue(reopened.run())
                view = reopened
            }
            awaitIdle { !view.running }
            onEdt {
                assertFalse(view.warningStrip.isVisible)
                assertTrue(view.warningStrip.warnings.isEmpty())
                view.close()
            }
        }
    }

    @Test
    fun realUtilitiesShowLabeledDetailsInTheirTabs() {
        val utilities = UtilityCatalogAssembly(operations, engine).assemble().all().associateBy { it.descriptor.id }
        UtilityExecutor(workerCount = 2).use { executor ->
            for (id in listOf("base64", "jwt")) {
                val utility = assertNotNull(utilities[id])
                val tab = UtilityTab(1, utility, utility.descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)
                tab.autoRun = false
                lateinit var view: UtilityTabView
                onEdt {
                    view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 5))
                    assertTrue(view.loadExample())
                    assertTrue(view.run())
                }
                awaitIdle { !view.running }
                onEdt {
                    val panel = assertNotNull(findDetailsPanel(view), id)
                    assertTrue(panel.rows.isNotEmpty(), id)
                    panel.rows.forEach { row ->
                        assertNotNull(DetailFormatter.labelOrNull(id, row.key), row.key)
                    }
                    if (id == "base64") assertEquals("Variant", panel.rows.first { it.key == "variant" }.label)
                    if (id == "jwt") {
                        assertEquals("Mode", panel.rows.first { it.key == "mode" }.label)
                        assertEquals("No", panel.rows.first { it.key == "expired" }.value)
                    }
                    assertTrue(panel.jsonContent().startsWith("{\n  \""), id)
                    view.close()
                }
            }
        }
    }

    private fun findDetailsPanel(container: Container): DetailsPanel? {
        for (child in container.components) {
            if (child is DetailsPanel) return child
            if (child is Container) findDetailsPanel(child)?.let { return it }
        }
        return null
    }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The operation did not finish")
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

    private companion object {
        const val WAIT_NANOS = 30_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
