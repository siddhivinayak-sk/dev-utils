package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.http.HttpField
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.table.AbstractTableModel

internal class HttpFieldsPanel(name: String) : JPanel(BorderLayout()) {
    private val rows = mutableListOf<HttpField>()
    private val model = object : AbstractTableModel() {
        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = 3
        override fun getColumnName(column: Int): String = Messages.text(
            when (column) {
                0 -> "http.fields.enabled"
                1 -> "http.fields.name"
                else -> "http.fields.value"
            }
        )
        override fun getColumnClass(columnIndex: Int): Class<*> =
            if (columnIndex == 0) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = true
        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = rows[rowIndex].let {
            when (columnIndex) {
                0 -> it.enabled
                1 -> it.name
                else -> it.value
            }
        }
        override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
            val row = rows[rowIndex]
            rows[rowIndex] = when (columnIndex) {
                0 -> row.copy(enabled = value == true)
                1 -> row.copy(name = value?.toString().orEmpty())
                else -> row.copy(value = value?.toString().orEmpty())
            }
            fireTableCellUpdated(rowIndex, columnIndex)
        }
    }
    private val table = JTable(model)

    init {
        table.accessibleContext.accessibleName = name
        table.putClientProperty("terminateEditOnFocusLost", true)
        table.columnModel.getColumn(0).maxWidth = 80
        val controls = JPanel(FlowLayout(FlowLayout.LEFT))
        controls.add(JButton(Messages.text("http.fields.add")).also {
            ActionButtons.configure(it, ActionIcons.ADD)
            it.addActionListener {
                val index = rows.size
                rows.add(HttpField(""))
                model.fireTableRowsInserted(index, index)
                table.changeSelection(index, 1, false, false)
                table.editCellAt(index, 1)
            }
        })
        controls.add(JButton(Messages.text("http.fields.remove")).also {
            ActionButtons.configure(it, ActionIcons.REMOVE)
            it.addActionListener {
                table.cellEditor?.stopCellEditing()
                table.selectedRows.map(table::convertRowIndexToModel).sortedDescending().forEach { index ->
                    rows.removeAt(index)
                    model.fireTableRowsDeleted(index, index)
                }
            }
        })
        add(controls, BorderLayout.NORTH)
        add(JScrollPane(table), BorderLayout.CENTER)
    }

    fun fields(): List<HttpField> {
        table.cellEditor?.stopCellEditing()
        return rows.filter { it.name.isNotBlank() }
    }

    fun setFields(fields: List<HttpField>) {
        table.cellEditor?.cancelCellEditing()
        rows.clear()
        rows.addAll(fields)
        model.fireTableDataChanged()
    }
}
