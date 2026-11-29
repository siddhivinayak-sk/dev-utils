package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.Insets
import javax.swing.AbstractButton
import javax.swing.Action
import javax.swing.Box
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JToggleButton
import javax.swing.JToolBar

enum class ToolbarKind { BUTTON, TOGGLE, SEPARATOR, SPACER, CUSTOM }

data class ToolbarEntry(
    val id: String,
    val kind: ToolbarKind,
    val icon: String? = null,
    val labelKey: String? = null,
    val shortcutId: String? = null,
    val reserved: Boolean = false
) {
    val label: String? get() = labelKey?.let(Messages::text)
}

object ToolbarSpec {
    const val RUN = "run"
    const val CANCEL = "cancel"
    const val AUTO_RUN = "autoRun"
    const val OPEN_INPUT = "openInput"
    const val SAVE_OUTPUT = "saveOutput"
    const val COPY_OUTPUT = "copyOutput"
    const val USE_AS_INPUT = "useAsInput"
    const val PRESETS = "presets"
    const val INFO = "info"
    const val HELP = "help"

    private const val SEPARATOR_PREFIX = "separator."
    private const val SPACER_PREFIX = "spacer."

    val entries: List<ToolbarEntry> = listOf(
        ToolbarEntry(RUN, ToolbarKind.BUTTON, ActionIcons.RUN, "toolbar.run", ShortcutActions.RUN),
        ToolbarEntry(CANCEL, ToolbarKind.BUTTON, ActionIcons.CANCEL, "toolbar.cancel"),
        ToolbarEntry(SEPARATOR_PREFIX + "run", ToolbarKind.SEPARATOR),
        ToolbarEntry(AUTO_RUN, ToolbarKind.TOGGLE, ActionIcons.AUTO_RUN, "toolbar.autoRun"),
        ToolbarEntry(SEPARATOR_PREFIX + "autoRun", ToolbarKind.SEPARATOR),
        ToolbarEntry(OPEN_INPUT, ToolbarKind.BUTTON, ActionIcons.OPEN, "toolbar.openInput", ShortcutActions.LOAD_FILE),
        ToolbarEntry(SAVE_OUTPUT, ToolbarKind.BUTTON, ActionIcons.SAVE, "toolbar.saveOutput", ShortcutActions.SAVE_FILE),
        ToolbarEntry(COPY_OUTPUT, ToolbarKind.BUTTON, ActionIcons.COPY, "toolbar.copyOutput", ShortcutActions.COPY_OUTPUT),
        ToolbarEntry(USE_AS_INPUT, ToolbarKind.BUTTON, ActionIcons.SWAP, "toolbar.useAsInput", ShortcutActions.USE_OUTPUT),
        ToolbarEntry(SEPARATOR_PREFIX + "io", ToolbarKind.SEPARATOR),
        ToolbarEntry(PRESETS, ToolbarKind.CUSTOM, labelKey = "toolbar.presets"),
        ToolbarEntry(SEPARATOR_PREFIX + "presets", ToolbarKind.SEPARATOR),
        ToolbarEntry(INFO, ToolbarKind.CUSTOM, labelKey = "toolbar.info"),
        ToolbarEntry(SPACER_PREFIX + "help", ToolbarKind.SPACER),
        ToolbarEntry(HELP, ToolbarKind.BUTTON, ActionIcons.HELP, "toolbar.help", ShortcutActions.HELP_UTILITY)
    )

    val buttonIds: List<String>
        get() = entries.filter { it.kind == ToolbarKind.BUTTON && !it.reserved }.map { it.id }

    fun tooltip(label: String, shortcutText: String?): String =
        if (shortcutText == null) label else Messages.text("toolbar.tooltip.shortcut", label, shortcutText)

    fun tooltip(entry: ToolbarEntry, scheme: KeyboardShortcutScheme): String =
        tooltip(entry.label.orEmpty(), entry.shortcutId?.let(scheme::keyText))

    fun build(
        toolBar: JToolBar,
        actions: Map<String, Action>,
        components: Map<String, JComponent>,
        scheme: KeyboardShortcutScheme,
        utilityName: String = ""
    ) {
        toolBar.isFloatable = false
        toolBar.accessibleContext.accessibleName = Messages.text("toolbar.accessible")
        val items = ArrayList<ToolbarEntry>()
        entries.forEach { entry ->
            if (entry.reserved || !present(entry, actions, components)) return@forEach
            val isDivider = entry.kind == ToolbarKind.SEPARATOR
            if (isDivider && (items.isEmpty() || items.last().kind == ToolbarKind.SEPARATOR)) return@forEach
            items += entry
        }
        while (items.isNotEmpty() && items.last().kind == ToolbarKind.SEPARATOR) items.removeAt(items.lastIndex)
        items.forEach { entry ->
            when (entry.kind) {
                ToolbarKind.SEPARATOR -> toolBar.addSeparator()
                ToolbarKind.SPACER -> toolBar.add(Box.createHorizontalGlue())
                ToolbarKind.CUSTOM -> toolBar.add(components.getValue(entry.id))
                ToolbarKind.BUTTON, ToolbarKind.TOGGLE -> toolBar.add(control(entry, actions.getValue(entry.id), scheme, utilityName))
            }
        }
    }

    private fun present(entry: ToolbarEntry, actions: Map<String, Action>, components: Map<String, JComponent>): Boolean =
        when (entry.kind) {
            ToolbarKind.BUTTON, ToolbarKind.TOGGLE -> entry.id in actions
            ToolbarKind.CUSTOM -> entry.id in components
            ToolbarKind.SEPARATOR, ToolbarKind.SPACER -> true
        }

    private fun control(entry: ToolbarEntry, action: Action, scheme: KeyboardShortcutScheme, utilityName: String): AbstractButton {
        val button: AbstractButton = if (entry.kind == ToolbarKind.TOGGLE) JToggleButton(action) else JButton(action)
        val label = entry.label.orEmpty()
        button.name = entry.id
        button.text = if (entry.id == HELP) "" else label
        entry.icon?.let { button.icon = ActionIcons.icon(it) }
        button.margin = Insets(MARGIN_VERTICAL, MARGIN_HORIZONTAL, MARGIN_VERTICAL, MARGIN_HORIZONTAL)
        button.iconTextGap = ICON_GAP
        button.isFocusable = true
        button.accessibleContext.accessibleName = label
        if (entry.id == HELP) {
            button.toolTipText = tooltip(Messages.text("toolbar.help.tooltip", utilityName), entry.shortcutId?.let(scheme::keyText))
        } else if (entry.id != RUN) {
            button.toolTipText = tooltip(entry, scheme)
        }
        return button
    }

    private const val MARGIN_VERTICAL = 3
    private const val MARGIN_HORIZONTAL = 8
    private const val ICON_GAP = 6
}
