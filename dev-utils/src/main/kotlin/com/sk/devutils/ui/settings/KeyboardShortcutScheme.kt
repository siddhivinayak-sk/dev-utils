package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.Locale
import javax.swing.KeyStroke

enum class ShortcutCategory(val fallbackLabel: String) {
    APPLICATION("Application"),
    TABS("Tabs"),
    OPERATION("Operation"),
    FILE("File"),
    EDITOR("Editor"),
    DIFF("Diff"),
    PRESETS("Presets");

    val displayName: String
        get() = Messages.textOrNull(LABEL_KEY_PREFIX + name.lowercase(Locale.ROOT)) ?: fallbackLabel

    private companion object {
        const val LABEL_KEY_PREFIX = "shortcut.category."
    }
}

enum class ShortcutModifier { MENU, SHIFT, ALT }

data class ShortcutPlatform(val mac: Boolean, val menuMask: Int) {

    val menuLabel: String
        get() = if ((menuMask and InputEvent.META_DOWN_MASK) != 0) META_LABEL else CTRL_LABEL

    val altLabel: String
        get() = if (mac) MAC_ALT_LABEL else ALT_LABEL

    companion object {
        private const val META_LABEL = "Cmd"
        private const val CTRL_LABEL = "Ctrl"
        private const val MAC_ALT_LABEL = "Option"
        private const val ALT_LABEL = "Alt"

        val MAC: ShortcutPlatform = ShortcutPlatform(true, InputEvent.META_DOWN_MASK)
        val STANDARD: ShortcutPlatform = ShortcutPlatform(false, InputEvent.CTRL_DOWN_MASK)

        fun isMacName(osName: String?): Boolean =
            osName?.lowercase(Locale.ROOT)?.let { it.startsWith("mac") || it.contains("darwin") } ?: false

        fun current(): ShortcutPlatform {
            val mac = isMacName(System.getProperty("os.name"))
            val fallback = if (mac) MAC else STANDARD
            val mask = try {
                Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
            } catch (headless: HeadlessException) {
                return fallback
            }
            return ShortcutPlatform(mac, mask)
        }
    }
}

data class ShortcutEntry(
    val actionId: String,
    val category: ShortcutCategory,
    val keyCode: Int,
    val modifiers: Set<ShortcutModifier>,
    val fallbackLabel: String
) {
    val displayName: String
        get() = Messages.textOrNull(LABEL_KEY_PREFIX + actionId) ?: fallbackLabel

    private companion object {
        const val LABEL_KEY_PREFIX = "shortcut.action."
    }
}

data class ShortcutRow(val category: String, val action: String, val keys: String)

object ShortcutActions {
    const val NEW_TAB: String = "tab.new"
    const val CLOSE_TAB: String = "tab.close"
    const val NEXT_TAB: String = "tab.next"
    const val PREVIOUS_TAB: String = "tab.previous"
    const val RENAME_TAB: String = "tab.rename"
    const val REOPEN_TAB: String = "tab.reopen"
    const val COMMAND_PALETTE: String = "app.commandPalette"
    const val SETTINGS: String = "app.settings"
    const val RUN: String = "operation.run"
    const val LOAD_FILE: String = "file.load"
    const val SAVE_FILE: String = "file.save"
    const val FIND: String = "editor.find"
    const val REPLACE: String = "editor.replace"
    const val GO_TO_LINE: String = "editor.goToLine"
    const val WORD_WRAP: String = "editor.wordWrap"
    const val UNDO: String = "editor.undo"
    const val REDO: String = "editor.redo"
    const val CUT: String = "editor.cut"
    const val COPY: String = "editor.copy"
    const val PASTE: String = "editor.paste"
    const val SELECT_ALL: String = "editor.selectAll"
    const val NEXT_DIFFERENCE: String = "diff.next"
    const val PREVIOUS_DIFFERENCE: String = "diff.previous"
    const val SAVE_PRESET: String = "preset.save"
    const val LOAD_PRESET: String = "preset.load"
    const val SAVE_INPUT: String = "file.saveInput"
    const val COPY_OUTPUT: String = "edit.copyOutput"
    const val USE_OUTPUT: String = "edit.useOutput"
    const val HELP_UTILITY: String = "help.utility"
}

