package com.sk.devutils.util

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.ui.tab.UtilityTabSettings
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.examples.ExampleImages
import com.sk.devutils.util.examples.ExamplePdfs
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityReadiness
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UtilityExamplesTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val utilities: List<Utility> = UtilityCatalogAssembly(operations, engine).assemble().all()

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    @Test
    fun everyUtilityDeclaresExamplesWithStableIdsAndReadableTitles() {
        assertTrue(utilities.size >= 50, "catalog size ${utilities.size}")
        utilities.forEach { utility ->
            val descriptor = utility.descriptor
            val examples = descriptor.examples
            assertTrue(examples.isNotEmpty(), "${descriptor.id} has no example")
            assertEquals(examples.size, examples.map { it.id }.toSet().size, "${descriptor.id} repeats an example id")
            examples.forEach { example ->
                assertTrue(ID_PATTERN.matches(example.id), "${descriptor.id}: example id '${example.id}' is not kebab-case")
                assertEquals("utility.${descriptor.id}.example.${example.id}.title", example.titleKey)
                assertTrue(Messages.contains(example.titleKey), "missing message ${example.titleKey}")
                assertTrue(Messages.text(example.titleKey).isNotBlank(), example.titleKey)
            }
        }
    }

    @Test
    fun exampleOptionsNameDeclaredOptionsAndPassValidation() {
        utilities.forEach { utility ->
            val descriptor = utility.descriptor
            val declared = descriptor.options.map { it.key }.toSet()
            descriptor.examples.forEach { example ->
                val where = "${descriptor.id}/${example.id}"
                val unknown = example.options.keys - declared
                assertTrue(unknown.isEmpty(), "$where uses undeclared options $unknown")
                val values = OptionValidator.resolve(descriptor.options, example.options)
                val findings = OptionValidator.findings(descriptor.options, values)
                assertTrue(findings.isEmpty(), "$where has invalid options: ${findings.map { "${it.optionKey}: ${it.reason}" }}")
            }
        }
    }

    @Test
    fun inputKindsAndExampleContentAgree() {
        utilities.forEach { utility ->
            val descriptor = utility.descriptor
            descriptor.examples.forEach { example ->
                val where = "${descriptor.id}/${example.id}"
                when (descriptor.inputKind) {
                    InputKind.NONE -> {
                        assertTrue(example.input.isEmpty() && example.binaryInput == null, where)
                        assertTrue(example.secondary == null, where)
                    }
                    InputKind.IMAGE -> assertNotNull(example.binaryInput, where)
                    InputKind.BINARY -> assertTrue(example.secondary == null, where)
                    InputKind.DUAL_TEXT -> assertTrue(example.binaryInput == null, where)
                    else -> {
                        assertTrue(example.secondary == null, where)
                        assertTrue(example.binaryInput == null, where)
                    }
                }
            }
        }
    }

    @Test
    fun generatedBinaryExamplesDoNotShareMutableBytes() {
        listOf(ExamplePdfs::sample, ExampleImages::png).forEach { example ->
            val first = example()
            val second = example()
            val original = second.bytes[0]
            first.bytes[0] = (original.toInt() xor 0xff).toByte()
            assertEquals(original, second.bytes[0])
            assertEquals(original, example().bytes[0])
        }
    }

    @Test
    fun loadExampleSetsTheTabStateAndEveryExampleRunsSuccessfully() {
        val failures = mutableListOf<String>()
        UtilityExecutor(workerCount = 2).use { executor ->
            utilities.forEach { utility ->
                val descriptor = utility.descriptor
                descriptor.examples.forEachIndexed { index, example ->
                    val where = "${descriptor.id}/${example.id}"
                    val runs = descriptor.id !in OFFLINE_SKIPPED && utility.readiness() !is UtilityReadiness.Unavailable
                    val tab = UtilityTab(1, utility, descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)
                    tab.autoRun = false
                    var created: UtilityTabView? = null
                    try {
                        onEdt {
                            val view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 5))
                            created = view
                            val acceptsInput = descriptor.inputKind != InputKind.NONE
                            assertEquals(acceptsInput, view.loadExampleAction.isEnabled, "$where button")
                            val loaded = if (index == 0) view.loadExample() else view.loadExample(example.id)
                            assertTrue(loaded, "$where did not load")
                            assertExampleState(view, utility, example.id)
                            if (runs) assertTrue(view.run(), "$where did not start")
                        }
                        if (!runs) return@forEachIndexed
                        val running = created!!
                        awaitIdle { !running.running }
                        onEdt {
                            val result = running.currentResult
                            if (result == null) failures += "$where produced no result: ${running.infoText}"
                            if (result?.verdict?.valid == false) failures += "$where verdict is invalid: ${result.verdict.reason}"
                        }
                    } catch (failure: Throwable) {
                        failures += "$where: ${failure.message}"
                    } finally {
                        onEdt { created?.close() }
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun assertExampleState(view: UtilityTabView, utility: Utility, exampleId: String) {
        val descriptor = utility.descriptor
        val example = descriptor.examples.first { it.id == exampleId }
        val where = "${descriptor.id}/$exampleId"
        val binary = example.binaryInput
        if (descriptor.inputKind != InputKind.NONE) {
            if (binary != null) {
                assertEquals(binary.fileName, view.tab.binaryInput?.fileName, "$where binary name")
                assertTrue(binary.bytes.contentEquals(view.tab.binaryInput!!.bytes), "$where binary bytes")
            } else {
                assertEquals(example.input, view.tab.inputText, "$where input")
            }
            if (descriptor.inputKind == InputKind.DUAL_TEXT) {
                assertEquals(example.secondary.orEmpty(), view.tab.secondaryText.orEmpty(), "$where secondary")
            }
        }
        val values = view.optionForm.state.values
        example.options.forEach { (key, expected) ->
            assertEquals(expected, values[key], "$where option $key")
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
        val ID_PATTERN = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        val OFFLINE_SKIPPED = setOf("http-client", "duplicate-files")
        const val WAIT_NANOS = 60_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
