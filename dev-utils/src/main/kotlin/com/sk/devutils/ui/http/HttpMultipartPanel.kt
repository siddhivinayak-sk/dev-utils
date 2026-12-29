package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.AppFileChooser
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.http.MultipartPart
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.nio.file.Paths
import javax.swing.JButton
import javax.swing.JFileChooser
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.table.AbstractTableModel

internal class HttpMultipartPanel : JPanel(BorderLayout()) {
    private data class Row(
        var name: String,
        var file: Boolean,
        var value: String,
        var fileName: String,
        var contentType: String
    )

    private val rows = mutableListOf<Row>()
    private val model = object : AbstractTableModel() {
        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = 5
        override fun getColumnName(column: Int): String = Messages.text(
            when (column) {
                0 -> "http.fields.name"
                1 -> "http.multipart.file"
                2 -> "http.fields.value"
                3 -> "http.multipart.fileName"
                else -> "http.multipart.contentType"
            }
        )
        override fun getColumnClass(columnIndex: Int): Class<*> =
            if (columnIndex == 1) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = true
        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = rows[rowIndex].let {
            when (columnIndex) {
                0 -> it.name
                1 -> it.file
                2 -> it.value
                3 -> it.fileName
                else -> it.contentType
            }
        }
        override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
            val row = rows[rowIndex]
            when (columnIndex) {
                0 -> row.name = value?.toString().orEmpty()
                1 -> row.file = value == true
                2 -> row.value = value?.toString().orEmpty()
                3 -> row.fileName = value?.toString().orEmpty()
                else -> row.contentType = value?.toString().orEmpty()
            }
            fireTableCellUpdated(rowIndex, columnIndex)
        }
    }
    private val table = JTable(model)

    init {
        table.accessibleContext.accessibleName = Messages.text("http.multipart.parts")
        table.putClientProperty("terminateEditOnFocusLost", true)
        val controls = JPanel(FlowLayout(FlowLayout.LEFT))
        controls.add(JButton(Messages.text("http.multipart.addText")).also {
            ActionButtons.configure(it, ActionIcons.ADD)
            it.addActionListener { addRow(Row("", false, "", "", "")) }
        })
        controls.add(JButton(Messages.text("http.multipart.addFiles")).also {
            ActionButtons.configure(it, ActionIcons.OPEN)
            it.addActionListener { chooseFiles() }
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

    fun parts(): List<MultipartPart> {
        table.cellEditor?.stopCellEditing()
        return rows.filter { it.name.isNotBlank() }.map { row ->
            require(!row.file || row.value.isNotBlank()) { Messages.text("http.multipart.missingFile") }
            MultipartPart(
                name = row.name,
                text = row.value.takeUnless { row.file },
                file = if (row.file) Paths.get(row.value) else null,
                fileName = row.fileName.ifBlank { null },
                contentType = row.contentType.ifBlank { null }
            )
        }
    }

    fun setParts(parts: List<MultipartPart>) {
        table.cellEditor?.cancelCellEditing()
        rows.clear()
        rows.addAll(parts.map {
            Row(it.name, it.file != null, it.file?.toString() ?: it.text.orEmpty(), it.fileName.orEmpty(), it.contentType.orEmpty())
        })
        model.fireTableDataChanged()
    }

    private fun addRow(row: Row) {
        val index = rows.size
        rows.add(row)
        model.fireTableRowsInserted(index, index)
    }

    private fun chooseFiles() {
        val chooser = AppFileChooser()
        chooser.isMultiSelectionEnabled = true
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        chooser.selectedFiles.forEach { addRow(Row("file", true, it.toPath().toString(), "", "")) }
    }
}
