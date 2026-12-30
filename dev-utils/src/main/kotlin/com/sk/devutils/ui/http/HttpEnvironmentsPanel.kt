package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.EnvVariable
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpEnvironment
import com.sk.devutils.util.http.SecretMasker
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Dimension
import javax.swing.DefaultCellEditor
import javax.swing.DefaultListModel
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JPasswordField
import javax.swing.UIManager
import javax.swing.table.DefaultTableModel

internal class HttpEnvironmentsPanel(private val session: HttpClientSession) : JPanel(BorderLayout()) {
    val navigationPanel = JPanel(BorderLayout()).apply { name = "http.env.navigation" }
    private val names = DefaultListModel<String>()
    private val list = JList(names).apply {
        name = "http.env.list"
        selectionMode = javax.swing.ListSelectionModel.SINGLE_SELECTION
        accessibleContext.accessibleName = Messages.text("http.env.manage")
    }
    private val reveal = JCheckBox(Messages.text("http.reveal"))
    private val rows = object : DefaultTableModel(arrayOf(Messages.text("http.env.variableName"), Messages.text("http.env.variableValue"),
        Messages.text("http.env.variableSecret")), 0) {
        override fun getColumnClass(column: Int): Class<*> = if (column == 2) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(row: Int, column: Int): Boolean = loaded != null
    }
    private val secretEditor = object : DefaultCellEditor(JPasswordField()) {
        override fun getTableCellEditorComponent(table: JTable, value: Any?, selected: Boolean,
            row: Int, column: Int): java.awt.Component {
            return super.getTableCellEditorComponent(table, rows.getValueAt(row, column), selected, row, column)
        }
    }
    private val table = object : JTable(rows) {
        override fun updateUI() {
            super.updateUI()
            setShowGrid(true)
            gridColor = UIManager.getColor("Component.borderColor") ?: gridColor
            intercellSpacing = Dimension(1, 1)
        }

        override fun getValueAt(row: Int, column: Int): Any? {
            val value = super.getValueAt(row, column)
            return if (row in 0 until rows.rowCount && column == 1 && rows.getValueAt(row, 2) == true && !reveal.isSelected)
                SecretMasker.mask(value?.toString().orEmpty()) else value
        }

        override fun getCellEditor(row: Int, column: Int): javax.swing.table.TableCellEditor {
            if (column == 1 && rows.getValueAt(row, 2) == true && !reveal.isSelected) {
                javax.swing.SwingUtilities.updateComponentTreeUI(secretEditor.component)
                return secretEditor
            }
            return super.getCellEditor(row, column)
        }
    }.apply {
        name = "http.env.variables"
        accessibleContext.accessibleName = Messages.text("http.env.manage")
        putClientProperty("terminateEditOnFocusLost", true)
        rowHeight = maxOf(rowHeight, 28)
        fillsViewportHeight = true
        columnModel.getColumn(2).maxWidth = 80
    }
    private val status = JLabel(" ")
    private val heading = HttpUi.heading()
    private val state = HttpUi.stateLabel("http.env.state")
    private val cards = java.awt.CardLayout()
    private val content = JPanel(cards)
    private var loaded: HttpEnvironment? = null
    private var source: HttpEnvironment? = null
    private val selectedActions = mutableListOf<javax.swing.JButton>()
    private var refreshing = false
    private var rendering = false
    private val drafts = mutableMapOf<String, List<EnvVariable>>()

