package com.sk.devutils.ui.time

import com.sk.devutils.util.time.Chronometer
import com.sk.devutils.util.time.ChronometerUtility
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChronometerPanelTest {
    @Test
    fun buttonsRecordPauseResumeResetAndLoadExamples() {
        SwingUtilities.invokeAndWait {
            var now = 0L
            val watch = Chronometer { now }
            val panel = ChronometerPanel(watch)
            assertFalse(panel.lapButton.isEnabled)
            panel.startButton.doClick(0)
            now = 1_250_000_000
            panel.lapButton.doClick(0)
            assertEquals("00:00:01.250", panel.display.text)
            assertEquals("00:00:01.250", panel.lapTable.getValueAt(0, 1))
            panel.startButton.doClick(0)
            assertEquals("Resume", panel.startButton.text)
            assertFalse(panel.lapButton.isEnabled)
            now += 10_000_000_000
            panel.startButton.doClick(0)
            now += 500_000_000
            panel.lapButton.doClick(0)
            assertEquals("00:00:00.500", panel.lapTable.getValueAt(1, 1))
            panel.resetButton.doClick(0)
            assertEquals("00:00:00.000", panel.display.text)
            assertEquals(0, panel.lapTable.rowCount)
            assertTrue(panel.loadExample(ChronometerUtility().descriptor.examples.single()))
            assertEquals("00:02:03.456", panel.display.text)
            panel.close()
            assertFalse(watch.running)
        }
    }
}
