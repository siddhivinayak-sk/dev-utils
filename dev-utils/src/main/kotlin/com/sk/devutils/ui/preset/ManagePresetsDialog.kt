package com.sk.devutils.ui.preset

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.Instant
import java.util.UUID
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.RowSorter
import javax.swing.SortOrder
import javax.swing.WindowConstants
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableRowSorter

class PresetTableModel : AbstractTableModel() {

    var rows: List<PresetRow> = emptyList()
        private set

    fun setRows(values: List<PresetRow>) {
        rows = values
        fireTableDataChanged()
    }

    fun rowAt(index: Int): PresetRow = rows[index]

    fun indexOf(id: UUID): Int = rows.indexOfFirst { it.id == id }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = COLUMN_KEYS.size

    override fun getColumnName(column: Int): String = Messages.text(COLUMN_KEYS[column])

    override fun getColumnClass(column: Int): Class<*> =
        if (column == MODIFIED || column == LAST_USED) Instant::class.java else String::class.java

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = false

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val row = rows[rowIndex]
        return when (columnIndex) {
            UTILITY -> row.utilityName
            KEY -> row.key
            DESCRIPTION -> row.description
            MODIFIED -> row.preset.modifiedAt
            LAST_USED -> row.preset.lastUsedAt
            else -> secretsText(row.holdsSecrets)
        }
    }

    fun textAt(rowIndex: Int, columnIndex: Int): String =
        when (val value = getValueAt(rowIndex, columnIndex)) {
            is Instant -> PresetTimes.format(value)
            null -> PresetTimes.format(null)
            else -> value.toString()
        }

    companion object {
        const val UTILITY: Int = 0
        const val KEY: Int = 1
        const val DESCRIPTION: Int = 2
        const val MODIFIED: Int = 3
        const val LAST_USED: Int = 4
        const val SECRETS: Int = 5

        private val COLUMN_KEYS = listOf(
            "preset.manage.column.utility",
            "preset.manage.column.key",
            "preset.manage.column.description",
            "preset.manage.column.modified",
            "preset.manage.column.lastUsed",
            "preset.manage.column.secrets"
        )

        fun secretsText(holdsSecrets: Boolean): String =
            Messages.text(if (holdsSecrets) "preset.manage.secrets.yes" else "preset.manage.secrets.no")
    }
}

