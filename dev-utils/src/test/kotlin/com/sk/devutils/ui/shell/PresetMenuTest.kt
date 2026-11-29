package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.settings.ShortcutPlatform
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.Locale
import javax.swing.KeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresetMenuTest {

    @Test
    fun `presets menu sits between tools and settings with the items in order`() {
        val menus = MenuLayout.standard()
        val keys = menus.map { it.labelKey }
        assertEquals(keys.indexOf("menu.tools") + 1, keys.indexOf("menu.presets"))
        assertEquals(keys.indexOf("menu.presets") + 1, keys.indexOf("menu.settings"))
        val presets = menus.single { it.labelKey == "menu.presets" }.slots
        assertEquals(
            listOf(
                MenuSlot.Item(ShortcutActions.SAVE_PRESET),
                MenuSlot.Item(ShellActionIds.SAVE_PRESET_AS),
                MenuSlot.Item(ShortcutActions.LOAD_PRESET),
                MenuSlot.Item(ShellActionIds.REVERT_PRESET),
                MenuSlot.Separator,
                MenuSlot.Item(ShellActionIds.MANAGE_PRESETS),
                MenuSlot.Item(ShellActionIds.IMPORT_PRESETS),
                MenuSlot.Item(ShellActionIds.EXPORT_PRESETS)
            ),
            presets
        )
        val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        val labels = presets.mapNotNull(MenuLayout::actionIdOf).map { MenuBarBuilder.labelFor(it, scheme) }
        assertEquals(
            listOf(
                "Save Preset",
                "Save Preset As...",
                "Load Preset...",
                "Revert to Preset",
                "Manage Presets...",
                "Import Presets...",
                "Export Presets..."
            ),
            labels
        )
        assertTrue(Messages.contains(Locale.ROOT, "menu.presets"))
    }

    @Test
    fun `preset shortcuts use menu and alt on every platform`() {
        val standard = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        val mac = KeyboardShortcutScheme(ShortcutPlatform.MAC)
        val ctrlAlt = InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK
        assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_S, ctrlAlt), standard.keyStroke(ShortcutActions.SAVE_PRESET))
        assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_O, ctrlAlt), standard.keyStroke(ShortcutActions.LOAD_PRESET))
        assertEquals("Ctrl+Alt+S", standard.keyText(ShortcutActions.SAVE_PRESET))
        assertEquals("Ctrl+Alt+O", standard.keyText(ShortcutActions.LOAD_PRESET))
        assertEquals("Cmd+Option+S", mac.keyText(ShortcutActions.SAVE_PRESET))
        assertEquals("Presets", standard.entry(ShortcutActions.LOAD_PRESET)?.category?.displayName)
    }

    @Test
    fun `preset commands follow the active view and the store`() {
        val ready = ShellContext.EMPTY.copy(hasActiveView = true, presetsAvailable = true)
        val commands = listOf(ShortcutActions.SAVE_PRESET, ShellActionIds.SAVE_PRESET_AS, ShortcutActions.LOAD_PRESET)
        commands.forEach { id ->
            assertTrue(ShellActionRules.isEnabled(id, ready), id)
            assertFalse(ShellActionRules.isEnabled(id, ready.copy(presetsAvailable = false)), id)
            assertFalse(ShellActionRules.isEnabled(id, ready.copy(hasActiveView = false)), id)
        }
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.REVERT_PRESET, ready))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.REVERT_PRESET, ready.copy(presetApplied = true)))
        val transfers = listOf(ShellActionIds.IMPORT_PRESETS, ShellActionIds.EXPORT_PRESETS)
        transfers.forEach { id ->
            assertTrue(ShellActionRules.isEnabled(id, ShellContext.EMPTY.copy(presetStoreAvailable = true)), id)
            assertFalse(ShellActionRules.isEnabled(id, ready), id)
        }
    }

    @Test
    fun `manage presets needs only the preset store`() {
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.MANAGE_PRESETS, ShellContext.EMPTY))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.MANAGE_PRESETS, ShellContext.EMPTY.copy(presetStoreAvailable = true)))
    }
}
