package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityReadiness
import java.time.ZoneOffset
import java.util.Locale
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class DetailLabelsCoverageTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val utilities: List<Utility> = UtilityCatalogAssembly(operations, engine).assemble().all()

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    @Test
    fun everyDetailKeyProducedByAnExampleHasALabelAndDisplaysWithoutRawKeys() {
        val missing = mutableListOf<String>()
        val raw = mutableListOf<String>()
        var checked = 0
        UtilityExecutor(workerCount = 2).use { executor ->
            utilities.forEach { utility ->
                val descriptor = utility.descriptor
                descriptor.examples.forEachIndexed { index, example ->
                    if (descriptor.id in OFFLINE_SKIPPED || utility.readiness() is UtilityReadiness.Unavailable) return@forEachIndexed
                    val where = "${descriptor.id}/${example.id}"
                    val tab = UtilityTab(1, utility, descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)
                    tab.autoRun = false
                    var created: UtilityTabView? = null
                    try {
                        onEdt {
                            val view = UtilityTabView(tab, executor, settings = UtilityTabSettings(validationDelayMillis = 5))
                            created = view
                            val loaded = if (index == 0) view.loadExample() else view.loadExample(example.id)
                            assertTrue(loaded, "$where did not load")
                            assertTrue(view.run(), "$where did not start")
                        }
                        val running = created!!
                        awaitIdle { !running.running }
                        var details: Map<String, String> = emptyMap()
                        onEdt { details = running.currentResult?.details.orEmpty() }
                        details.keys.forEach { key ->
                            checked++
                            val label = DetailFormatter.labelOrNull(descriptor.id, key, Locale.ENGLISH)
                            if (label == null) missing += "$where: no label for detail key '$key'"
                        }
                        DetailFormatter.rows(descriptor.id, details, ZoneOffset.UTC, Locale.ENGLISH).forEach { row ->
                            if (CAMEL_CASE.matches(row.label)) raw += "$where: label '${row.label}' looks like a raw key"
                            if (row.label == row.key && row.key.any { it.isLowerCase() }) {
                                raw += "$where: label equals key '${row.key}'"
                            }
                            if (row.value == row.key && CAMEL_CASE.matches(row.value)) {
                                raw += "$where: value '${row.value}' is a raw key"
                            }
                        }
                    } finally {
                        onEdt { created?.close() }
                    }
                }
            }
        }
        assertTrue(checked > 0, "no detail keys were produced")
        assertTrue(missing.isEmpty(), missing.joinToString("\n"))
        assertTrue(raw.isEmpty(), raw.joinToString("\n"))
    }

    @Test
    fun wildcardAndNumberedKeysResolveToLabels() {
        assertTrue(DetailFormatter.labelOrNull("base64", "variant") == "Variant")
        assertTrue(DetailFormatter.labelOrNull("crypto.hash", "candidate.3", Locale.ENGLISH) == "Candidate 3")
        assertTrue(DetailFormatter.labelOrNull("crypto.hash", "no-such-key-anywhere", Locale.ENGLISH) == null)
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
        val CAMEL_CASE = Regex("[a-z]+([A-Z][a-z0-9]*)+")
        val OFFLINE_SKIPPED = setOf("http-client")
        const val WAIT_NANOS = 60_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