class KeyboardShortcutScheme(val platform: ShortcutPlatform = ShortcutPlatform.current()) {

    val entries: List<ShortcutEntry> = DEFINITIONS

    private val byId: Map<String, ShortcutEntry> = entries.associateBy { it.actionId }

    fun entry(actionId: String): ShortcutEntry? = byId[actionId]

    fun keyStroke(actionId: String): KeyStroke? = entry(actionId)?.let { keyStroke(it) }

    fun keyStroke(entry: ShortcutEntry): KeyStroke = KeyStroke.getKeyStroke(entry.keyCode, modifierMask(entry))

    fun keyText(actionId: String): String? = entry(actionId)?.let { keyText(it) }

    fun modifierMask(entry: ShortcutEntry): Int =
        entry.modifiers.fold(0) { mask, modifier -> mask or maskOf(modifier) }

    fun keyText(entry: ShortcutEntry): String {
        val parts = ArrayList<String>()
        if (ShortcutModifier.MENU in entry.modifiers) parts.add(platform.menuLabel)
        if (ShortcutModifier.SHIFT in entry.modifiers) parts.add(SHIFT_LABEL)
        if (ShortcutModifier.ALT in entry.modifiers) parts.add(platform.altLabel)
        parts.add(keyName(entry.keyCode))
        return parts.joinToString(SEPARATOR)
    }

    fun actionFor(keyStroke: KeyStroke): ShortcutEntry? =
        entries.firstOrNull { keyStroke(it) == keyStroke }

    fun byCategory(): Map<ShortcutCategory, List<ShortcutEntry>> =
        ShortcutCategory.entries.associateWith { category -> entries.filter { it.category == category } }
            .filterValues { it.isNotEmpty() }

    fun rows(): List<ShortcutRow> =
        byCategory().flatMap { (category, items) ->
            items.map { ShortcutRow(category.displayName, it.displayName, keyText(it)) }
        }

    private fun maskOf(modifier: ShortcutModifier): Int = when (modifier) {
        ShortcutModifier.MENU -> platform.menuMask
        ShortcutModifier.SHIFT -> InputEvent.SHIFT_DOWN_MASK
        ShortcutModifier.ALT -> InputEvent.ALT_DOWN_MASK
    }

