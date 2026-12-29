package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.compare.TextCompareTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.validate.XmlValidatorTool
import com.sk.devutils.util.validate.YamlValidatorTool
import java.awt.Component
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.SwingUtilities
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabeledInputsTest {

    private class PlainUtility(kind: InputKind) : Utility {
        override val descriptor = UtilityDescriptor(
            id = "plain-${kind.name.lowercase()}",
            displayName = "Plain",
            category = UtilityCategory.ENCODING,
            summary = "plain",
            inputKind = kind,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class QueuedDialogs(vararg choices: Path) : TabFileDialogs {
        private val queue = ArrayDeque(choices.toList())

        override fun chooseLoad(parent: Component, defaultCharset: Charset, withCharset: Boolean): FileChoice? =
            queue.removeFirstOrNull()?.let { FileChoice(it, Charsets.UTF_8) }

        override fun chooseSave(parent: Component, defaultCharset: Charset): FileChoice? = null

        override fun chooseSaveBinary(parent: Component, suggestedName: String, extension: String): Path? = null

        override fun confirmOverwrite(parent: Component, fileName: String): Boolean = false
    }

    @Test
    fun captionsMatchTheLabeledInputsRequirement() {
        val expected = listOf(
            JsonFormatterTool() to ("JSON" to "JSON Schema (optional)"),
            YamlValidatorTool() to ("YAML" to "JSON Schema (optional)"),
            XmlValidatorTool() to ("XML" to "XSD or DTD (optional)"),
            JwtInspectorTool() to ("Token" to "Candidate secrets, one per line (optional)"),
            TextCompareTool() to ("Left" to "Right")
        )
        expected.forEach { (utility, captions) ->
            val descriptor = utility.descriptor
            assertEquals(captions.first, InputCaptionText.primary(descriptor), descriptor.id)
            assertEquals(captions.second, InputCaptionText.secondary(descriptor), descriptor.id)
            assertSpecific(InputCaptionText.primaryPlaceholder(descriptor), descriptor.id)
            assertSpecific(InputCaptionText.secondaryPlaceholder(descriptor), descriptor.id)
        }
        assertEquals("Input", InputCaptionText.primary(PlainUtility(InputKind.TEXT).descriptor))
    }

    @Test
    fun everyTextInputKindHasAGenericPlaceholder() {
        listOf(InputKind.TEXT, InputKind.TEXT_OR_FILE, InputKind.BINARY, InputKind.DUAL_TEXT).forEach { kind ->
            val descriptor = PlainUtility(kind).descriptor
            assertSpecific(InputCaptionText.primaryPlaceholder(descriptor), kind.name)
            assertSpecific(InputCaptionText.secondaryPlaceholder(descriptor), kind.name)
        }
    }

    @Test
    fun eachEditorHasACaptionAnOpenButtonAndAPlaceholder(@TempDir directory: Path) {
        val json = Files.writeString(directory.resolve("doc.json"), "{\"a\":1}")
        val schema = Files.writeString(directory.resolve("schema.json"), "{\"type\":\"object\"}")
        val tab = UtilityTab(1, JsonFormatterTool(), "JSON", "", emptyMap(), "UTF-8", LineEnding.LF)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var view: UtilityTabView
            onEdt {
                view = UtilityTabView(tab, executor, fileDialogs = QueuedDialogs(json, schema))
                val primary = assertNotNull(view.primaryInputPanel)
                val secondary = assertNotNull(view.secondaryInputPanel)
                val secondaryEditor = assertNotNull(view.secondaryEditor)
                assertEquals("JSON", primary.captionLabel.text)
                assertEquals("JSON", primary.captionLabel.accessibleContext.accessibleName)
                assertEquals("JSON Schema (optional)", secondary.captionLabel.text)
                assertEquals("", primary.openButton.text)
                assertNotNull(primary.openButton.icon)
                assertEquals("Open a file into JSON Schema (optional)", secondary.openButton.accessibleContext.accessibleName)
                assertTrue(view.inputEditor.showingPlaceholder)
                assertTrue(secondaryEditor.showingPlaceholder)
                assertEquals("", view.inputEditor.text)
                assertEquals(view.inputEditor.placeholder, view.inputEditor.textArea.accessibleContext.accessibleDescription)
                primary.openButton.doClick(0)
            }
            awaitIdle { view.inputEditor.text == "{\"a\":1}" }
            onEdt {
                assertFalse(view.inputEditor.showingPlaceholder)
                assertNotNull(view.secondaryInputPanel).openButton.doClick(0)
            }
            awaitIdle { view.secondaryEditor?.text == "{\"type\":\"object\"}" }
            onEdt {
                assertEquals("{\"type\":\"object\"}", tab.secondaryText)
                assertEquals("{\"a\":1}", tab.inputText)
                view.close()
            }
        }
    }

    @Test
    fun singleTextInputsAreCaptionedAndImageInputsAreNot() {
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val text = UtilityTabView(UtilityTab(1, PlainUtility(InputKind.TEXT), "T", "", emptyMap(), "UTF-8", LineEnding.LF), executor)
                assertEquals("Input", assertNotNull(text.primaryInputPanel).caption)
                assertNull(text.secondaryInputPanel)
                assertTrue(text.inputEditor.showingPlaceholder)
                text.close()
                val image = UtilityTabView(UtilityTab(2, PlainUtility(InputKind.IMAGE), "I", "", emptyMap(), "UTF-8", LineEnding.LF), executor)
                assertNull(image.primaryInputPanel)
                image.close()
            }
        }
    }

    @Test
    fun legacySchemaOptionMovesIntoTheSecondEditorUnlessItHoldsText() {
        val legacy = mapOf(JsonFormatterTool.OPTION_MODE to JsonFormatterTool.MODE_VALIDATE_SCHEMA, "schema" to "{}")
        val moved = UtilityTab(1, JsonFormatterTool(), "A", "{}", legacy, "UTF-8", LineEnding.LF)
        val kept = UtilityTab(2, JsonFormatterTool(), "B", "{}", legacy, "UTF-8", LineEnding.LF)
        kept.secondaryText = "{\"type\":\"object\"}"
        UtilityExecutor(workerCount = 1).use { executor ->
            onEdt {
                val first = UtilityTabView(moved, executor)
                assertEquals("{}", first.secondaryEditor?.text)
                assertEquals("{}", moved.secondaryText)
                assertFalse("schema" in moved.options)
                assertEquals(JsonFormatterTool.MODE_VALIDATE_SCHEMA, moved.options[JsonFormatterTool.OPTION_MODE])
                first.close()
                val second = UtilityTabView(kept, executor)
                assertEquals("{\"type\":\"object\"}", second.secondaryEditor?.text)
                assertFalse("schema" in kept.options)
                second.close()
            }
        }
    }

    private fun assertSpecific(text: String, context: String) {
        assertTrue(text.isNotBlank(), context)
        assertFalse(text.startsWith("tab.") || text.startsWith("utility."), "$context: $text")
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
