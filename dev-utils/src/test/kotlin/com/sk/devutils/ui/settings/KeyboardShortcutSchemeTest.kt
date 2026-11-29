package com.sk.devutils.ui.settings

import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyboardShortcutSchemeTest {

    private val standard = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
    private val mac = KeyboardShortcutScheme(ShortcutPlatform.MAC)

    @Test
    fun schemeCoversEveryRequiredAction() {
        val required = listOf(
            ShortcutActions.NEW_TAB,
            ShortcutActions.CLOSE_TAB,
            ShortcutActions.NEXT_TAB,
            ShortcutActions.PREVIOUS_TAB,
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.RUN,
            ShortcutActions.FIND,
            ShortcutActions.REPLACE,
            ShortcutActions.LOAD_FILE,
            ShortcutActions.SAVE_FILE,
            ShortcutActions.SETTINGS
        )
        required.forEach { assertNotNull(standard.entry(it), "missing $it") }
    }

    @Test
    fun actionIdsAndKeyStrokesAreUnique() {
        listOf(standard, mac).forEach { scheme ->
            assertEquals(scheme.entries.size, scheme.entries.map { it.actionId }.toSet().size)
            assertEquals(scheme.entries.size, scheme.entries.map { scheme.keyStroke(it) }.toSet().size)
        }
    }

    @Test
    fun menuModifierFollowsThePlatform() {
        assertEquals(
            KeyStroke.getKeyStroke(KeyEvent.VK_T, InputEvent.CTRL_DOWN_MASK),
            standard.keyStroke(ShortcutActions.NEW_TAB)
        )
        assertEquals(
            KeyStroke.getKeyStroke(KeyEvent.VK_T, InputEvent.META_DOWN_MASK),
            mac.keyStroke(ShortcutActions.NEW_TAB)
        )
        assertEquals("Ctrl+Shift+P", standard.keyText(ShortcutActions.COMMAND_PALETTE))
        assertEquals("Cmd+Shift+P", mac.keyText(ShortcutActions.COMMAND_PALETTE))
        assertEquals("Option+Z", mac.keyText(ShortcutActions.WORD_WRAP))
        assertEquals("Ctrl+Page Down", standard.keyText(ShortcutActions.NEXT_TAB))
        assertEquals("Ctrl+,", standard.keyText(ShortcutActions.SETTINGS))
    }

    @Test
    fun schemeMatchesTheBindingsAlreadyUsedByEditorsAndViews() {
        val ctrl = InputEvent.CTRL_DOWN_MASK
        val expected = mapOf(
            ShortcutActions.FIND to KeyStroke.getKeyStroke(KeyEvent.VK_F, ctrl),
            ShortcutActions.REPLACE to KeyStroke.getKeyStroke(KeyEvent.VK_H, ctrl),
            ShortcutActions.GO_TO_LINE to KeyStroke.getKeyStroke(KeyEvent.VK_L, ctrl),
            ShortcutActions.WORD_WRAP to KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.ALT_DOWN_MASK),
            ShortcutActions.RUN to KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, ctrl),
            ShortcutActions.NEXT_DIFFERENCE to KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0),
            ShortcutActions.PREVIOUS_DIFFERENCE to KeyStroke.getKeyStroke(KeyEvent.VK_F7, InputEvent.SHIFT_DOWN_MASK)
        )
        expected.forEach { (id, stroke) -> assertEquals(stroke, standard.keyStroke(id), id) }
        assertEquals(ShortcutActions.RUN, standard.actionFor(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, ctrl))?.actionId)
        assertNull(standard.actionFor(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0)))
        assertNull(standard.keyStroke("no.such.action"))
    }

    @Test
    fun rowsListEveryEntryWithLocalizedLabels() {
        val rows = standard.rows()
        assertEquals(standard.entries.size, rows.size)
        assertTrue(rows.contains(ShortcutRow("Tabs", "New Tab", "Ctrl+T")))
        assertTrue(rows.contains(ShortcutRow("Diff", "Previous Difference", "Shift+F7")))
        assertTrue(rows.all { it.category.isNotBlank() && it.action.isNotBlank() && it.keys.isNotBlank() })
        assertEquals(ShortcutCategory.entries.toSet(), standard.byCategory().keys)
    }

    @Test
    fun platformDetectionRecognisesMacNames() {
        assertTrue(ShortcutPlatform.isMacName("Mac OS X"))
        assertTrue(ShortcutPlatform.isMacName("Darwin"))
        assertEquals(false, ShortcutPlatform.isMacName("Windows 11"))
        assertEquals(false, ShortcutPlatform.isMacName(null))
        assertEquals("F7", KeyboardShortcutScheme.keyName(KeyEvent.VK_F7))
        assertEquals("Enter", KeyboardShortcutScheme.keyName(KeyEvent.VK_ENTER))
    }

    @Test
    fun defaultBindingsAreUniqueForEveryPlatformVariant() {
        listOf(ShortcutPlatform.STANDARD, ShortcutPlatform.MAC).forEach { platform ->
            val scheme = KeyboardShortcutScheme(platform)
            val byStroke = scheme.entries.groupBy { scheme.keyStroke(it) }
            val clashes = byStroke.filterValues { it.size > 1 }.mapValues { (_, items) -> items.map { it.actionId } }
            assertTrue(clashes.isEmpty(), "shared shortcuts on ${platform.menuLabel}: $clashes")
            val texts = scheme.entries.map { scheme.keyText(it) }
            assertEquals(texts.size, texts.toSet().size)
        }
    }

    @Test
    fun newCommandsAreListedWithTheirShortcuts() {
        val expected = mapOf(
            ShortcutActions.SAVE_INPUT to "Ctrl+Shift+S",
            ShortcutActions.COPY_OUTPUT to "Ctrl+Shift+C",
            ShortcutActions.USE_OUTPUT to "Ctrl+Shift+U",
            ShortcutActions.SAVE_PRESET to "Ctrl+Alt+S",
            ShortcutActions.LOAD_PRESET to "Ctrl+Alt+O",
            ShortcutActions.REOPEN_TAB to "Ctrl+Shift+T"
        )
        val rows = standard.rows().map { it.action to it.keys }
        expected.forEach { (id, keys) ->
            assertEquals(keys, standard.keyText(id), id)
            assertTrue(rows.contains(standard.entry(id)!!.displayName to keys), id)
        }
        assertEquals("Open Input File", standard.entry(ShortcutActions.LOAD_FILE)?.displayName)
        assertEquals("Save Output As", standard.entry(ShortcutActions.SAVE_FILE)?.displayName)
    }
}
