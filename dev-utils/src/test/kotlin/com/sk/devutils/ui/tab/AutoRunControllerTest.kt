package com.sk.devutils.ui.tab

import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.ui.shell.MenuLayout
import com.sk.devutils.ui.shell.MenuSlot
import com.sk.devutils.ui.shell.ShellActionIds
import com.sk.devutils.ui.shell.ShellActionRules
import com.sk.devutils.ui.shell.ShellContext
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoRunControllerTest {

    private class FakeTimer(val action: () -> Unit) : AutoRunTimer {
        var restarts = 0
        var stops = 0
        var armed = false

        override fun restart() {
            restarts++
            armed = true
        }

        override fun stop() {
            stops++
            armed = false
        }

        fun fire() {
            if (!armed) return
            armed = false
            action()
        }
    }

    private class FakeTimers : AutoRunTimerFactory {
        val created = mutableListOf<FakeTimer>()
        var delay = 0

        override fun create(delayMillis: Int, action: () -> Unit): AutoRunTimer {
            delay = delayMillis
            return FakeTimer(action).also { created += it }
        }

        val timer: FakeTimer get() = created.single()
    }

    private class FakeHost : AutoRunHost {
        override var autoRunEnabled = true
        override var runnable = true
        override var running = false
        override var optionValues: Map<String, String> = emptyMap()
        var started = 0
        var cancelled = 0
        var startResult = true

        override fun startAutoRun(): Boolean {
            started++
            return startResult
        }

        override fun cancelRun() {
            cancelled++
        }
    }

    private val timers = FakeTimers()
    private val host = FakeHost()

    private fun controller(condition: OptionCondition? = null) = AutoRunController(host, condition, timers, 400)

    @Test
    fun rapidChangesRestartTheTimerAndRunOnce() {
        val controller = controller()
        repeat(5) { controller.changed() }
        assertEquals(400, timers.delay)
        assertEquals(5, timers.timer.restarts)
        assertEquals(0, host.started)
        timers.timer.fire()
        assertEquals(1, host.started)
        timers.timer.fire()
        assertEquals(1, host.started)
    }

    @Test
    fun doesNotScheduleOrRunWhenAutoRunIsOffOrRunIsDisabled() {
        val controller = controller()
        host.autoRunEnabled = false
        controller.changed()
        assertEquals(0, timers.timer.restarts)
        host.autoRunEnabled = true
        controller.changed()
        host.runnable = false
        timers.timer.fire()
        assertEquals(0, host.started)
        controller.changed()
        host.autoRunEnabled = false
        timers.timer.fire()
        assertEquals(0, host.started)
    }

    @Test
    fun aChangeDuringAnAutoRunCancelsItAndSchedulesAgain() {
        val controller = controller()
        controller.changed()
        timers.timer.fire()
        assertTrue(controller.inFlight)
        host.running = true
        controller.changed()
        assertEquals(1, host.cancelled)
        assertTrue(timers.timer.armed)
        controller.runFinished()
        host.running = false
        controller.changed()
        assertEquals(1, host.cancelled)
        timers.timer.fire()
        assertEquals(2, host.started)
    }

    @Test
    fun waitsWhileAnotherRunIsActiveThenRuns() {
        val controller = controller()
        controller.changed()
        host.running = true
        timers.timer.fire()
        assertEquals(0, host.started)
        assertTrue(timers.timer.armed)
        host.running = false
        timers.timer.fire()
        assertEquals(1, host.started)
    }

    @Test
    fun aRejectedStartIsNotInFlight() {
        val controller = controller()
        host.startResult = false
        controller.changed()
        timers.timer.fire()
        assertFalse(controller.inFlight)
    }

    @Test
    fun conditionGatesTheRunOnTheCurrentOptionValues() {
        val controller = controller(OptionCondition.Equals("mode", "DECODE"))
        host.optionValues = mapOf("mode" to "ENCODE")
        controller.changed()
        timers.timer.fire()
        assertEquals(0, host.started)
        host.optionValues = mapOf("mode" to "DECODE")
        controller.changed()
        timers.timer.fire()
        assertEquals(1, host.started)
    }

    @Test
    fun cancelPendingStopsTheTimerAndCloseStopsItForGoodAndCancelsTheRun() {
        val controller = controller()
        controller.changed()
        controller.cancelPending()
        assertFalse(timers.timer.armed)
        controller.changed()
        timers.timer.fire()
        assertTrue(controller.inFlight)
        controller.changed()
        controller.close()
        assertFalse(timers.timer.armed)
        assertTrue(host.cancelled >= 1)
        val restarts = timers.timer.restarts
        controller.changed()
        assertEquals(restarts, timers.timer.restarts)
    }

    private class EchoUtility(
        override val descriptor: UtilityDescriptor = UtilityDescriptor(
            id = "auto-echo",
            displayName = "Auto Echo",
            category = UtilityCategory.ENCODING,
            summary = "echo",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            autoRunDefault = true
        )
    ) : Utility {
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult {
            val text = String(request.input, request.charset)
            check(text != "bad") { "rejected" }
            return UtilityResult(text.uppercase().toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingRunView : TabRunView {
        val statuses = CopyOnWriteArrayList<ApplicationStatus>()
        val failures = CopyOnWriteArrayList<OutcomeView.Failure>()
        val autoFailures = CopyOnWriteArrayList<OutcomeView.Failure>()
        val done = CountDownLatch(1)

        override fun runStarted() = Unit

        override fun runFinished() {
            done.countDown()
        }

        override fun showResult(result: UtilityResult) = Unit

        override fun showFailure(failure: OutcomeView.Failure) {
            failures += failure
        }

        override fun showAutoRunFailure(failure: OutcomeView.Failure) {
            autoFailures += failure
        }

        override fun clearFailure() = Unit

        override fun restoreEntry(entry: HistoryEntry) = Unit

        override fun statusChanged(status: ApplicationStatus) {
            statuses += status
        }

        override fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean = false
    }

    private fun runAuto(text: String): Triple<RecordingRunView, OperationHistory, UtilityTab> {
        val tab = UtilityTab(1, EchoUtility(), "Echo", "", emptyMap(), "UTF-8", LineEnding.LF)
        val view = RecordingRunView()
        val history = OperationHistory(capacity = 3)
        UtilityExecutor(workerCount = 1).use { executor ->
            val controller = TabRunController(tab, executor, history, view, { it() }, { })
            assertTrue(controller.run(RunInput(text, null, null, emptyMap(), Charsets.UTF_8), auto = true))
            assertTrue(view.done.await(WAIT_SECONDS, TimeUnit.SECONDS))
        }
        return Triple(view, history, tab)
    }

    @Test
    fun autoRunSuccessIsNotRecordedAndLeavesTheStatusAlone() {
        val (view, history, tab) = runAuto("abc")
        assertEquals("ABC", String(assertNotNull(tab.output).output))
        assertTrue(history.entries().isEmpty())
        assertTrue(view.statuses.isEmpty())
    }

    @Test
    fun autoRunFailureGoesOnlyToTheNoticeStripWithoutHistoryOrFailedStatus() {
        val (view, history, tab) = runAuto("bad")
        assertEquals(1, view.autoFailures.size)
        assertTrue(view.failures.isEmpty())
        assertTrue(history.entries().isEmpty())
        assertTrue(ApplicationStatus.FAILED !in view.statuses)
        assertTrue(view.statuses.isEmpty())
        assertNull(tab.output)
    }

    @Test
    fun descriptorsMarkOnlyTheDesignedUtilitiesForAutoRun() {
        val expected = setOf(
            "base64", "url", "html-entity", "escape", "base-convert", "json-format", "json-yaml", "sql-format",
            "xml-format", "yaml-validate", "xml-validate", "timestamp", "regex", "glob", "cron", "markdown",
            "text-compare", "defang", "magic-decoder", "hash-identifier", "jwt", "media-type"
        )
        val operations = OperationRegistry.createDefault()
        ExecutionEngine(operations, 1).use { engine ->
            val descriptors = UtilityCatalogAssembly(operations, engine).assemble().all().map { it.descriptor }
            assertEquals(expected, descriptors.filter { it.autoRunDefault }.map { it.id }.toSet())
            val conditional = descriptors.filter { it.autoRunWhen != null }
            assertEquals(setOf("jwt", "json-format", "xml-format", "certificate-decoder", "keystore", "crypto.jwk", "parameter-export"), conditional.map { it.id }.toSet())
            val parameters = conditional.single { it.id == "parameter-export" }.autoRunWhen!!
            assertFalse(parameters.evaluate(mapOf("kind" to "DSA")))
            assertTrue(parameters.evaluate(mapOf("kind" to "DH")))
            assertTrue(parameters.evaluate(mapOf("kind" to "EC")))
            val jwk = conditional.single { it.id == "crypto.jwk" }.autoRunWhen!!
            assertFalse(jwk.evaluate(mapOf("algorithm" to "rsa-key-check")))
            assertFalse(jwk.evaluate(mapOf("algorithm" to "ec-key-check")))
            assertFalse(jwk.evaluate(mapOf("algorithm" to "dsa-key-check")))
            assertTrue(jwk.evaluate(mapOf("algorithm" to "jwk-convert")))
            val jwt = conditional.single { it.id == "jwt" }.autoRunWhen!!
            assertTrue(jwt.evaluate(mapOf("mode" to "DECODE")))
            assertFalse(jwt.evaluate(mapOf("mode" to "BUILD")))
            assertFalse(jwt.evaluate(mapOf("mode" to "VERIFY")))
            val certificate = conditional.single { it.id == "certificate-decoder" }.autoRunWhen!!
            assertFalse(certificate.evaluate(mapOf("documentType" to "server")))
            assertFalse(certificate.evaluate(mapOf("documentType" to "ocsp-query")))
            assertTrue(certificate.evaluate(mapOf("documentType" to "certificate")))
            val json = conditional.single { it.id == "json-format" }.autoRunWhen!!
            assertFalse(json.evaluate(mapOf("mode" to "GENERATE_SCHEMA")))
            assertTrue(json.evaluate(mapOf("mode" to "PRETTY")))
            expected.forEach { id ->
                val tab = UtilityTab(
                    1,
                    UtilityCatalogAssembly(operations, engine).assemble().find(id)!!,
                    id,
                    "",
                    emptyMap(),
                    "UTF-8",
                    LineEnding.LF
                )
                assertTrue(tab.autoRun, id)
            }
        }
    }

    @Test
    fun toolsMenuHasAnAutoRunToggleEnabledForAnActiveTab() {
        val tools = MenuLayout.standard().first { it.labelKey == "menu.tools" }
        assertTrue(tools.slots.contains(MenuSlot.Toggle(ShellActionIds.AUTO_RUN)))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.AUTO_RUN, ShellContext.EMPTY.copy(hasActiveView = true)))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.AUTO_RUN, ShellContext.EMPTY))
        assertTrue(ShortcutActions.RUN != ShellActionIds.AUTO_RUN)
    }

    private class FakeTimerView(val timers: FakeTimers, val view: UtilityTabView, val tab: UtilityTab)

    private fun createView(executor: UtilityExecutor, autoRun: Boolean = true): FakeTimerView {
        val fakeTimers = FakeTimers()
        val tab = UtilityTab(1, EchoUtility(), "Echo", "", emptyMap(), "UTF-8", LineEnding.LF)
        tab.autoRun = autoRun
        val settings = UtilityTabSettings(validationDelayMillis = 5, autoRunTimers = fakeTimers)
        val view = UtilityTabView(tab, executor, settings = settings)
        return FakeTimerView(fakeTimers, view, tab)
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

    private fun awaitEdt(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (System.nanoTime() < deadline) {
            var met = false
            SwingUtilities.invokeAndWait { met = condition() }
            if (met) return
            Thread.sleep(20)
        }
        throw AssertionError("condition not met")
    }

    @Test
    fun typingRestartsTheTimerAndTheFiredTimerRunsWithoutHistory() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val fixture = createView(executor)
            try {
                onEdt {
                    assertFalse(fixture.timers.timer.armed)
                    fixture.view.inputEditor.text = "abc"
                    fixture.view.inputEditor.text = "abcd"
                    assertTrue(fixture.timers.timer.armed)
                    assertEquals(400, fixture.timers.delay)
                    fixture.timers.timer.fire()
                }
                awaitEdt { fixture.view.outputEditor.text == "ABCD" }
                onEdt {
                    assertTrue(fixture.view.history.entries().isEmpty())
                    assertFalse(fixture.view.running)
                }
            } finally {
                onEdt { fixture.view.close() }
            }
        }
    }

    @Test
    fun autoRunFailureShowsOnlyTheNoticeStrip() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val fixture = createView(executor)
            try {
                onEdt {
                    fixture.view.inputEditor.text = "bad"
                    fixture.timers.timer.fire()
                }
                awaitEdt { fixture.view.noticePanel.isVisible }
                onEdt {
                    assertTrue(fixture.view.history.entries().isEmpty())
                }
            } finally {
                onEdt { fixture.view.close() }
            }
        }
    }

    @Test
    fun emptyInputIsNotAutoRun() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val fixture = createView(executor)
            try {
                onEdt {
                    fixture.view.inputEditor.text = "abc"
                    fixture.view.inputEditor.text = ""
                    fixture.timers.timer.fire()
                    assertFalse(fixture.view.running)
                    assertNull(fixture.tab.output)
                }
            } finally {
                onEdt { fixture.view.close() }
            }
        }
    }

    @Test
    fun toggleAndActionReflectAndUpdateTheTabAndPersistWithTheSession() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val fixture = createView(executor, autoRun = false)
            try {
                onEdt {
                    val toggle = fixture.view.toolBar.components.filterIsInstance<JToggleButton>().single { it.name == "autoRun" }
                    assertFalse(toggle.isSelected)
                    fixture.view.inputEditor.text = "abc"
                    assertFalse(fixture.timers.timer.armed)
                    toggle.doClick()
                    assertTrue(fixture.tab.autoRun)
                    assertTrue(fixture.view.autoRun)
                    assertEquals(true, fixture.view.autoRunAction.getValue(javax.swing.Action.SELECTED_KEY))
                    assertTrue(fixture.tab.toPersisted().autoRun == true)
                    assertTrue(fixture.timers.timer.armed)
                    fixture.view.setAutoRun(false)
                    assertFalse(toggle.isSelected)
                    assertFalse(fixture.tab.autoRun)
                    assertFalse(fixture.timers.timer.armed)
                    assertTrue(fixture.tab.toPersisted().autoRun == false)
                }
            } finally {
                onEdt { fixture.view.close() }
            }
        }
    }

    @Test
    fun closingTheViewStopsTheTimer() {
        UtilityExecutor(workerCount = 1).use { executor ->
            val fixture = createView(executor)
            onEdt {
                fixture.view.inputEditor.text = "abc"
                assertTrue(fixture.timers.timer.armed)
                fixture.view.close()
                assertFalse(fixture.timers.timer.armed)
            }
        }
    }

    private companion object {
        const val WAIT_SECONDS = 10L
    }
}
