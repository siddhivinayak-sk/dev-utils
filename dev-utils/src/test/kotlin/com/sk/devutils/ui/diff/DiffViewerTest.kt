package com.sk.devutils.ui.diff

import com.sk.devutils.util.compare.DiffGranularity
import com.sk.devutils.util.compare.DiffOutcome
import com.sk.devutils.util.compare.DiffRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DiffViewerTest {
    private val direct = Executor { it.run() }

    @Test
    fun comparisonReportsCountsAndNavigatesDifferences() {
        val outcomes = CopyOnWriteArrayList<DiffOutcome>()
        lateinit var viewer: DiffViewer
        onEdt {
            viewer = DiffViewer(runner = DiffRunner(direct))
            viewer.addOutcomeListener { outcome, _ -> outcomes.add(outcome) }
            viewer.compare("same\nold\nsame\ngone\nend", "same\nnew\nsame\nend\nadded\nmore")
        }
        onEdt {
            assertEquals(1, viewer.report.changed)
            assertEquals(1, viewer.report.removed)
            assertEquals(2, viewer.report.added)
            assertEquals(3, viewer.differenceCount)
            assertFalse(viewer.previousDifference())
            assertTrue(viewer.nextDifference())
            assertTrue(viewer.nextDifference())
            assertTrue(viewer.nextDifference())
            assertFalse(viewer.nextDifference())
            assertEquals(2, viewer.currentDifference)
            viewer.viewMode = DiffViewMode.INLINE
            assertTrue(viewer.previousDifference())
            viewer.options = viewer.options.copy(granularity = DiffGranularity.WORD, ignoreCase = true)
        }
        onEdt {
            assertEquals(DiffViewer.NO_DIFFERENCE, viewer.currentDifference)
            assertEquals(2, outcomes.size)
            assertIs<DiffOutcome.Completed>(outcomes.last())
            viewer.close()
        }
    }

    @Test
    fun timedOutComparisonProducesNoticeWithRemediation() {
        val notices = CopyOnWriteArrayList<String>()
        lateinit var viewer: DiffViewer
        onEdt {
            viewer = DiffViewer(runner = DiffRunner(Executor { }))
            viewer.operationTimeoutMillis = 20L
            viewer.addOutcomeListener { outcome, notice ->
                assertIs<DiffOutcome.TimedOut>(outcome)
                notices.add(assertNotNull(notice).remediation)
            }
            viewer.compare("a", "b")
            assertTrue(viewer.comparing)
        }
        val deadline = System.nanoTime() + 5_000_000_000L
        while (notices.isEmpty() && System.nanoTime() < deadline) {
            onEdt { }
            Thread.sleep(10L)
        }
        assertEquals(1, notices.size)
        assertTrue(notices.single().isNotBlank())
        onEdt {
            assertFalse(viewer.comparing)
            viewer.close()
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
