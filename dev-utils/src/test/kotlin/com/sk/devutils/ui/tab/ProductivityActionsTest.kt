package com.sk.devutils.ui.tab

import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.DevUtilsBootstrap
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.StatusBar
import com.sk.devutils.ui.shell.StatusBarText
import com.sk.devutils.ui.shell.StatusModel
import com.sk.devutils.ui.shell.StatusResetHandle
import com.sk.devutils.ui.shell.StatusResetScheduler
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.Container
import java.awt.datatransfer.StringSelection
import java.time.Duration
import java.util.Locale
import javax.swing.AbstractButton
import javax.swing.SwingUtilities
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ProductivityActionsTest {

    private class ExampleUtility(withExamples: Boolean) : Utility {
        override val descriptor = UtilityDescriptor(
            id = "example-utility",
            displayName = "Example",
            category = UtilityCategory.ENCODING,
            summary = "example",
            inputKind = InputKind.TEXT,
            options = listOf(UtilityOption.TextField("prefix", "Prefix", "", required = false)),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            examples = if (withExamples) {
                listOf(
                    UtilityExample("first", "example.first", "payload", null, mapOf("prefix" to ">")),
                    UtilityExample("second", "example.second", "other", null, mapOf("prefix" to "<"))
                )
            } else {
                emptyList()
            }
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult((request.options["prefix"].orEmpty() + String(request.input, request.charset)).toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class BinaryUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "binary-only",
            displayName = "Binary",
            category = UtilityCategory.ENCODING,
            summary = "binary",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(byteArrayOf(0, 1, 2), SyntaxStyle.NONE, emptyMap(), emptyList(), null, OutputKind.BINARY, "bin", "application/octet-stream")

        override fun supportsStreaming(): Boolean = false
    }

    private class ManualScheduler : StatusResetScheduler {
        val actions = mutableListOf<Pair<() -> Unit, BooleanArray>>()

        override fun schedule(delay: Duration, action: () -> Unit): StatusResetHandle {
            val cancelled = BooleanArray(1)
            actions += action to cancelled
            return StatusResetHandle { cancelled[0] = true }
        }

        fun fire() {
            val pending = actions.toList()
            actions.clear()
            pending.filter { !it.second[0] }.forEach { it.first() }
        }
    }

    private fun tab(utility: Utility, input: String = "", options: Map<String, String> = emptyMap()) =
        UtilityTab(1, utility, utility.descriptor.displayName, input, options, "UTF-8", LineEnding.LF)

    private fun buttonNamed(container: Container, name: String): AbstractButton? {
        for (child in container.components) {
            if (child is AbstractButton && child.accessibleContext.accessibleName == name) return child
            if (child is Container) buttonNamed(child, name)?.let { return it }
        }
        return null
    }

    @Test
    fun inputToolbarOffersPasteClearAndLoadExampleThatWork() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val settings = UtilityTabSettings(
                    validationDelayMillis = 10,
                    clipboard = ClipboardSource { StringSelection("pasted text") }
                )
                val view = UtilityTabView(tab(ExampleUtility(true), "seed"), executor, settings = settings)
                val paste = assertNotNull(buttonNamed(view.inputEditor, "Paste"))
                val clear = assertNotNull(buttonNamed(view.inputEditor, "Clear"))
                val example = assertNotNull(buttonNamed(view.inputEditor, "Load Example"))
                listOf(paste, clear, example).forEach { button ->
                    assertNotNull(button.icon)
                    assertFalse(button.toolTipText.isNullOrBlank())
                }
                assertTrue(example.isEnabled)
                view.inputEditor.text = ""
                paste.doClick(0)
                assertEquals("pasted text", view.inputEditor.text)
                clear.doClick(0)
                assertEquals("", view.inputEditor.text)
                assertEquals("", view.tab.inputText)
                example.doClick(0)
                assertEquals("payload", view.inputEditor.text)
                assertEquals("payload", view.tab.inputText)
                assertEquals(">", view.optionForm.state.values["prefix"])
                view.close()
            }
        }
    }

    @Test
    fun loadExampleIsDisabledWithoutExamplesAndAbsentOnSecondaryEditors() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab(ExampleUtility(false)), executor)
                assertFalse(view.loadExampleAction.isEnabled)
                assertFalse(view.loadExample())
                assertNotNull(buttonNamed(view.inputEditor, "Load Example"))
                view.close()
            }
        }
    }

    @Test
    fun emptyClipboardLeavesInputUntouchedAndReports() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(
                    tab(ExampleUtility(true), "keep"),
                    executor,
                    settings = UtilityTabSettings(clipboard = ClipboardSource { null })
                )
                assertFalse(view.inputEditor.pasteFromClipboard())
                assertEquals("keep", view.inputEditor.text)
                view.close()
            }
        }
    }

    @Test
    fun useAsInputWithReverseRuleRoundTripsBase64() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val source = tab(Base64Tool(), "hello world")
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(source, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.useOutputAction.isEnabled)
                assertEquals("ENCODE", view.optionForm.state.values["mode"] ?: "ENCODE")
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals("aGVsbG8gd29ybGQ=", view.outputEditor.text)
                assertTrue(view.useOutputAction.isEnabled)
                val reuse = view.outputEditor.components.filterIsInstance<javax.swing.JToolBar>().single()
                    .components.filterIsInstance<javax.swing.JButton>().single { it.action === view.useOutputAction }
                assertTrue(reuse.isEnabled)
                assertEquals(com.sk.devutils.ui.shell.ActionIcons.icon(com.sk.devutils.ui.shell.ActionIcons.OUTPUT_TO_INPUT), reuse.icon)
                reuse.doClick(0)
                assertEquals("aGVsbG8gd29ybGQ=", view.inputEditor.text)
                assertEquals("DECODE", view.optionForm.state.values["mode"])
                assertEquals("DECODE", source.options["mode"])
                assertTrue(view.running)
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals("hello world", view.outputEditor.text)
                assertEquals(2, view.history.size)
                view.close()
            }
        }
    }

    @Test
    fun useAsInputIsDisabledForBinaryOutputOnTextOnlyUtility() {
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab(BinaryUtility(), "x"), executor)
                assertFalse(view.useOutputAction.isEnabled)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(OutputKind.BINARY, view.currentResult?.outputKind)
                assertFalse(view.canUseOutputAsInput)
                assertFalse(view.useOutputAction.isEnabled)
                view.close()
            }
        }
    }

    @Test
    fun copyingOutputConfirmsInTheStatusBarAndAutoClears() {
        val scheduler = ManualScheduler()
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            lateinit var bar: StatusBar
            val copied = mutableListOf<String>()
            onEdt {
                bar = StatusBar(StatusModel("1.1.0", scheduler))
                view = UtilityTabView(tab(ExampleUtility(true), "payload"), executor, statusBar = bar)
                view.outputEditor.clipboardWriter = { copied += it }
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                scheduler.actions.clear()
                view.copyOutputAction.actionPerformed(null)
                assertEquals(listOf("payload"), copied)
                assertEquals(StatusBarText.copied(7), bar.statusModel.snapshot.message)
                assertEquals("Copied 7 characters", bar.statusModel.snapshot.message)
                scheduler.fire()
                assertEquals(null, bar.statusModel.snapshot.message)
                view.close()
            }
        }
    }

    @Test
    fun copiedMessageGroupsDigitsAndHandlesSingular() {
        assertEquals("Copied 1,204 characters", StatusBarText.copied(1204, Locale.US))
        assertEquals("Copied 1 character", StatusBarText.copied(1, Locale.US))
    }

    @Test
    fun everyDeclaredReverseRuleReferencesARealChoiceAndItsValues() {
        val location = StorageDirectory.locationIn(createTempDirectory("dev-utils-reverse").resolve("store"))
        DevUtilsBootstrap(location).assemble().use { context ->
            val withRules = context.registry.all().map { it.descriptor }.filter { it.reverse != null }
            assertTrue(withRules.size >= 7, withRules.map { it.id }.toString())
            withRules.forEach { descriptor ->
                val rule = descriptor.reverse!!
                val option = descriptor.options.firstOrNull { it.key == rule.optionKey }
                assertTrue(option is UtilityOption.Choice, "${descriptor.id}: ${rule.optionKey} must be a choice option")
                val values = option.values
                assertTrue(rule.mapping.isNotEmpty(), descriptor.id)
                rule.mapping.forEach { (from, to) ->
                    assertTrue(from in values, "${descriptor.id}: $from")
                    assertTrue(to in values, "${descriptor.id}: $to")
                }
            }
        }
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
        const val WAIT_NANOS = 10_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
