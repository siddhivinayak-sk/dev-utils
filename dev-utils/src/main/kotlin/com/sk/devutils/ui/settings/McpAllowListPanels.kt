package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.WrapLayout
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.ListSelectionModel

abstract class AllowListPanel(
    private val keyPrefix: String,
    private val normalize: (String) -> String?,
    private val onChange: (List<String>) -> Unit
) : JPanel(BorderLayout(GAP, GAP)) {

    private val model = DefaultListModel<String>()
    private val list = JList(model)
    private val input = JTextField(INPUT_COLUMNS)
    private val addButton = JButton(Messages.text("$keyPrefix.add"))
    private val removeButton = JButton(Messages.text("$keyPrefix.remove"))
    private val warning = JLabel(" ")
    private var updating = false

    protected val buttons = JPanel(WrapLayout(FlowLayout.LEADING, GAP, GAP / 2))

    init {
        border = BorderFactory.createTitledBorder(Messages.text("$keyPrefix.title"))
        list.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        list.visibleRowCount = VISIBLE_ROWS
        list.accessibleContext.accessibleName = Messages.text("$keyPrefix.title")
        input.accessibleContext.accessibleName = Messages.text("$keyPrefix.input")
        input.toolTipText = Messages.text("$keyPrefix.hint")
        removeButton.isEnabled = false
        buttons.add(input)
        buttons.add(addButton)
        buttons.add(removeButton)
        val south = JPanel(BorderLayout())
        south.add(buttons, BorderLayout.NORTH)
        south.add(warning, BorderLayout.SOUTH)
        add(JLabel(Messages.text("$keyPrefix.note")), BorderLayout.NORTH)
        add(JScrollPane(list), BorderLayout.CENTER)
        add(south, BorderLayout.SOUTH)
        addButton.addActionListener { addTyped() }
        input.addActionListener { addTyped() }
        removeButton.addActionListener { removeSelected() }
        list.addListSelectionListener { removeButton.isEnabled = !list.isSelectionEmpty }
        refreshWarning()
    }

    val entries: List<String> get() = model.elements().toList()

    fun setEntries(values: List<String>) {
        if (values == entries) return
        updating = true
        try {
            model.clear()
            values.forEach { model.addElement(it) }
        } finally {
            updating = false
        }
        refreshWarning()
    }

    fun addEntry(raw: String): Boolean {
        val value = normalize(raw)
        if (value == null) {
            warning.text = Messages.text("$keyPrefix.invalid")
            return false
        }
        if (value in entries) return false
        model.addElement(value)
        changed()
        return true
    }

    fun removeEntries(values: Collection<String>) {
        values.forEach { model.removeElement(it) }
        changed()
    }

    private fun addTyped() {
        if (addEntry(input.text)) input.text = ""
    }

    private fun removeSelected() {
        removeEntries(list.selectedValuesList)
    }

    private fun changed() {
        refreshWarning()
        if (!updating) onChange(entries)
    }

    private fun refreshWarning() {
        warning.text = if (model.isEmpty) Messages.text("$keyPrefix.empty") else " "
    }

    private companion object {
        const val GAP = 6
        const val INPUT_COLUMNS = 28
        const val VISIBLE_ROWS = 4
    }
}

class FileAllowListPanel(
    onChange: (List<String>) -> Unit,
    private val chooseDirectory: (Component) -> String? = McpSelectorDialogs::chooseDirectory
) : AllowListPanel("settings.mcp.files", McpToolSelectorModel::normalizeDirectory, onChange) {

    private val browse = JButton(Messages.text("settings.mcp.files.browse"))

    init {
        browse.addActionListener { chooseDirectory(this)?.let { addEntry(it) } }
        buttons.add(browse)
    }
}

class HostAllowListPanel(onChange: (List<String>) -> Unit) :
    AllowListPanel("settings.mcp.hosts", McpToolSelectorModel::normalizeHost, onChange)

internal object McpSelectorDialogs {
    fun chooseDirectory(parent: Component): String? {
        val chooser = AppFileChooser()
        chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        chooser.dialogTitle = Messages.text("settings.mcp.files.chooser")
        return if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.absolutePath else null
    }

    fun confirm(parent: Component, message: String, title: String): Boolean =
        DialogSupport.confirm(parent, message, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) ==
            JOptionPane.OK_OPTION
}
