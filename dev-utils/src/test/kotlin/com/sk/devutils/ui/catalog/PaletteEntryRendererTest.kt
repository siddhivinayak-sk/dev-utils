package com.sk.devutils.ui.catalog

import java.awt.Font
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaletteEntryRendererTest {

    private val renderer = PaletteEntryRenderer()
    private val list = JList<PaletteEntry>()

    private fun render(entry: PaletteEntry): JPanel =
        renderer.getListCellRendererComponent(list, entry, 0, false, false) as JPanel

    private fun labels(panel: JPanel): List<JLabel> =
        (panel.getComponent(0) as JPanel).components.filterIsInstance<JLabel>()

    @Test
    fun `utility rows show a bold name over a smaller category and summary line`() {
        val utility = CatalogSamples.json
        val panel = render(PaletteEntry.UtilityEntry(utility, favorite = false))
        val (name, detail) = labels(panel)
        assertEquals("JSON Formatter", name.text)
        assertEquals("Formatting \u00b7 fake JSON Formatter", detail.text)
        assertTrue(name.font.isBold)
        assertTrue(detail.font.size2D < name.font.size2D)
        assertEquals(Font.PLAIN, detail.font.style)
    }

    @Test
    fun `the accessible name joins name category and summary`() {
        val panel = render(PaletteEntry.UtilityEntry(CatalogSamples.aes, favorite = true))
        assertEquals("AES Cipher, Crypto \u00b7 fake AES Cipher", panel.accessibleContext.accessibleName)
    }

    @Test
    fun `action rows keep a second line with the shortcut or a generic label`() {
        val withShortcut = render(PaletteEntry.ActionEntry(PaletteAction("settings", "Open Settings", "Ctrl+Comma") {}))
        assertEquals("Ctrl+Comma", labels(withShortcut)[1].text)
        val plain = render(PaletteEntry.ActionEntry(PaletteAction("close", "Close Tab") {}))
        assertEquals("Action", labels(plain)[1].text)
        assertEquals("Close Tab, Action", plain.accessibleContext.accessibleName)
    }
}
