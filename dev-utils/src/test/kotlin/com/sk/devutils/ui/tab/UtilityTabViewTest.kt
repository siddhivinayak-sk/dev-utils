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
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.Verdict
import java.awt.Component
import java.awt.Container
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import kotlin.io.path.readBytes
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UtilityTabViewTest {
    private class PrefixUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "prefix",
            displayName = "Prefix",
            category = UtilityCategory.ENCODING,
            summary = "prefix",
            inputKind = InputKind.TEXT,
            options = listOf(UtilityOption.TextField("prefix", "Prefix", "", required = true)),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val text = String(request.input, request.charset)
            check(text != "boom") { "cannot process $text" }
            return UtilityResult((request.options["prefix"] + text).toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun requiredOptionGatesRunAndFailuresPreserveOutput() {
        val tab = UtilityTab(1, PrefixUtility(), "Prefix", "abc", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.runAction.isEnabled)
                assertFalse(view.run())
                assertNotNull(findTextArea(view.optionForm)).text = ">"
                assertTrue(view.runAction.isEnabled)
                assertEquals(">", tab.options["prefix"])
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(">abc", view.outputEditor.text)
                assertEquals(1, view.history.size)
                view.inputEditor.text = "boom"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals(">abc", view.outputEditor.text)
                assertNotNull(view.noticePanel.notice)
                assertTrue(view.noticePanel.isVisible)
                assertEquals(1, view.history.size)
                assertEquals("boom", tab.inputText)
                view.close()
            }
        }
    }

    @Test
    fun resetOptionsRestoresDefaultsInTheTab() {
        val tab = UtilityTab(1, PrefixUtility(), "Prefix", "abc", mapOf("prefix" to ">"), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                val panel = assertNotNull(view.optionsPanel)
                assertTrue(view.runAction.isEnabled)
                assertTrue(panel.resetButton.isEnabled)
                assertEquals("Reset Options", panel.resetButton.text)
                panel.resetButton.doClick(0)
                assertEquals("", tab.options["prefix"])
                assertEquals("", assertNotNull(findTextArea(view.optionForm)).text)
                assertFalse(view.runAction.isEnabled)
                view.close()
            }
        }
    }

    private class BinaryUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "binout",
            displayName = "Binary Out",
            category = UtilityCategory.ENCODING,
            summary = "binary",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(BINARY_BYTES, SyntaxStyle.NONE, emptyMap(), emptyList(), null, OutputKind.BINARY, "png", "image/png")

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingDialogs(private val target: Path) : TabFileDialogs {
        val binaryRequests = mutableListOf<Pair<String, String>>()
        var textRequests = 0

        override fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice? = null

        override fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice? {
            textRequests++
            return null
        }

        override fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path {
            binaryRequests += suggestedName to extension
            return target
        }

        override fun confirmOverwrite(parent: Component, fileName: String): Boolean = true
    }

    @Test
    fun binaryResultsShowTheFilePanelAndSaveExactBytes(@TempDir directory: Path) {
        val tab = UtilityTab(2, BinaryUtility(), "Binary", "x", emptyMap(), "UTF-8", LineEnding.LF)
        val target = directory.resolve("saved.png")
        val dialogs = RecordingDialogs(target)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10), fileDialogs = dialogs)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.outputArea.showingBinary)
                assertEquals("", view.outputEditor.text)
                assertEquals("PNG file (image/png)", view.binaryOutput.typeLabel.text)
                assertEquals("4 B (4 bytes)", view.binaryOutput.sizeLabel.text)
                assertEquals("data:image/png;base64,AP+Afw==", view.binaryOutput.dataUriText())
                view.binaryOutput.hexButton.doClick()
                assertEquals("00000000  00 ff 80 7f", view.binaryOutput.hexEditor.text.take(21))
                view.saveAction.actionPerformed(null)
                assertEquals(listOf("binout-output.png" to "png"), dialogs.binaryRequests)
                assertEquals(0, dialogs.textRequests)
            }
            awaitIdle { Files.exists(target) && target.readBytes().contentEquals(BINARY_BYTES) }
            onEdt { view.close() }
            onEdt {
                val rebuilt = UtilityTabView(tab, executor, fileDialogs = dialogs)
                assertTrue(rebuilt.outputArea.showingBinary)
                assertEquals(OutputKind.BINARY, rebuilt.currentResult?.outputKind)
                rebuilt.close()
            }
        }
    }

    private class ImageUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "imagein",
            displayName = "Image In",
            category = UtilityCategory.ENCODING,
            summary = "image",
            inputKind = InputKind.IMAGE,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun forwardedBinaryInputLoadsIntoTheViewAndTextTargetsRejectIt() {
        val forwarded = BinaryInput("photo.png", BINARY_BYTES)
        val tab = UtilityTab(3, ImageUtility(), "Image", "", emptyMap(), "UTF-8", LineEnding.LF)
        tab.binaryInput = forwarded
        val textTab = UtilityTab(4, PrefixUtility(), "Prefix", "abc", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val view = UtilityTabView(tab, executor)
                assertTrue(view.currentInputBytes().contentEquals(BINARY_BYTES))
                assertEquals(forwarded, tab.binaryInput)
                val replacement = BinaryInput("other.jpg", byteArrayOf(9, 8))
                view.loadBinary(replacement)
                assertEquals(replacement, tab.binaryInput)
                assertTrue(view.currentInputBytes().contentEquals(byteArrayOf(9, 8)))
                view.inputEditor.text = "typed"
                assertNull(tab.binaryInput)
                view.close()
                val textView = UtilityTabView(textTab, executor)
                assertFailsWith<IllegalArgumentException> { textView.loadBinary(forwarded) }
                assertNull(textTab.binaryInput)
                textView.close()
            }
        }
    }

    private class VerdictUtility : Utility {
        override val descriptor = UtilityDescriptor(
            id = "verdict",
            displayName = "Verdict",
            category = UtilityCategory.CRYPTO,
            summary = "verdict",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val verdict = when (String(request.input, request.charset)) {
                "good" -> Verdict.VALID
                "bad" -> Verdict.invalid("tampered")
                else -> null
            }
            return UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null, verdict = verdict)
        }

        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun verdictBannerShowsValidAndInvalidWithoutAnErrorNotice() {
        val tab = UtilityTab(5, VerdictUtility(), "Verdict", "good", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 10))
                assertFalse(view.verdictBanner.isVisible)
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertTrue(view.verdictBanner.isVisible)
                assertEquals("Valid", view.verdictBanner.text)
                assertEquals("Verification result: Valid", view.verdictBanner.accessibleContext.accessibleName)
                view.inputEditor.text = "bad"
                assertTrue(view.run())
            }
            awaitIdle { !view.running }
            onEdt {
                assertEquals("Invalid: tampered", view.verdictBanner.text)
                assertEquals(false, view.verdictBanner.verdict?.valid)
                assertNull(view.noticePanel.notice)
                assertFalse(view.noticePanel.isVisible)
                assertEquals(2, view.history.size)
                assertTrue(OperationHistoryPanel.describe(view.history.entries().first()).endsWith("[Invalid]"))
                view.close()
                val reopened = UtilityTabView(tab, executor)
                assertEquals("Invalid: tampered", reopened.verdictBanner.text)
                reopened.inputEditor.text = "plain"
                assertTrue(reopened.run())
                view = reopened
            }
            awaitIdle { !view.running }
            onEdt {
                assertFalse(view.verdictBanner.isVisible)
                assertNull(view.verdictBanner.verdict)
                assertFalse(OperationHistoryPanel.describe(view.history.entries().first()).contains("["))
                view.close()
            }
        }
    }

    private fun findTextArea(container: Container): JTextArea? {
        for (child in container.components) {
            if (child is JTextArea) return child
            if (child is Container) findTextArea(child)?.let { return it }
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
        const val WAIT_NANOS = 10_000_000_000L
        const val POLL_MILLIS = 20L
        val BINARY_BYTES = byteArrayOf(0x00, 0xFF.toByte(), 0x80.toByte(), 0x7F)
    }
}
