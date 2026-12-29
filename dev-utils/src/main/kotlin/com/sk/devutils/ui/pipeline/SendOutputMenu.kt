package com.sk.devutils.ui.pipeline

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.catalogLabel
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.Utility
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.event.MenuEvent
import javax.swing.event.MenuListener

object SendOutputMenu {

    fun menu(registry: UtilityRegistry, forwarder: OutputForwarder, source: () -> ForwardedOutput?): JMenu {
        val menu = JMenu(Messages.text(MENU_KEY))
        menu.addMenuListener(object : MenuListener {
            override fun menuSelected(event: MenuEvent?) {
                menu.removeAll()
                entries(registry, forwarder, source).forEach { menu.add(it) }
            }

            override fun menuDeselected(event: MenuEvent?) = Unit

            override fun menuCanceled(event: MenuEvent?) = Unit
        })
        return menu
    }

    fun button(registry: UtilityRegistry, forwarder: OutputForwarder, source: () -> ForwardedOutput?): JButton {
        val button = JButton(Messages.text(MENU_KEY))
        ActionButtons.configure(button, ActionIcons.MOVE)
        button.addActionListener {
            val popup = JPopupMenu()
            entries(registry, forwarder, source).forEach { popup.add(it) }
            popup.show(button, 0, button.height)
        }
        return button
    }

    fun menuFor(view: UtilityTabView, registry: UtilityRegistry, forwarder: OutputForwarder): JMenu =
        menu(registry, forwarder) { outputOf(view) }

    fun buttonFor(view: UtilityTabView, registry: UtilityRegistry, forwarder: OutputForwarder): JButton =
        button(registry, forwarder) { outputOf(view) }

    fun outputOf(view: UtilityTabView): ForwardedOutput? {
        val result = view.currentResult
        if (result != null && result.outputKind == OutputKind.BINARY) {
            return ForwardedOutput.Binary(result.output, view.suggestedOutputName())
        }
        val text = view.outputEditor.text
        if (text.isEmpty()) return null
        return ForwardedOutput.Text(text, view.outputEditor.charset.name())
    }

    internal fun entries(
        registry: UtilityRegistry,
        forwarder: OutputForwarder,
        source: () -> ForwardedOutput?
    ): List<JComponent> {
        val current = source() ?: return listOf(JMenuItem(Messages.text(EMPTY_KEY)).apply { isEnabled = false })
        return registry.listedGrouped().filterValues { it.isNotEmpty() }.map { (category, utilities) ->
            JMenu(category.catalogLabel).apply {
                utilities.forEach { utility -> add(itemFor(utility, current, forwarder, source)) }
            }
        }
    }

    private fun itemFor(
        utility: Utility,
        current: ForwardedOutput,
        forwarder: OutputForwarder,
        source: () -> ForwardedOutput?
    ): JMenuItem =
        JMenuItem(utility.descriptor.displayName).apply {
            if (!OutputForwarder.accepts(utility, current)) {
                isEnabled = false
                toolTipText = Messages.text(TEXT_ONLY_KEY)
            }
            addActionListener {
                val output = source() ?: return@addActionListener
                try {
                    forwarder.send(output, utility)
                } catch (failure: RuntimeException) {
                    AppLogger.warn("utility=${utility.descriptor.id} error=${failure.javaClass.name} stage=send-output")
                }
            }
        }

    private const val MENU_KEY = "sendOutput.menu"
    private const val EMPTY_KEY = "sendOutput.empty"
    private const val TEXT_ONLY_KEY = "sendOutput.textOnly"
}
