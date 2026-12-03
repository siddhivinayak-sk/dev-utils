package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.VersionInfo
import com.sk.devutils.persist.LineEnding
import java.time.Duration
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StatusModelTest {
    private class ManualResetScheduler : StatusResetScheduler {
        val scheduledDelays = mutableListOf<Duration>()
        private val pendingActions = mutableListOf<Pair<() -> Unit, BooleanArray>>()

        override fun schedule(delay: Duration, action: () -> Unit): StatusResetHandle {
            scheduledDelays.add(delay)
            val cancelledFlag = BooleanArray(1)
            pendingActions.add(action to cancelledFlag)
            return StatusResetHandle { cancelledFlag[0] = true }
        }

        fun fireAll(includeCancelled: Boolean = false) {
            val firing = pendingActions.toList()
            pendingActions.clear()
            firing.filter { includeCancelled || !it.second[0] }.forEach { it.first() }
        }
    }

    private val scheduler = ManualResetScheduler()
    private val statusModel = StatusModel("1.1.0", scheduler)

    @Test
    fun notifiedMessageClearsAfterTheMessageDelayAndNewerMessagesWin() {
        statusModel.notify("first")
        assertEquals("first", statusModel.snapshot.message)
        assertEquals(Duration.ofSeconds(3), scheduler.scheduledDelays.last())
        statusModel.notify("second")
        assertEquals("second", statusModel.snapshot.message)
        scheduler.fireAll()
        assertNull(statusModel.snapshot.message)
    }

    @Test
    fun versionIsFormattedAsMajorMinorPatchWithPreRelease() {
        assertEquals("v1.1.0", ApplicationVersionText.format("1.1.0"))
        assertEquals("v2.3.14", ApplicationVersionText.format("v2.3.14"))
        assertEquals("v1.2.3-SNAPSHOT", ApplicationVersionText.format("1.2.3-SNAPSHOT"))
        assertEquals("v1.2.0-rc.1", ApplicationVersionText.format("1.2.0-rc.1"))
        assertEquals("v1.2.0-alpha-2.x", ApplicationVersionText.format("1.2.0-alpha-2.x"))
        assertEquals("v4.1.0", ApplicationVersionText.format("4.1"))
        assertEquals("v7.0.0", ApplicationVersionText.format(" 7 "))
        assertEquals("v0.0.0", ApplicationVersionText.format("unknown"))
        assertEquals("v0.0.0", ApplicationVersionText.format(""))
    }

    @Test
    fun versionInfoSuppliesTheBuildVersion() {
        assertEquals("v${VersionInfo.applicationVersion}", ApplicationVersionText.format(VersionInfo.applicationVersion))
        assertNotEquals("0.0.0", VersionInfo.applicationVersion)
    }

    @Test
    fun startsReadyWithFormattedVersion() {
        assertEquals(ApplicationStatus.READY, statusModel.snapshot.status)
        assertEquals("v1.1.0", statusModel.snapshot.versionLabel)
        assertNull(statusModel.snapshot.activeTab)
        assertNull(statusModel.snapshot.editorContext)
    }

    @Test
    fun succeededAndFailedReturnToReadyAfterFiveSeconds() {
        listOf(ApplicationStatus.SUCCEEDED, ApplicationStatus.FAILED).forEach { finalStatus ->
            statusModel.setStatus(ApplicationStatus.WORKING)
            statusModel.setStatus(finalStatus)
            assertEquals(finalStatus, statusModel.snapshot.status)
            scheduler.fireAll()
            assertEquals(ApplicationStatus.READY, statusModel.snapshot.status)
        }
        assertEquals(listOf(Duration.ofSeconds(5), Duration.ofSeconds(5)), scheduler.scheduledDelays)
    }

    @Test
    fun workingAndReadyDoNotScheduleReset() {
        statusModel.setStatus(ApplicationStatus.WORKING)
        statusModel.setStatus(ApplicationStatus.READY)
        assertTrue(scheduler.scheduledDelays.isEmpty())
    }

    @Test
    fun newOperationCancelsPendingReset() {
        statusModel.setStatus(ApplicationStatus.SUCCEEDED)
        statusModel.setStatus(ApplicationStatus.WORKING)
        scheduler.fireAll(includeCancelled = true)
        assertEquals(ApplicationStatus.WORKING, statusModel.snapshot.status)
    }

    @Test
    fun staleResetDoesNotOverrideNewerResult() {
        statusModel.setStatus(ApplicationStatus.SUCCEEDED)
        statusModel.setStatus(ApplicationStatus.FAILED)
        val observed = mutableListOf<ApplicationStatus>()
        statusModel.addChangeListener { observed.add(it.status) }
        scheduler.fireAll(includeCancelled = true)
        assertEquals(listOf(ApplicationStatus.READY), observed)
    }

    @Test
    fun activeTabAndEditorContextAreTrackedAndCleared() {
        val snapshots = mutableListOf<StatusSnapshot>()
        statusModel.addChangeListener { snapshots.add(it) }
        statusModel.setActiveTab("JSON Formatter", 120, 98)
        statusModel.setEditorContext(3, 7, 5, "UTF-8", LineEnding.CRLF)
        statusModel.setEditorContext(3, 7, 5, "UTF-8", LineEnding.CRLF)
        assertEquals(ActiveTabSummary("JSON Formatter", 120, 98), statusModel.snapshot.activeTab)
        assertEquals(EditorContextSummary(3, 7, 5, "UTF-8", LineEnding.CRLF), statusModel.snapshot.editorContext)
        assertEquals(2, snapshots.size)
        statusModel.clearEditorContext()
        statusModel.clearActiveTab()
        assertNull(statusModel.snapshot.editorContext)
        assertNull(statusModel.snapshot.activeTab)
    }

    @Test
    fun invalidLengthsAndPositionsAreRejected() {
        assertFailsWith<IllegalArgumentException> { statusModel.setActiveTab("Tab", -1, 0) }
        assertFailsWith<IllegalArgumentException> { statusModel.setEditorContext(0, 1, 0, "UTF-8", LineEnding.LF) }
        assertFailsWith<IllegalArgumentException> { statusModel.setEditorContext(1, 1, -1, "UTF-8", LineEnding.LF) }
    }

    @Test
    fun everyStatusHasDistinctColorAndTextLabel() {
        val expectedLabels = mapOf(
            ApplicationStatus.READY to "Ready",
            ApplicationStatus.WORKING to "Working",
            ApplicationStatus.SUCCEEDED to "Succeeded",
            ApplicationStatus.FAILED to "Failed"
        )
        expectedLabels.forEach { (status, label) ->
            assertEquals(label, StatusBarText.statusLabel(status, Locale.ROOT))
            assertEquals("Application status: $label", StatusBarText.statusAccessibleName(status, Locale.ROOT))
        }
        assertEquals(4, ApplicationStatus.entries.map { it.indicatorRgb }.toSet().size)
    }

    @Test
    fun tabAndEditorLabelsShowLengthsCaretSelectionCharsetAndLineEnding() {
        assertEquals(
            "Base64  Input: 12  Output: 16",
            StatusBarText.activeTabLabel(ActiveTabSummary("Base64", 12, 16), Locale.ROOT)
        )
        assertEquals(
            "Ln 4, Col 9  Sel 3  ISO-8859-1  LF",
            StatusBarText.editorContextLabel(EditorContextSummary(4, 9, 3, "ISO-8859-1", LineEnding.LF), Locale.ROOT)
        )
        assertEquals("", StatusBarText.activeTabLabel(null, Locale.ROOT))
        assertEquals("", StatusBarText.editorContextLabel(null, Locale.ROOT))
    }
}
