package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.AbstractAction
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

class OperationHistoryPanel(
    private val history: OperationHistory,
    private val sensitiveInput: Boolean = false,
    private val onRestore: (HistoryEntry) -> Unit
) : JPanel(BorderLayout()), AutoCloseable {
    private val model = DefaultListModel<HistoryEntry>()
    private val list = JList(model)
    private val emptyLabel = JLabel(Messages.text("history.empty"))
    private val restoreButton = JButton(Messages.text("history.restore"))
    private val clearButton = JButton(Messages.text("history.clear"))
    private val subscription: AutoCloseable

    init {
        ActionButtons.configure(restoreButton, ActionIcons.RESET)
        ActionButtons.configure(clearButton, ActionIcons.CLEAR)
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = EntryRenderer(sensitiveInput)
        list.accessibleContext.accessibleName = Messages.text("tab.history")
        list.addListSelectionListener { updateButtons() }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2 && SwingUtilities.isLeftMouseButton(event)) restoreSelected()
            }
        })
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), RESTORE_KEY)
        list.actionMap.put(RESTORE_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = restoreSelected()
        })
        restoreButton.addActionListener { restoreSelected() }
        clearButton.addActionListener { history.clear() }
        val actions = JPanel(FlowLayout(FlowLayout.LEADING))
        actions.add(restoreButton)
        actions.add(clearButton)
        actions.add(emptyLabel)
        add(actions, BorderLayout.NORTH)
        add(JScrollPane(list), BorderLayout.CENTER)
        subscription = history.addChangeListener { onEventThread(::reload) }
        reload()
    }

    fun selectedEntry(): HistoryEntry? = list.selectedValue

    override fun close() {
        subscription.close()
    }

    private fun reload() {
        val selected = list.selectedValue?.sequence
        model.clear()
        history.entries().forEach(model::addElement)
        if (selected != null) {
            val index = (0 until model.size()).firstOrNull { model[it].sequence == selected }
            if (index != null) list.selectedIndex = index
        }
        emptyLabel.isVisible = model.isEmpty
        updateButtons()
    }

    private fun updateButtons() {
        restoreButton.isEnabled = list.selectedValue != null
        clearButton.isEnabled = !model.isEmpty
    }

    private fun restoreSelected() {
        list.selectedValue?.let(onRestore)
    }

    private fun onEventThread(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    private class EntryRenderer(private val sensitiveInput: Boolean) : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val label = (value as? HistoryEntry)?.let { describe(it, sensitiveInput) } ?: value
            return super.getListCellRendererComponent(list, label, index, isSelected, cellHasFocus)
        }
    }

    companion object {
        private const val RESTORE_KEY = "dev-utils.history.restore"
        private const val SUMMARY_LENGTH = 48
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

        fun describe(entry: HistoryEntry, sensitiveInput: Boolean = false): String {
            val binary = entry.input.binaryInput
            val source = when {
                binary != null -> binary.fileName
                sensitiveInput -> Messages.text("history.entry.hidden")
                else -> summary(entry.input.inputText)
            }
            val line = Messages.text(
                "history.entry",
                TIME_FORMAT.format(entry.recordedAt),
                source,
                entry.result.output.size.toString(),
                entry.elapsedMillis.toString()
            )
            val verdict = entry.result.verdict ?: return line
            val label = Messages.text(if (verdict.valid) "verdict.valid" else "verdict.invalid")
            return Messages.text("history.entry.verdict", line, label)
        }

        private fun summary(text: String): String {
            val flattened = text.replace('\n', ' ').replace('\r', ' ').trim()
            return if (flattened.length <= SUMMARY_LENGTH) flattened else flattened.take(SUMMARY_LENGTH) + "…"
        }
    }
}
