package com.sk.devutils.ui.time

import com.sk.devutils.util.convert.TimestampTool
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.ui.tab.PreviewRenderer
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTable
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimeZoneTimelinePanelTest {
    private val newYork = ZoneId.of("America/New_York")
    private val losAngeles = ZoneId.of("America/Los_Angeles")
    private val tokyo = ZoneId.of("Asia/Tokyo")

    @Test
    fun `moving a slider synchronizes dates and handles daylight saving gaps`() = onEdt {
        val original = Instant.parse("2024-03-10T06:30:12.123456789Z")
        val panel = panel(original, newYork, losAngeles, tokyo)
        assertEquals(90, panel.sliders.getValue(newYork).value)
        assertEquals(22 * 60 + 30, panel.sliders.getValue(losAngeles).value)
        assertTrue(panel.fields.getValue(losAngeles).text.startsWith("2024-03-09"))
        panel.sliders.getValue(newYork).value = 150
        assertEquals(Instant.parse("2024-03-10T07:30:12.123456789Z"), panel.instant)
        assertEquals(210, panel.sliders.getValue(newYork).value)
        assertEquals(23 * 60 + 30, panel.sliders.getValue(losAngeles).value)
        assertEquals(16 * 60 + 30, panel.sliders.getValue(tokyo).value)
        assertTrue(panel.status.text.contains("gap"))
        panel.sliders.getValue(tokyo).value = 17 * 60
        assertEquals(Instant.parse("2024-03-10T08:00:12.123456789Z"), panel.instant)
        assertEquals(4 * 60, panel.sliders.getValue(newYork).value)
        panel.reset.doClick()
        assertEquals(original, panel.instant)
        assertEquals(90, panel.sliders.getValue(newYork).value)
    }

    @Test
    fun `overlap preserves the current offset when available`() = onEdt {
        val panel = panel(Instant.parse("2024-11-03T06:30:00Z"), newYork, tokyo)
        panel.sliders.getValue(newYork).value = 105
        assertEquals(Instant.parse("2024-11-03T06:45:00Z"), panel.instant)
        assertTrue(panel.fields.getValue(newYork).text.endsWith("-05:00"))
        assertTrue(panel.status.text.contains("twice"))
    }

    @Test
    fun `out of range changes are rejected without desynchronizing sliders`() = onEdt {
        val edge = TimestampTool.MIN_INSTANT
        val extreme = ZoneOffset.ofHours(-18)
        val panel = panel(edge, ZoneOffset.UTC, extreme)
        panel.sliders.getValue(ZoneOffset.UTC).value = 0
        assertEquals(edge, panel.instant)
        assertEquals(18 * 60, panel.sliders.getValue(ZoneOffset.UTC).value)
        assertEquals(0, panel.sliders.getValue(extreme).value)
        assertTrue(panel.status.text.contains("cannot be represented"))

        val latest = TimestampTool.MAX_INSTANT
        val easternExtreme = ZoneOffset.ofHours(18)
        val upperPanel = panel(latest, ZoneOffset.UTC, easternExtreme)
        upperPanel.sliders.getValue(ZoneOffset.UTC).value = 6 * 60
        assertEquals(latest, upperPanel.instant)
        assertEquals(5 * 60 + 59, upperPanel.sliders.getValue(ZoneOffset.UTC).value)
        assertEquals(23 * 60 + 59, upperPanel.sliders.getValue(easternExtreme).value)
        assertTrue(upperPanel.status.text.contains("cannot be represented"))
    }

    @Test
    fun `renderer keeps the original table under the interactive preview`() = onEdt {
        val model = PreviewModel.TimeZoneTimeline(
            Instant.parse("2024-01-01T00:00:00Z"),
            listOf(newYork, tokyo),
            listOf("Input" to "original value")
        )
        val rendered = PreviewRenderer(null).render(model, "", null)
        val split = rendered.component as JSplitPane
        assertTrue(split.topComponent is TimeZoneTimelinePanel)
        val table = (split.bottomComponent as JScrollPane).viewport.view as JTable
        assertEquals("original value", table.getValueAt(0, 1))
        rendered.close()
    }

    private fun panel(instant: Instant, vararg zones: ZoneId) =
        TimeZoneTimelinePanel(PreviewModel.TimeZoneTimeline(instant, zones.toList(), emptyList()))

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }
}