class ManagePresetsDialog(
    owner: Window?,
    val controller: ManagePresetsController
) : JDialog(owner, Messages.text("preset.manage.title"), ModalityType.APPLICATION_MODAL) {

    val model = PresetTableModel()
    val table = JTable(model)
    val filterField = JTextField(FILTER_COLUMNS)
    val statusLabel = JLabel(" ")
    private val sorter = TableRowSorter(model)
    private var syncing = false

    val openAction: Action = dialogAction("preset.manage.open", "preset.manage.open.tooltip") { openSelected() }
    val renameAction: Action = dialogAction("preset.manage.rename", "preset.manage.rename.tooltip") {
        selectedRows().singleOrNull()?.let(controller::rename)
    }
    val duplicateAction: Action = dialogAction("preset.manage.duplicate", "preset.manage.duplicate.tooltip") {
        selectedRows().singleOrNull()?.let(controller::duplicate)
    }
    val deleteAction: Action = dialogAction("preset.manage.delete", "preset.manage.delete.tooltip") {
        controller.delete(selectedRows())
    }
    val exportAction: Action = dialogAction("preset.manage.export", "preset.manage.export.tooltip") {
        controller.exportSelected(selectedRows())
    }
    val importAction: Action = dialogAction("preset.manage.import", "preset.manage.import.tooltip") {
        controller.importPresets()
    }
    private val closeAction: Action = dialogAction("preset.manage.close", "preset.manage.close.tooltip") { dispose() }

    init {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        controller.parent = this
        configureTable()
        configureFilter()
        controller.addListener { sync() }
        addWindowListener(object : WindowAdapter() {
            override fun windowClosed(event: WindowEvent?) = controller.close()
        })
        contentPane = buildContent()
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CLOSE_KEY)
        rootPane.actionMap.put(CLOSE_KEY, closeAction)
        sync()
        pack()
        DialogSupport.prepare(this, owner, rootPane.defaultButton)
    }

    fun selectedRows(): List<PresetRow> =
        table.selectedRows.map { model.rowAt(table.convertRowIndexToModel(it)) }

    fun select(ids: Collection<UUID>) {
        table.clearSelection()
        ids.forEach { id ->
            val modelIndex = model.indexOf(id)
            if (modelIndex < 0) return@forEach
            val viewIndex = table.convertRowIndexToView(modelIndex)
            if (viewIndex >= 0) table.addRowSelectionInterval(viewIndex, viewIndex)
        }
        table.selectedRow.takeIf { it >= 0 }?.let { table.scrollRectToVisible(table.getCellRect(it, 0, true)) }
        updateActions()
    }

    private fun configureTable() {
        table.rowSorter = sorter
        sorter.sortKeys = listOf(
            RowSorter.SortKey(PresetTableModel.UTILITY, SortOrder.ASCENDING),
            RowSorter.SortKey(PresetTableModel.KEY, SortOrder.ASCENDING)
        )
        table.selectionModel.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        table.fillsViewportHeight = true
        table.setDefaultRenderer(Instant::class.java, TimeRenderer())
        table.accessibleContext.accessibleName = Messages.text("preset.manage.table.accessible")
        table.selectionModel.addListSelectionListener { event -> if (!event.valueIsAdjusting && !syncing) updateActions() }
        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2 && table.rowAtPoint(event.point) >= 0) openSelected()
            }
        })
        bindTableKey(KeyEvent.VK_ENTER, OPEN_KEY, openAction)
        bindTableKey(KeyEvent.VK_DELETE, DELETE_KEY, deleteAction)
        bindTableKey(KeyEvent.VK_F2, RENAME_KEY, renameAction)
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), NO_ACTION)
    }

    private fun configureFilter() {
        filterField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("preset.manage.filter.placeholder"))
        filterField.accessibleContext.accessibleName = Messages.text("preset.manage.filter.accessible")
        filterField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = controller.filterBy(filterField.text)

            override fun removeUpdate(event: DocumentEvent) = controller.filterBy(filterField.text)

            override fun changedUpdate(event: DocumentEvent) = Unit
        })
    }

    private fun bindTableKey(keyCode: Int, name: String, action: Action) {
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(keyCode, 0), name)
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyCode, 0), name)
        table.actionMap.put(name, action)
    }

    private fun buildContent(): JComponent {
        val filterLabel = JLabel(Messages.text("preset.manage.filter")).apply { labelFor = filterField }
        val filterRow = JPanel(BorderLayout(GAP, 0))
        filterRow.add(filterLabel, BorderLayout.WEST)
        filterRow.add(filterField, BorderLayout.CENTER)
        val scroll = JScrollPane(table)
        scroll.preferredSize = Dimension(TABLE_WIDTH, TABLE_HEIGHT)
        val actions = JPanel(GridLayout(0, 1, 0, GAP))
        listOf(openAction, renameAction, duplicateAction, deleteAction, exportAction, importAction)
            .forEach { actions.add(JButton(it)) }
        val side = JPanel(BorderLayout())
        side.add(actions, BorderLayout.NORTH)
        val footer = JPanel(BorderLayout())
        footer.add(statusLabel, BorderLayout.CENTER)
        val closeButton = JButton(closeAction)
        rootPane.defaultButton = closeButton
        footer.add(JPanel(FlowLayout(FlowLayout.TRAILING, 0, 0)).apply { add(closeButton) }, BorderLayout.EAST)
        val content = JPanel(BorderLayout(GAP * 2, GAP * 2))
        content.border = BorderFactory.createEmptyBorder(GAP * 3, GAP * 3, GAP * 3, GAP * 3)
        content.add(filterRow, BorderLayout.NORTH)
        content.add(scroll, BorderLayout.CENTER)
        content.add(side, BorderLayout.EAST)
        content.add(footer, BorderLayout.SOUTH)
        return content
    }

    private fun openSelected() {
        val rows = selectedRows()
        if (rows.isEmpty() || controller.busy) return
        if (controller.open(rows) > 0) dispose()
    }

    private fun sync() {
        val shown = controller.shown
        val focus = controller.focusId?.takeIf { id -> shown.any { it.id == id } }
        if (focus != null) controller.consumeFocus()
        val keep = focus?.let(::listOf) ?: selectedRows().map(PresetRow::id)
        if (shown != model.rows) {
            syncing = true
            try {
                model.setRows(shown)
                select(keep)
            } finally {
                syncing = false
            }
        } else if (keep.isNotEmpty() && keep != selectedRows().map(PresetRow::id)) {
            select(keep)
        }
        statusLabel.text = status(shown.size)
        cursor = if (controller.busy) Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) else Cursor.getDefaultCursor()
        updateActions()
    }

    private fun status(shown: Int): String {
        val total = controller.rows.size
        return when {
            controller.busy -> Messages.text("preset.manage.busy")
            controller.message != null -> controller.message.orEmpty()
            shown == total -> Messages.text("preset.manage.count", total)
            else -> Messages.text("preset.manage.count.filtered", shown, total)
        }
    }

    private fun updateActions() {
        val count = table.selectedRowCount
        val idle = !controller.busy
        val transfer = controller.transfer != null
        openAction.isEnabled = idle && count > 0
        renameAction.isEnabled = idle && count == 1
        duplicateAction.isEnabled = idle && count == 1
        deleteAction.isEnabled = idle && count > 0
        exportAction.isEnabled = idle && transfer && count > 0
        importAction.isEnabled = idle && transfer
    }

    private fun dialogAction(labelKey: String, tooltipKey: String, perform: () -> Unit): Action =
        object : AbstractAction(Messages.text(labelKey)) {
            init {
                putValue(SHORT_DESCRIPTION, Messages.text(tooltipKey))
            }

            override fun actionPerformed(event: ActionEvent?) {
                if (isEnabled) perform()
            }
        }

    private class TimeRenderer : DefaultTableCellRenderer() {
        override fun setValue(value: Any?) {
            text = PresetTimes.format(value as? Instant)
        }
    }

    companion object {
        private const val GAP = 4
        private const val FILTER_COLUMNS = 30
        private const val TABLE_WIDTH = 760
        private const val TABLE_HEIGHT = 320
        private const val CLOSE_KEY = "dev-utils.preset.manage.close"
        private const val OPEN_KEY = "dev-utils.preset.manage.open"
        private const val DELETE_KEY = "dev-utils.preset.manage.delete"
        private const val RENAME_KEY = "dev-utils.preset.manage.rename"
        private const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        private const val NO_ACTION = "none"

        fun show(owner: Window?, controller: ManagePresetsController) {
            val dialog = ManagePresetsDialog(owner, controller)
            controller.refresh()
            dialog.setLocationRelativeTo(owner)
            dialog.isVisible = true
        }
    }
}
