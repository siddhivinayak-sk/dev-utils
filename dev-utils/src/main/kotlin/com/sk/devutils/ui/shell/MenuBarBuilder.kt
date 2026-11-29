package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutPlatform
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JCheckBoxMenuItem
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.KeyStroke
import javax.swing.event.MenuEvent
import javax.swing.event.MenuListener

class ShellAction(
    val actionId: String,
    label: String,
    keyStroke: KeyStroke?,
    private val available: () -> Boolean,
    private val perform: () -> Unit
) : AbstractAction(label) {

    init {
        putValue(ACTION_COMMAND_KEY, actionId)
        if (keyStroke != null) putValue(ACCELERATOR_KEY, keyStroke)
    }

    val shortcut: KeyStroke? get() = getValue(ACCELERATOR_KEY) as? KeyStroke

    var selected: Boolean
        get() = getValue(SELECTED_KEY) == true
        set(value) = putValue(SELECTED_KEY, value)

    fun refresh() {
        isEnabled = available()
    }

    override fun actionPerformed(event: ActionEvent?) {
        refresh()
        if (isEnabled) perform()
    }
}

class MenuBarBuilder(
    private val actions: Map<String, Action>,
    private val submenus: Map<String, JMenu>,
    private val platform: ShortcutPlatform,
    private val layout: List<MenuSpec> = MenuLayout.standard(),
    private val onMenuSelected: () -> Unit = {}
) {

    fun build(): JMenuBar {
        val bar = JMenuBar()
        layout.forEach { spec ->
            val slots = MenuLayout.present(spec.slots) { it in actions || it in submenus }
            if (slots.isNotEmpty()) bar.add(buildMenu(spec, slots))
        }
        return bar
    }

    private fun buildMenu(spec: MenuSpec, slots: List<MenuSlot>): JMenu {
        val menu = JMenu(Messages.text(spec.labelKey))
        if (!platform.mac) mnemonicFor(menu.text)?.let { menu.mnemonic = it }
        menu.addMenuListener(object : MenuListener {
            override fun menuSelected(event: MenuEvent?) = onMenuSelected()

            override fun menuDeselected(event: MenuEvent?) = Unit

            override fun menuCanceled(event: MenuEvent?) = Unit
        })
        slots.forEach { slot ->
            when (slot) {
                is MenuSlot.Item -> menu.add(JMenuItem(actions.getValue(slot.actionId)))
                is MenuSlot.Toggle -> menu.add(JCheckBoxMenuItem(actions.getValue(slot.actionId)))
                is MenuSlot.Submenu -> menu.add(submenus.getValue(slot.actionId))
                MenuSlot.Separator -> menu.addSeparator()
            }
        }
        return menu
    }

    companion object {
        private const val ITEM_KEY_PREFIX = "menu.item."

        fun labelFor(actionId: String, scheme: KeyboardShortcutScheme): String =
            Messages.textOrNull(ITEM_KEY_PREFIX + actionId) ?: scheme.entry(actionId)?.displayName ?: actionId

        fun mnemonicFor(label: String): Int? {
            val first = label.firstOrNull { it.isLetterOrDigit() } ?: return null
            val code = KeyEvent.getExtendedKeyCodeForChar(first.code)
            return if (code == KeyEvent.VK_UNDEFINED) null else code
        }
    }
}
