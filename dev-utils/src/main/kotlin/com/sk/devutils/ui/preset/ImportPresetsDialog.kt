package com.sk.devutils.ui.preset

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.DefaultCellEditor
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.UIManager
import javax.swing.WindowConstants
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

class ImportTableModel(private val preview: ImportPreview) : AbstractTableModel() {

    val rows: List<ImportRow> get() = preview.rows

    fun refresh() {
        if (rows.isNotEmpty()) fireTableRowsUpdated(0, rows.lastIndex)
    }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = COLUMN_KEYS.size

    override fun getColumnName(column: Int): String = Messages.text(COLUMN_KEYS[column])

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean =
        columnIndex == ACTION && rows[rowIndex].editable && !preview.busy

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            UTILITY -> row.utilityName
            KEY -> row.key
            STATUS -> statusText(row.status)
            ACTION -> row.action
            else -> detailText(row)
        }
    }

    fun textAt(rowIndex: Int, columnIndex: Int): String {
        val value = getValueAt(rowIndex, columnIndex)
        return if (value is ImportAction) preview.actionText(rows[rowIndex], value) else value.toString()
    }

    override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
        if (columnIndex != ACTION || value !is ImportAction) return
        preview.setAction(rows[rowIndex], value)
    }

    companion object {
        const val UTILITY: Int = 0
        const val KEY: Int = 1
        const val STATUS: Int = 2
        const val ACTION: Int = 3
        const val DETAILS: Int = 4

        private const val LIST_SEPARATOR = ", "

        private val COLUMN_KEYS = listOf(
            "preset.manage.column.utility",
            "preset.manage.column.key",
            "preset.import.column.status",
            "preset.import.column.action",
            "preset.import.column.details"
        )

        fun statusText(status: ImportStatus): String = when (status) {
            ImportStatus.NEW -> Messages.text("preset.import.status.new")
            ImportStatus.CONFLICT -> Messages.text("preset.import.status.conflict")
            ImportStatus.UNKNOWN_UTILITY -> Messages.text("preset.import.status.unknown")
            ImportStatus.INVALID -> Messages.text("preset.import.status.invalid")
        }

        fun detailText(row: ImportRow): String {
            val parts = ArrayList<String>()
            row.reason?.let { parts += it }
            if (row.skipped.isNotEmpty()) {
                parts += Messages.text("preset.import.detail.defaults", row.skipped.joinToString(LIST_SEPARATOR) { it.label })
            }
            if (row.excludedSecretRoles.isNotEmpty()) {
                parts += Messages.text("preset.import.detail.excluded", row.excludedSecretRoles.size)
            }
            row.existing?.let { parts += Messages.text("preset.import.detail.existing", PresetTimes.format(it.preset.modifiedAt)) }
            return parts.joinToString(" ")
        }
    }
}

