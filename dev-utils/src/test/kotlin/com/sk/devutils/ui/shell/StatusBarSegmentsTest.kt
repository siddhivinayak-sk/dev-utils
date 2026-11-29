package com.sk.devutils.ui.shell

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.CardLayout
import java.awt.GraphicsEnvironment
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse

class StatusBarSegmentsTest {

    private class NoScheduler : StatusResetScheduler {
        override fun schedule(delay: Duration, action: () -> Unit): StatusResetHandle = StatusResetHandle { }
    }

    private class UpperUtility(id: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id,
            category = UtilityCategory.ENCODING,
            summary = id,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(String(request.input, request.charset).uppercase().toByteArray(), SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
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

    @Test
    fun `preset text shows the key and a bullet marker only when modified`() {
        assertEquals("", StatusBarText.presetLabel(null))
        assertEquals("Preset: Staging", StatusBarText.presetLabel(PresetSegment("Staging", false)))
        assertEquals("Preset: \u2022 Staging", StatusBarText.presetLabel(PresetSegment("Staging", true)))
        assertTrue(StatusBarText.presetAccessibleName(PresetSegment("Staging", true)).contains("modified"))
        assertTrue(StatusBarText.presetAccessibleName(null).isNotBlank())
    }

    @Test
    fun `last run text uses the recorded time and duration`() {
        val at = LocalTime.of(14, 32, 5)
        assertEquals("", StatusBarText.lastRunLabel(null))
        assertEquals("Last run 14:32:05 \u00B7 12 ms", StatusBarText.lastRunLabel(LastRunSummary(at, 12, true)))
        assertEquals("Last run 14:32:05", StatusBarText.lastRunLabel(LastRunSummary(at, null, true)))
        assertEquals("Last run 14:32:05 \u00B7 Failed", StatusBarText.lastRunLabel(LastRunSummary(at, null, false)))
        assertTrue(StatusBarText.lastRunAccessibleName(LastRunSummary(at, 12, true)).contains("14:32:05"))
    }

    @Test
    fun `model keeps preset and last run apart from the active tab and clears them with it`() {
        val model = StatusModel("1.0.0", NoScheduler())
        model.setActiveTab("Base64", 1, 2)
        model.setPreset("Staging", true)
        model.setLastRun(LastRunSummary(LocalTime.NOON, 7, true))
        assertEquals(PresetSegment("Staging", true), model.snapshot.preset)
        assertEquals(7L, model.snapshot.lastRun?.elapsedMillis)
        model.setPreset("  ", false)
        assertNull(model.snapshot.preset)
        model.setPreset("Staging", false)
        model.clearActiveTab()
        assertNull(model.snapshot.preset)
        assertNull(model.snapshot.lastRun)
    }

    @Test
    fun `status bar segments appear, carry tooltips and accessible names, and hide when empty`() = onEdt {
        val bar = StatusBar(StatusModel("1.0.0", NoScheduler()))
        assertFalse(bar.presetLabel.isVisible)
        assertFalse(bar.lastRunLabel.isVisible)
        assertTrue(bar.presetLabel.accessibleContext.accessibleName.isNotBlank())
        assertTrue(bar.lastRunLabel.accessibleContext.accessibleName.isNotBlank())
        bar.setPreset("Staging", true)
        bar.setLastRun(LastRunSummary(LocalTime.of(9, 1, 2), 30, true))
        assertTrue(bar.presetLabel.isVisible)
        assertEquals("Preset: \u2022 Staging", bar.presetLabel.text)
        assertTrue(bar.presetLabel.toolTipText.isNotBlank())
        assertEquals("Last run 09:01:02 \u00B7 30 ms", bar.lastRunLabel.text)
        assertTrue(bar.lastRunLabel.toolTipText.isNotBlank())
        bar.setPreset(null, false)
        assertFalse(bar.presetLabel.isVisible)
    }

    @Test
    fun `switching tabs shows the last run of the active tab and manual runs record it`() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "The status bar follows visible tabs and needs a display")
        val clock = Clock.fixed(Instant.parse("2024-01-02T14:32:05Z"), ZoneOffset.UTC)
        UtilityExecutor(workerCount = 1).use { executor ->
            lateinit var bar: StatusBar
            lateinit var first: UtilityTabView
            lateinit var second: UtilityTabView
            lateinit var cards: JPanel
            lateinit var frame: JFrame
            onEdt {
                bar = StatusBar(StatusModel("1.0.0", NoScheduler()))
                first = UtilityTabView(tabFor("first"), executor, statusBar = bar, clock = clock)
                second = UtilityTabView(tabFor("second"), executor, statusBar = bar, clock = clock)
                cards = JPanel(CardLayout())
                cards.add(first, "first")
                cards.add(second, "second")
                frame = JFrame("StatusBarSegmentsTest")
                frame.contentPane.add(cards)
                frame.setSize(FRAME_WIDTH, FRAME_HEIGHT)
                frame.isVisible = true
                first.publishSummary()
                assertNull(bar.statusModel.snapshot.lastRun)
                assertNull(bar.statusModel.snapshot.preset)
                assertTrue(first.run())
            }
            try {
                awaitIdle { !first.running }
                onEdt {
                    val recorded = bar.statusModel.snapshot.lastRun
                    assertEquals(LocalTime.of(14, 32, 5), recorded?.at)
                    assertTrue(recorded?.succeeded == true)
                    assertTrue(Regex("Last run 14:32:05 \u00B7 \\d+ ms").matches(bar.lastRunLabel.text), bar.lastRunLabel.text)
                    (cards.layout as CardLayout).show(cards, "second")
                    second.publishSummary()
                    assertNull(bar.statusModel.snapshot.lastRun)
                    assertFalse(bar.lastRunLabel.isVisible)
                    (cards.layout as CardLayout).show(cards, "first")
                    first.publishSummary()
                    assertEquals(recorded, bar.statusModel.snapshot.lastRun)
                }
            } finally {
                onEdt {
                    first.close()
                    second.close()
                    frame.dispose()
                }
            }
        }
    }

    private fun tabFor(id: String): UtilityTab {
        val utility = UpperUtility(id)
        return UtilityTab(1, utility, id, "abc", emptyMap(), "UTF-8", LineEnding.LF)
    }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The run did not finish")
    }

    private companion object {
        const val FRAME_WIDTH = 900
        const val FRAME_HEIGHT = 600
        const val WAIT_NANOS = 10_000_000_000L
        const val POLL_MILLIS = 20L
    }
}
