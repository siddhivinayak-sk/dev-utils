package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityLimitPolicy
import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.shell.ApplicationStatus
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.util.spi.InputKind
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TabRunControllerTest {
    private class FakeUtility(
        category: UtilityCategory = UtilityCategory.ENCODING,
        securityTool: Boolean = false,
        val action: (UtilityRequest) -> UtilityResult
    ) : Utility {
        override val descriptor = UtilityDescriptor(
            id = "fake-" + category.name.lowercase() + if (securityTool) "-security" else "",
            displayName = "Fake",
            category = category,
            summary = "fake",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = securityTool
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult = action(request)

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingView(private val failOnShow: Boolean = false, private val confirm: Boolean = false) : TabRunView {
        val statuses = CopyOnWriteArrayList<ApplicationStatus>()
        val shown = CopyOnWriteArrayList<UtilityResult>()
        val failures = CopyOnWriteArrayList<OutcomeView.Failure>()
        val restored = CopyOnWriteArrayList<HistoryEntry>()
        val confirmations = AtomicInteger()

        @Volatile
        var terminal = CountDownLatch(1)

        override fun runStarted() = Unit

        override fun runFinished() = Unit

        override fun showResult(result: UtilityResult) {
            if (failOnShow) throw IllegalStateException("render failed")
            shown += result
        }

        override fun showFailure(failure: OutcomeView.Failure) {
            failures += failure
        }

        override fun clearFailure() = Unit

        override fun restoreEntry(entry: HistoryEntry) {
            restored += entry
        }

        override fun statusChanged(status: ApplicationStatus) {
            statuses += status
            if (status != ApplicationStatus.WORKING) terminal.countDown()
        }

        override fun confirmLargeInput(inputBytes: Long, limitBytes: Long): Boolean {
            confirmations.incrementAndGet()
            return confirm
        }

        fun awaitTerminal(): ApplicationStatus {
            assertTrue(terminal.await(WAIT_SECONDS, TimeUnit.SECONDS), "operation did not finish")
            terminal = CountDownLatch(1)
            return statuses.last()
        }
    }

    private val logLines = CopyOnWriteArrayList<String>()

    private fun tabFor(utility: Utility) =
        UtilityTab(1, utility, "Fake", "", emptyMap(), "UTF-8", LineEnding.LF)

    private fun input(text: String) = RunInput(text, null, null, emptyMap(), Charsets.UTF_8)

    private fun echo(request: UtilityRequest) =
        UtilityResult(String(request.input).uppercase().toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

    private fun controller(tab: UtilityTab, executor: UtilityExecutor, view: RecordingView) =
        TabRunController(tab, executor, OperationHistory(capacity = 2), view, { it() }, { logLines += it })

    @Test
    fun successUpdatesOutputHistoryAndStatus() {
        val tab = tabFor(FakeUtility(action = ::echo))
        val view = RecordingView()
        UtilityExecutor(workerCount = 1).use { executor ->
            val controller = controller(tab, executor, view)
            assertTrue(controller.run(input("abc")))
            assertEquals(ApplicationStatus.SUCCEEDED, view.awaitTerminal())
            assertEquals("ABC", String(tab.output!!.output))
            assertEquals(listOf(ApplicationStatus.WORKING, ApplicationStatus.SUCCEEDED), view.statuses)
            assertEquals("abc", controller.history.entries().single().input.inputText)
            assertFalse(controller.running)
        }
    }

    @Test
    fun failureKeepsPriorOutputAndSetsFailedUniformlyForEveryToolKind() {
        val kinds = listOf(
            UtilityCategory.ENCODING to false,
            UtilityCategory.CRYPTO to false,
            UtilityCategory.SECURITY to true
        )
        for ((category, securityTool) in kinds) {
            val failNext = AtomicInteger(0)
            val utility = FakeUtility(category, securityTool) { request ->
                if (failNext.get() == 1) throw IllegalStateException("leaked " + String(request.input)) else echo(request)
            }
            val tab = tabFor(utility)
            val view = RecordingView()
            UtilityExecutor(workerCount = 1).use { executor ->
                val controller = controller(tab, executor, view)
                controller.run(input("first"))
                assertEquals(ApplicationStatus.SUCCEEDED, view.awaitTerminal())
                val prior = tab.output
                failNext.set(1)
                controller.run(input("private-content"))
                assertEquals(ApplicationStatus.FAILED, view.awaitTerminal())
                assertSame(prior, tab.output)
                assertEquals(1, view.shown.size)
                assertEquals(1, controller.history.size)
                val notice = view.failures.single().notice
                assertTrue(notice.message.isNotBlank())
                assertTrue(notice.remediation.isNotBlank())
            }
        }
        assertTrue(logLines.isNotEmpty())
        assertTrue(logLines.none { it.contains("private-content") })
    }

    @Test
    fun renderingFailureIsCaughtAndNotRecorded() {
        val tab = tabFor(FakeUtility(action = ::echo))
        val view = RecordingView(failOnShow = true)
        UtilityExecutor(workerCount = 1).use { executor ->
            val controller = controller(tab, executor, view)
            controller.run(input("abc"))
            assertEquals(ApplicationStatus.FAILED, view.awaitTerminal())
            assertNull(tab.output)
            assertEquals(0, controller.history.size)
            assertEquals(1, view.failures.size)
        }
    }

    @Test
    fun resourceLimitPromptsAndResubmitsOnlyWhenConfirmed() {
        val limits = UtilityLimitPolicy(UtilityLimits(4, UtilityLimits.DEFAULT_TIMEOUT_MILLIS))
        UtilityExecutor(limits, workerCount = 1).use { executor ->
            val declinedTab = tabFor(FakeUtility(action = ::echo))
            val declined = RecordingView(confirm = false)
            controller(declinedTab, executor, declined).run(input("too large"))
            assertEquals(ApplicationStatus.READY, declined.awaitTerminal())
            assertEquals(1, declined.confirmations.get())
            assertNull(declinedTab.output)
            val acceptedTab = tabFor(FakeUtility(action = ::echo))
            val accepted = RecordingView(confirm = true)
            controller(acceptedTab, executor, accepted).run(input("too large"))
            assertEquals(ApplicationStatus.SUCCEEDED, accepted.awaitTerminal())
            assertEquals("TOO LARGE", String(acceptedTab.output!!.output))
        }
    }

    @Test
    fun cancelReturnsToReadyWithoutNotice() {
        val started = CountDownLatch(1)
        val utility = FakeUtility { request ->
            started.countDown()
            while (!request.cancellation.cancelled) Thread.sleep(POLL_MILLIS)
            echo(request)
        }
        val tab = tabFor(utility)
        val view = RecordingView()
        UtilityExecutor(workerCount = 1).use { executor ->
            val controller = controller(tab, executor, view)
            controller.run(input("abc"))
            assertTrue(started.await(WAIT_SECONDS, TimeUnit.SECONDS))
            controller.cancel()
            assertEquals(ApplicationStatus.READY, view.awaitTerminal())
            assertTrue(view.failures.isEmpty())
            assertNull(tab.output)
        }
    }

    @Test
    fun submissionFailureIsCaughtByTheBoundary() {
        val tab = tabFor(FakeUtility(action = ::echo))
        val view = RecordingView()
        val executor = UtilityExecutor(workerCount = 1)
        executor.close()
        assertFalse(controller(tab, executor, view).run(input("abc")))
        assertEquals(ApplicationStatus.FAILED, view.awaitTerminal())
        assertEquals(1, view.failures.size)
    }

    @Test
    fun restoreAppliesTheEntryToTheTabModel() {
        val tab = tabFor(FakeUtility(action = ::echo))
        val view = RecordingView()
        UtilityExecutor(workerCount = 1).use { executor ->
            val controller = controller(tab, executor, view)
            controller.run(RunInput("abc", null, null, mapOf("mode" to "x"), Charsets.UTF_8))
            view.awaitTerminal()
            controller.run(input("later"))
            view.awaitTerminal()
            val older = controller.history.entries().last()
            assertTrue(controller.restore(older))
            assertEquals("abc", tab.inputText)
            assertEquals(mapOf("mode" to "x"), tab.options)
            assertSame(older.result, tab.output)
            assertSame(older, view.restored.single())
        }
    }

    private companion object {
        const val WAIT_SECONDS = 10L
        const val POLL_MILLIS = 5L
    }
}
