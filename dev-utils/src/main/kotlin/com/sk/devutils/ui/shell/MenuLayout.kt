package com.sk.devutils.ui.shell

import com.sk.devutils.ui.settings.ShortcutActions

sealed interface MenuSlot {
    data class Item(val actionId: String) : MenuSlot
    data class Toggle(val actionId: String) : MenuSlot
    data class Submenu(val actionId: String) : MenuSlot
    data object Separator : MenuSlot
}

data class MenuSpec(val labelKey: String, val slots: List<MenuSlot>)

object MenuLayout {

    fun standard(): List<MenuSpec> = listOf(
        MenuSpec(
            "menu.file",
            listOf(
                item(ShortcutActions.NEW_TAB),
                item(ShellActionIds.DUPLICATE_TAB),
                MenuSlot.Separator,
                item(ShortcutActions.LOAD_FILE),
                MenuSlot.Submenu(ShellActionIds.OPEN_RECENT),
                MenuSlot.Separator,
                item(ShortcutActions.SAVE_FILE),
                item(ShortcutActions.SAVE_INPUT),
                MenuSlot.Separator,
                item(ShellActionIds.IMPORT_PRESETS),
                item(ShellActionIds.EXPORT_PRESETS),
                MenuSlot.Separator,
                item(ShortcutActions.CLOSE_TAB),
                item(ShellActionIds.CLOSE_OTHER_TABS),
                item(ShellActionIds.CLOSE_ALL_TABS),
                item(ShortcutActions.REOPEN_TAB),
                MenuSlot.Separator,
                item(ShellActionIds.EXIT)
            )
        ),
        MenuSpec(
            "menu.edit",
            listOf(
                item(ShortcutActions.UNDO),
                item(ShortcutActions.REDO),
                MenuSlot.Separator,
                item(ShortcutActions.CUT),
                item(ShortcutActions.COPY),
                item(ShortcutActions.PASTE),
                item(ShortcutActions.SELECT_ALL),
                MenuSlot.Separator,
                item(ShortcutActions.COPY_OUTPUT),
                item(ShellActionIds.CLEAR_INPUT),
                item(ShortcutActions.USE_OUTPUT),
                MenuSlot.Separator,
                item(ShortcutActions.FIND),
                item(ShortcutActions.REPLACE),
                item(ShortcutActions.GO_TO_LINE),
                MenuSlot.Separator,
                item(ShortcutActions.WORD_WRAP)
            )
        ),
        MenuSpec(
            "menu.view",
            listOf(
                item(ShortcutActions.NEXT_TAB),
                item(ShortcutActions.PREVIOUS_TAB),
                item(ShellActionIds.TAB_LIST),
                MenuSlot.Separator,
                item(ShortcutActions.COMMAND_PALETTE),
                MenuSlot.Toggle(ShellActionIds.TOGGLE_CATALOG)
            )
        ),
        MenuSpec(
            "menu.tools",
            listOf(
                item(ShortcutActions.RUN),
                MenuSlot.Toggle(ShellActionIds.AUTO_RUN),
                item(ShellActionIds.PIPELINE),
                MenuSlot.Submenu(ShellActionIds.SEND_OUTPUT),
                MenuSlot.Separator,
                item(ShellActionIds.MCP_START),
                item(ShellActionIds.MCP_STOP),
                item(ShellActionIds.MCP_STATUS)
            )
        ),
        MenuSpec(
            "menu.presets",
            listOf(
                item(ShortcutActions.SAVE_PRESET),
                item(ShellActionIds.SAVE_PRESET_AS),
                item(ShortcutActions.LOAD_PRESET),
                item(ShellActionIds.REVERT_PRESET),
                MenuSlot.Separator,
                item(ShellActionIds.MANAGE_PRESETS),
                item(ShellActionIds.IMPORT_PRESETS),
                item(ShellActionIds.EXPORT_PRESETS)
            )
        ),
        MenuSpec("menu.settings", listOf(item(ShortcutActions.SETTINGS))),
        MenuSpec(
            "menu.help",
            listOf(
                item(ShortcutActions.HELP_UTILITY),
                item(ShellActionIds.GETTING_STARTED),
                item(ShellActionIds.SHORTCUTS),
                item(ShellActionIds.OPEN_LOG_FOLDER),
                MenuSlot.Separator,
                item(ShellActionIds.CHECK_UPDATES),
                item(ShellActionIds.ABOUT_DEVICE),
                item(ShellActionIds.ABOUT)
            )
        )
    )

    fun actionIds(menus: List<MenuSpec>): List<String> = menus.flatMap { menu -> menu.slots.mapNotNull(::actionIdOf) }

    fun actionIdOf(slot: MenuSlot): String? = when (slot) {
        is MenuSlot.Item -> slot.actionId
        is MenuSlot.Toggle -> slot.actionId
        is MenuSlot.Submenu -> slot.actionId
        MenuSlot.Separator -> null
    }

    fun present(slots: List<MenuSlot>, available: (String) -> Boolean): List<MenuSlot> {
        val result = ArrayList<MenuSlot>()
        slots.forEach { slot ->
            val id = actionIdOf(slot)
            when {
                id != null && !available(id) -> Unit
                id == null && (result.isEmpty() || result.last() == MenuSlot.Separator) -> Unit
                else -> result.add(slot)
            }
        }
        while (result.lastOrNull() == MenuSlot.Separator) result.removeAt(result.lastIndex)
        return result
    }

    private fun item(actionId: String): MenuSlot = MenuSlot.Item(actionId)
}