    init {
        val controls = JPanel(WrapLayout(FlowLayout.LEFT))
        val variables = JPanel(WrapLayout(FlowLayout.LEFT))
        fun action(key: String, icon: String, work: () -> Unit) {
            val button = HttpUi.iconButton(key, icon) {
                try {
                    work()
                } catch (failure: IllegalArgumentException) {
                    status.text = HttpUi.failureText(failure)
                } catch (failure: java.io.IOException) {
                    status.text = HttpUi.failureText(failure)
                }
            }
            if (key in setOf("http.env.addVariable", "http.env.deleteVariable")) variables.add(button)
            else controls.add(button)
            if (key != "http.env.new") selectedActions += button
        }
        fun create(name: String, variables: List<EnvVariable>) {
            require(session.environments.environments.none { it.name == name }) { Messages.text("http.env.duplicate") }
            session.environments = session.environments.copy(environments = session.environments.environments +
                HttpEnvironment(name, variables))
            refresh()
            list.setSelectedValue(name, true)
            session.changed()
        }
        action("http.env.new", ActionIcons.ADD) {
            val name = DialogSupport.input(this, Messages.text("http.env.name"), Messages.text("http.env.manage"))
                ?.trim()?.takeIf { it.isNotEmpty() } ?: return@action
            create(name, emptyList())
        }
        action("http.env.save", ActionIcons.SAVE) {
            commitEdits()
            loaded?.name?.let { name -> drafts[name]?.let { throw IllegalArgumentException(Messages.text(issue(normalized(it))!!)) } }
        }
        action("http.env.rename", ActionIcons.RENAME) {
            commitEdits()
            val old = loaded ?: return@action
            val name = DialogSupport.input(this, Messages.text("http.env.name"), Messages.text("http.env.manage"), old.name)
                ?.trim()?.takeIf { it.isNotEmpty() } ?: return@action
            require(session.environments.environments.none { it.name == name && it.name != old.name }) { Messages.text("http.env.duplicate") }
            session.environments = session.environments.copy(environments = session.environments.environments.map {
                if (it.name == old.name) it.copy(name = name) else it
            }, activeName = session.environments.activeName?.let { if (it == old.name) name else it })
            drafts.remove(old.name)?.let { drafts[name] = it }
            loaded = null
            refresh()
            list.setSelectedValue(name, true)
            session.changed()
        }
        action("http.env.clone", ActionIcons.COPY) {
            commitEdits()
            val current = loaded ?: return@action
            val name = DialogSupport.input(this, Messages.text("http.env.name"), Messages.text("http.env.manage"),
                Messages.text("http.env.cloneName", current.name))?.trim()?.takeIf { it.isNotEmpty() } ?: return@action
            create(name, drafts[current.name] ?: current.variables)
        }
        action("http.env.delete", ActionIcons.DELETE) {
            val name = loaded?.name ?: return@action
            if (DialogSupport.confirm(this, Messages.text("http.env.deleteConfirm", name), Messages.text("http.env.manage"),
                    javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE) != javax.swing.JOptionPane.YES_OPTION) return@action
            session.environments = session.environments.copy(environments = session.environments.environments.filterNot { it.name == name },
                activeName = session.environments.activeName?.takeUnless { it == name })
            drafts.remove(name)
            table.cellEditor?.cancelCellEditing()
            loaded = null
            list.clearSelection()
            refresh()
            session.changed()
        }
        action("http.env.addVariable", ActionIcons.ADD) {
            commitEdits()
            rows.addRow(arrayOf<Any>("", "", false))
            table.changeSelection(rows.rowCount - 1, 0, false, false)
            table.editCellAt(rows.rowCount - 1, 0)
            table.editorComponent?.requestFocusInWindow()
        }
        action("http.env.deleteVariable", ActionIcons.DELETE) {
            commitEdits()
            table.selectedRows.sortedDescending().forEach(rows::removeRow)
        }
        variables.add(reveal)
        navigationPanel.add(controls, BorderLayout.NORTH)
        navigationPanel.add(JScrollPane(list), BorderLayout.CENTER)
        val editor = JPanel(BorderLayout())
        editor.add(JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(heading, BorderLayout.CENTER)
                add(state, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(variables, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        editor.add(JScrollPane(table), BorderLayout.CENTER)
        editor.add(status, BorderLayout.SOUTH)
        content.add(JPanel(), EMPTY)
        content.add(editor, EDITOR)
        add(content, BorderLayout.CENTER)
        list.addListSelectionListener { if (!it.valueIsAdjusting && !refreshing) showSelected() }
        table.selectionModel.addListSelectionListener { updateActions() }
        table.addPropertyChangeListener("tableCellEditor") { updateState() }
        rows.addTableModelListener {
            if (!rendering) {
                updateDraft()
                table.repaint()
                updateActions()
            }
        }
        reveal.addActionListener {
            commitEdits()
            table.repaint()
        }
        refresh()
        updateActions()
    }

    fun refresh() {
        val selected = list.selectedValue
        refreshing = true
        names.clear()
        session.environments.environments.forEach { names.addElement(it.name) }
        list.setSelectedValue(selected, true)
        refreshing = false
        val current = session.environments.environments.firstOrNull { it.name == list.selectedValue }
        if (current != source || current?.name != loaded?.name) showSelected()
        drafts.keys.retainAll(session.environments.environments.map { it.name }.toSet())
    }

    private fun showSelected() {
        commitEdits()
        source = session.environments.environments.firstOrNull { it.name == list.selectedValue }
        render(source)
    }

    private fun render(environment: HttpEnvironment?) {
        loaded = environment
        heading.text = environment?.name.orEmpty()
        reveal.isEnabled = environment != null
        rendering = true
        try {
            rows.rowCount = 0
            val variables = environment?.let { drafts[it.name] ?: it.variables }.orEmpty()
            variables.forEach { rows.addRow(arrayOf<Any>(it.name, it.value, it.secret)) }
        } finally {
            rendering = false
        }
        status.text = environment?.let { drafts[it.name] }?.let { Messages.text(issue(normalized(it))!!) } ?: " "
        cards.show(content, if (environment == null) EMPTY else EDITOR)
        updateActions()
        updateState()
    }

    private fun updateState() {
        val name = loaded?.name
        HttpUi.showState(state, when {
            name == null -> HttpUi.SaveState.NONE
            table.isEditing || name in drafts -> HttpUi.SaveState.UNSAVED
            else -> HttpUi.SaveState.SAVED
        })
    }

    fun commitEdits() {
        table.cellEditor?.stopCellEditing()
        updateDraft()
    }

    private fun updateDraft() {
        val name = loaded?.name ?: return
        val variables = editedVariables()
        val problem = issue(normalized(variables))
        if (problem == null) {
            save(normalized(variables))
            drafts.remove(name)
        } else {
            drafts[name] = variables
            status.text = Messages.text(problem)
        }
        updateState()
    }

    private fun normalized(variables: List<EnvVariable>): List<EnvVariable> =
        variables.filter { it.name.isNotBlank() || it.value.isNotEmpty() }.map { it.copy(name = it.name.trim()) }

    private fun issue(variables: List<EnvVariable>): String? = when {
        variables.any { it.name.isEmpty() } -> "http.env.nameRequired"
        variables.map { it.name }.distinct().size != variables.size -> "http.env.duplicateVariable"
        else -> null
    }

    private fun save(variables: List<EnvVariable>) {
        val current = loaded ?: return
        if (variables != source?.variables) {
            session.environments = session.environments.copy(environments = session.environments.environments.map {
                if (it.name == current.name) it.copy(variables = variables) else it
            })
            source = current.copy(variables = variables)
            loaded = source
            session.changed()
        }
        status.text = Messages.text("http.env.saved")
    }

    private fun updateActions() {
        selectedActions.forEach {
            it.isEnabled = loaded != null && (it.name != "http.env.deleteVariable" || table.selectedRowCount > 0)
        }
    }

    private fun editedVariables(): List<EnvVariable> = (0 until rows.rowCount).map { index ->
        EnvVariable(rows.getValueAt(index, 0)?.toString().orEmpty(), rows.getValueAt(index, 1)?.toString().orEmpty(),
            rows.getValueAt(index, 2) == true)
    }

    private companion object {
        const val EMPTY = "empty"
        const val EDITOR = "editor"
    }
}
