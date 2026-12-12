package com.sk.devutils.ui.shell
import com.sk.devutils.app.McpControlState
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
object ShellActionIds {
    const val EXIT: String = "app.exit"
    const val ABOUT: String = "app.about"
    const val ABOUT_DEVICE: String = "app.aboutDevice"
    const val CHECK_UPDATES: String = "app.checkUpdates"
    const val SHORTCUTS: String = "app.shortcuts"
    const val GETTING_STARTED: String = "help.gettingStarted"
    const val OPEN_LOG_FOLDER: String = "help.openLogFolder"
    const val TOGGLE_CATALOG: String = "view.catalog"
    const val TAB_LIST: String = "tab.list"
    const val DUPLICATE_TAB: String = "tab.duplicate"
    const val CLOSE_OTHER_TABS: String = "tab.closeOthers"
    const val CLOSE_TABS_RIGHT: String = "tab.closeRight"
    const val CLOSE_ALL_TABS: String = "tab.closeAll"
    const val OPEN_RECENT: String = "file.openRecent"
    const val PIPELINE: String = "operation.pipeline"
    const val AUTO_RUN: String = "operation.autoRun"
    const val SEND_OUTPUT: String = "operation.sendOutput"
    const val MCP_START: String = "mcp.start"
    const val MCP_STOP: String = "mcp.stop"
    const val MCP_STATUS: String = "mcp.status"
    const val SAVE_PRESET_AS: String = "preset.saveAs"
    const val REVERT_PRESET: String = "preset.revert"
    const val MANAGE_PRESETS: String = "preset.manage"
    const val IMPORT_PRESETS: String = "preset.import"
    const val EXPORT_PRESETS: String = "preset.export"
    const val CLEAR_INPUT: String = "edit.clearInput"
}
data class ShellContext(
    val utilityCount: Int,
    val tabCount: Int,
    val hasActiveView: Boolean,
    val runEnabled: Boolean,
    val loadEnabled: Boolean,
    val saveEnabled: Boolean,
    val acceptsInput: Boolean = false,
    val mcpState: McpControlState? = null,
    val tabIndex: Int = NO_TAB,
    val closedCount: Int = 0,
    val presetsAvailable: Boolean = false,
    val presetApplied: Boolean = false,
    val presetStoreAvailable: Boolean = false
) {
    val targetsTab: Boolean get() = tabIndex in 0 until tabCount
    companion object {
        const val NO_TAB: Int = -1
        val EMPTY: ShellContext = ShellContext(0, 0, false, false, false, false)
        fun forTab(tabIndex: Int, tabCount: Int, closedCount: Int): ShellContext =
            EMPTY.copy(tabCount = tabCount, tabIndex = tabIndex, closedCount = closedCount)
    }
}
object ShellActionRules {
    private val editorActions: Set<String> = setOf(
        ShortcutActions.FIND,
        ShortcutActions.REPLACE,
        ShortcutActions.GO_TO_LINE,
        ShortcutActions.WORD_WRAP,
        ShortcutActions.UNDO,
        ShortcutActions.REDO,
        ShortcutActions.CUT,
        ShortcutActions.COPY,
        ShortcutActions.PASTE,
        ShortcutActions.SELECT_ALL
    )
    fun isEnabled(actionId: String, context: ShellContext): Boolean = when (actionId) {
        ShortcutActions.NEW_TAB -> context.utilityCount > 0
        ShortcutActions.CLOSE_TAB, ShortcutActions.RENAME_TAB -> context.hasActiveView || context.targetsTab
        ShellActionIds.DUPLICATE_TAB -> context.targetsTab
        ShellActionIds.CLOSE_OTHER_TABS -> context.targetsTab && context.tabCount > 1
        ShellActionIds.CLOSE_TABS_RIGHT -> context.targetsTab && context.tabIndex < context.tabCount - 1
        ShellActionIds.CLOSE_ALL_TABS -> context.tabCount > 0
        ShortcutActions.REOPEN_TAB -> context.closedCount > 0
        ShortcutActions.NEXT_TAB, ShortcutActions.PREVIOUS_TAB -> context.tabCount > 1
        ShellActionIds.TAB_LIST -> context.tabCount > 0
        ShortcutActions.RUN -> context.hasActiveView && context.runEnabled
        ShortcutActions.LOAD_FILE, ShellActionIds.OPEN_RECENT -> context.hasActiveView && context.loadEnabled
        ShortcutActions.SAVE_FILE -> context.hasActiveView && context.saveEnabled
        ShortcutActions.SAVE_INPUT, ShellActionIds.CLEAR_INPUT, ShortcutActions.USE_OUTPUT ->
            context.hasActiveView && context.acceptsInput
        ShortcutActions.COPY_OUTPUT -> context.hasActiveView
        ShellActionIds.AUTO_RUN, ShortcutActions.HELP_UTILITY -> context.hasActiveView
        ShellActionIds.PIPELINE -> context.hasActiveView && context.utilityCount > 0
        ShellActionIds.SEND_OUTPUT -> context.hasActiveView && context.utilityCount > 0
        in editorActions -> context.hasActiveView
        ShellActionIds.MCP_START -> context.mcpState == McpControlState.STOPPED || context.mcpState == McpControlState.FAILED
        ShellActionIds.MCP_STOP -> context.mcpState == McpControlState.STARTING || context.mcpState == McpControlState.RUNNING
        ShellActionIds.MCP_STATUS -> context.mcpState != null
        ShortcutActions.SAVE_PRESET, ShellActionIds.SAVE_PRESET_AS, ShortcutActions.LOAD_PRESET ->
            context.hasActiveView && context.presetsAvailable
        ShellActionIds.REVERT_PRESET -> context.hasActiveView && context.presetsAvailable && context.presetApplied
        ShellActionIds.MANAGE_PRESETS, ShellActionIds.IMPORT_PRESETS, ShellActionIds.EXPORT_PRESETS ->
            context.presetStoreAvailable
        else -> true
    }
    fun newTabUtility(active: Utility?, registry: UtilityRegistry, policy: SessionPolicy): Utility? =
        active ?: registry.find(policy.emptyTabUtilityId) ?: registry.listed().firstOrNull()
}