    companion object {
        private const val SEPARATOR = "+"
        private const val SHIFT_LABEL = "Shift"

        private val KEY_NAMES: Map<Int, String> = mapOf(
            KeyEvent.VK_ENTER to "Enter",
            KeyEvent.VK_PAGE_DOWN to "Page Down",
            KeyEvent.VK_PAGE_UP to "Page Up",
            KeyEvent.VK_COMMA to ",",
            KeyEvent.VK_ESCAPE to "Esc",
            KeyEvent.VK_TAB to "Tab",
            KeyEvent.VK_SPACE to "Space"
        )

        private val menu = setOf(ShortcutModifier.MENU)
        private val menuShift = setOf(ShortcutModifier.MENU, ShortcutModifier.SHIFT)
        private val menuAlt = setOf(ShortcutModifier.MENU, ShortcutModifier.ALT)

        private fun define(
            id: String,
            category: ShortcutCategory,
            keyCode: Int,
            modifiers: Set<ShortcutModifier>,
            label: String
        ): ShortcutEntry = ShortcutEntry(id, category, keyCode, modifiers, label)

        val DEFINITIONS: List<ShortcutEntry> = listOf(
            define(ShortcutActions.COMMAND_PALETTE, ShortcutCategory.APPLICATION, KeyEvent.VK_P, menuShift, "Command Palette"),
            define(ShortcutActions.SETTINGS, ShortcutCategory.APPLICATION, KeyEvent.VK_COMMA, menu, "Settings"),
            define(ShortcutActions.HELP_UTILITY, ShortcutCategory.APPLICATION, KeyEvent.VK_F1, emptySet(), "Help for Current Utility"),
            define(ShortcutActions.NEW_TAB, ShortcutCategory.TABS, KeyEvent.VK_T, menu, "New Tab"),
            define(ShortcutActions.CLOSE_TAB, ShortcutCategory.TABS, KeyEvent.VK_W, menu, "Close Tab"),
            define(ShortcutActions.NEXT_TAB, ShortcutCategory.TABS, KeyEvent.VK_PAGE_DOWN, menu, "Next Tab"),
            define(ShortcutActions.PREVIOUS_TAB, ShortcutCategory.TABS, KeyEvent.VK_PAGE_UP, menu, "Previous Tab"),
            define(ShortcutActions.RENAME_TAB, ShortcutCategory.TABS, KeyEvent.VK_F2, emptySet(), "Rename Tab"),
            define(ShortcutActions.REOPEN_TAB, ShortcutCategory.TABS, KeyEvent.VK_T, menuShift, "Reopen Closed Tab"),
            define(ShortcutActions.RUN, ShortcutCategory.OPERATION, KeyEvent.VK_ENTER, menu, "Run"),
            define(ShortcutActions.LOAD_FILE, ShortcutCategory.FILE, KeyEvent.VK_O, menu, "Open Input File"),
            define(ShortcutActions.SAVE_FILE, ShortcutCategory.FILE, KeyEvent.VK_S, menu, "Save Output As"),
            define(ShortcutActions.SAVE_INPUT, ShortcutCategory.FILE, KeyEvent.VK_S, menuShift, "Save Input As"),
            define(ShortcutActions.FIND, ShortcutCategory.EDITOR, KeyEvent.VK_F, menu, "Find"),
            define(ShortcutActions.REPLACE, ShortcutCategory.EDITOR, KeyEvent.VK_H, menu, "Replace"),
            define(ShortcutActions.GO_TO_LINE, ShortcutCategory.EDITOR, KeyEvent.VK_L, menu, "Go To Line"),
            define(
                ShortcutActions.WORD_WRAP,
                ShortcutCategory.EDITOR,
                KeyEvent.VK_Z,
                setOf(ShortcutModifier.ALT),
                "Toggle Word Wrap"
            ),
            define(ShortcutActions.UNDO, ShortcutCategory.EDITOR, KeyEvent.VK_Z, menu, "Undo"),
            define(ShortcutActions.REDO, ShortcutCategory.EDITOR, KeyEvent.VK_Y, menu, "Redo"),
            define(ShortcutActions.CUT, ShortcutCategory.EDITOR, KeyEvent.VK_X, menu, "Cut"),
            define(ShortcutActions.COPY, ShortcutCategory.EDITOR, KeyEvent.VK_C, menu, "Copy"),
            define(ShortcutActions.PASTE, ShortcutCategory.EDITOR, KeyEvent.VK_V, menu, "Paste"),
            define(ShortcutActions.SELECT_ALL, ShortcutCategory.EDITOR, KeyEvent.VK_A, menu, "Select All"),
            define(ShortcutActions.COPY_OUTPUT, ShortcutCategory.EDITOR, KeyEvent.VK_C, menuShift, "Copy Output"),
            define(ShortcutActions.USE_OUTPUT, ShortcutCategory.EDITOR, KeyEvent.VK_U, menuShift, "Use Output as Input"),
            define(ShortcutActions.NEXT_DIFFERENCE, ShortcutCategory.DIFF, KeyEvent.VK_F7, emptySet(), "Next Difference"),
            define(
                ShortcutActions.PREVIOUS_DIFFERENCE,
                ShortcutCategory.DIFF,
                KeyEvent.VK_F7,
                setOf(ShortcutModifier.SHIFT),
                "Previous Difference"
            ),
            define(ShortcutActions.SAVE_PRESET, ShortcutCategory.PRESETS, KeyEvent.VK_S, menuAlt, "Save Preset"),
            define(ShortcutActions.LOAD_PRESET, ShortcutCategory.PRESETS, KeyEvent.VK_O, menuAlt, "Load Preset")
        )

        fun keyName(keyCode: Int): String {
            KEY_NAMES[keyCode]?.let { return it }
            if (keyCode in KeyEvent.VK_A..KeyEvent.VK_Z || keyCode in KeyEvent.VK_0..KeyEvent.VK_9) {
                return keyCode.toChar().toString()
            }
            if (keyCode in KeyEvent.VK_F1..KeyEvent.VK_F12) return "F" + (keyCode - KeyEvent.VK_F1 + 1)
            return KeyEvent.getKeyText(keyCode)
        }
    }
}