class ImportPresetsDialog(
    owner: Window?,
    val preview: ImportPreview
) : JDialog(owner, Messages.text("preset.import.title"), ModalityType.APPLICATION_MODAL) {

    val model = ImportTableModel(preview)
    val table = JTable(model)
    val overviewLabel = JLabel(overview())
    val messageLabel = JLabel(" ")

    val importAction: Action = dialogAction("preset.import.ok", "preset.import.ok.tooltip") { preview.importNow(this) }
    private val cancelAction: Action = dialogAction("preset.import.cancel", "preset.import.cancel.tooltip") { close() }

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        configureTable()
        overviewLabel.accessibleContext.accessibleName = Messages.text("preset.import.overview.accessible")
        messageLabel.accessibleContext.accessibleName = Messages.text("preset.import.message.accessible")
        messageLabel.foreground = UIManager.getColor(ERROR_COLOR_KEY) ?: Color.RED
        preview.addListener { sync() }
        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent?) = close()
        })
        contentPane = buildContent()
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CANCEL_KEY)
        rootPane.actionMap.put(CANCEL_KEY, cancelAction)
        sync()
        pack()
        DialogSupport.prepare(this, owner, rootPane.defaultButton)
    }

    private fun configureTable() {
        table.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        table.fillsViewportHeight = true
        table.rowHeight = maxOf(table.rowHeight, ROW_HEIGHT)
        table.accessibleContext.accessibleName = Messages.text("preset.import.table.accessible")
        table.columnModel.getColumn(ImportTableModel.ACTION).cellEditor = ActionEditor()
        table.columnModel.getColumn(ImportTableModel.ACTION).cellRenderer = ActionRenderer()
        table.columnModel.getColumn(ImportTableModel.DETAILS).preferredWidth = DETAILS_WIDTH
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), NO_ACTION)
    }

    private fun buildContent(): JComponent {
        val scroll = JScrollPane(table)
        scroll.preferredSize = Dimension(TABLE_WIDTH, TABLE_HEIGHT)
        val header = JPanel(GridLayout(0, 1, 0, GAP))
        header.add(overviewLabel)
        notes().forEach { note ->
            header.add(JLabel(note).apply { accessibleContext.accessibleName = note })
        }
        val importButton = JButton(importAction)
        rootPane.defaultButton = importButton
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING, GAP, 0))
        buttons.add(importButton)
        buttons.add(JButton(cancelAction))
        val footer = JPanel(BorderLayout(GAP, 0))
        footer.add(messageLabel, BorderLayout.CENTER)
        footer.add(buttons, BorderLayout.EAST)
        val content = JPanel(BorderLayout(GAP * 2, GAP * 2))
        content.border = BorderFactory.createEmptyBorder(GAP * 3, GAP * 3, GAP * 3, GAP * 3)
        content.add(header, BorderLayout.NORTH)
        content.add(scroll, BorderLayout.CENTER)
        content.add(footer, BorderLayout.SOUTH)
        return content
    }

    private fun overview(): String =
        Messages.text(
            "preset.import.overview",
            preview.count(ImportStatus.NEW),
            preview.count(ImportStatus.CONFLICT),
            preview.count(ImportStatus.UNKNOWN_UTILITY),
            preview.count(ImportStatus.INVALID)
        )

    private fun notes(): List<String> {
        val notes = ArrayList<String>()
        if (preview.secretsSkipped) notes += Messages.text("preset.import.note.withoutSecrets")
        if (preview.recipes.isNotEmpty()) notes += Messages.text("preset.import.note.recipes", preview.recipes.size)
        if (preview.count(ImportStatus.CONFLICT) > 0) notes += Messages.text("preset.import.note.conflicts")
        return notes
    }

    private fun sync() {
        if (preview.finished.isDone) {
            dispose()
            return
        }
        if (table.isEditing && preview.busy) table.cellEditor?.cancelCellEditing()
        model.refresh()
        importAction.isEnabled = !preview.busy
        cancelAction.isEnabled = !preview.busy
        messageLabel.text = preview.message ?: " "
        cursor = if (preview.busy) Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) else Cursor.getDefaultCursor()
    }

    private fun close() {
        if (preview.busy) return
        preview.cancel()
        dispose()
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

    private inner class ActionRenderer : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            table: JTable,
            value: Any?,
            isSelected: Boolean,
            hasFocus: Boolean,
            row: Int,
            column: Int
        ): Component {
            val text = model.textAt(table.convertRowIndexToModel(row), column)
            return super.getTableCellRendererComponent(table, text, isSelected, hasFocus, row, column)
        }
    }

    private inner class ActionEditor : DefaultCellEditor(JComboBox<ImportAction>()) {
        private val combo: JComboBox<ImportAction>
            @Suppress("UNCHECKED_CAST")
            get() = editorComponent as JComboBox<ImportAction>

        private var editing: ImportRow? = null

        init {
            combo.accessibleContext.accessibleName = Messages.text("preset.import.action.accessible")
            combo.renderer = object : DefaultListCellRenderer() {
                override fun getListCellRendererComponent(
                    list: JList<*>?,
                    value: Any?,
                    index: Int,
                    isSelected: Boolean,
                    cellHasFocus: Boolean
                ): Component {
                    val row = editing
                    val text = if (row != null && value is ImportAction) actionLabel(row, value) else value?.toString().orEmpty()
                    return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus)
                }
            }
        }

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            val importRow = model.rows[table.convertRowIndexToModel(row)]
            editing = importRow
            combo.removeAllItems()
            importRow.actions.forEach(combo::addItem)
            return super.getTableCellEditorComponent(table, importRow.action, isSelected, row, column)
        }

        override fun getCellEditorValue(): Any? = combo.selectedItem

        private fun actionLabel(row: ImportRow, action: ImportAction): String =
            if (action == ImportAction.RENAME && row.action != ImportAction.RENAME) {
                Messages.text("preset.import.action.rename")
            } else {
                preview.actionText(row, action)
            }
    }

    companion object {
        private const val GAP = 4
        private const val TABLE_WIDTH = 820
        private const val TABLE_HEIGHT = 300
        private const val DETAILS_WIDTH = 300
        private const val ROW_HEIGHT = 24
        private const val CANCEL_KEY = "dev-utils.preset.import.cancel"
        private const val ERROR_COLOR_KEY = "Component.error.focusedBorderColor"
        private const val NO_ACTION = "none"
    }
}
