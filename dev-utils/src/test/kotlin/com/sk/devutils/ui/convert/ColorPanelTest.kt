package com.sk.devutils.ui.convert

import com.sk.devutils.util.convert.ColorTool
import java.awt.Color
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorPanelTest {
    @Test
    fun textAndChooserStaySynchronizedWithoutLosingAlpha() {
        SwingUtilities.invokeAndWait {
            val panel = ColorPanel()
            panel.input.text = "#33669980"
            assertEquals(Color(51, 102, 153, 128), panel.chooser.color)
            assertTrue(panel.output.text.contains("HEXA: #33669980"))
            panel.input.text = "invalid"
            assertTrue(panel.error.text.isNotBlank())
            assertEquals("", panel.output.text)
            assertEquals(Color(51, 102, 153, 128), panel.chooser.color)
            panel.chooser.color = Color(10, 20, 30, 40)
            assertEquals("#0A141E28", panel.input.text)
            assertTrue(panel.output.text.contains("HEXA: #0A141E28"))
            assertTrue(panel.loadExample(ColorTool().descriptor.examples.single()))
            assertEquals("#33669980", panel.input.text)
        }
    }
}
