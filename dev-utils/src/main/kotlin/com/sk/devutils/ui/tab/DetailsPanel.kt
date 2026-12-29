package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.shell.ActionButtons
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.JButton
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextArea
import javax.swing.ListSelectionModel
import javax.swing.table.DefaultTableModel
import javax.swing.table.TableCellRenderer

class DetailsPanel(
    utilityId: String,
    private val details: Map<String, String>,
    private val copySink: (String) -> Unit = { copyToSystemClipboard(it) },
    private val onCopied: (String) -> Unit = {}
) : JPanel(BorderLayout()) {

    val rows: List<DetailRow> = DetailFormatter.rows(utilityId, details)
    val textButton = JButton(Messages.text("details.copyText"))
    val jsonButton = JButton(Messages.text("details.copyJson"))
    val table: JTable
    private val copyValueItem = JMenuItem(Messages.text("details.copyValue"))

    init {
        val model = object : DefaultTableModel(
            arrayOf<Any>(Messages.text("details.key"), Messages.text("details.value")),
            0
        ) {
            override fun isCellEditable(row: Int, column: Int): Boolean = false
        }
        rows.forEach { model.addRow(arrayOf<Any>(it.label, it.value)) }
        table = JTable(model)
        table.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
        table.columnModel.getColumn(KEY_COLUMN).preferredWidth = KEY_WIDTH
        table.columnModel.getColumn(VALUE_COLUMN).preferredWidth = VALUE_WIDTH
        val renderer = WrappingRenderer()
        table.columnModel.getColumn(KEY_COLUMN).cellRenderer = renderer
        table.columnModel.getColumn(VALUE_COLUMN).cellRenderer = renderer
        table.getAccessibleContext().accessibleName = Messages.text("details.accessible")
        installPopup()
        textButton.toolTipText = Messages.text("details.copyText.tooltip")
        jsonButton.toolTipText = Messages.text("details.copyJson.tooltip")
        textButton.getAccessibleContext().accessibleName = Messages.text("details.copyText.accessible")
        jsonButton.getAccessibleContext().accessibleName = Messages.text("details.copyJson.accessible")
        ActionButtons.configure(textButton, ActionIcons.COPY)
        ActionButtons.configure(jsonButton, ActionIcons.COPY)
        textButton.addActionListener { copyText() }
        jsonButton.addActionListener { copyJson() }
        val bar = JPanel(FlowLayout(FlowLayout.LEFT))
        bar.add(textButton)
        bar.add(jsonButton)
        add(bar, BorderLayout.NORTH)
        add(JScrollPane(table), BorderLayout.CENTER)
    }

    fun textContent(): String = DetailFormatter.asText(rows)

    fun jsonContent(): String = DetailFormatter.asJson(details)

    fun copyText() {
        copySink(textContent())
        onCopied(Messages.text("details.copied.text"))
    }

    fun copyJson() {
        copySink(jsonContent())
        onCopied(Messages.text("details.copied.json"))
    }

    fun copyRow(index: Int) {
        val row = rows.getOrNull(index) ?: return
        copySink(row.value)
        onCopied(Messages.text("details.copied.value", row.label))
    }

    private fun installPopup() {
        val menu = JPopupMenu()
        menu.add(copyValueItem)
        copyValueItem.addActionListener {
            val selected = table.selectedRow
            if (selected >= 0) copyRow(table.convertRowIndexToModel(selected))
        }
        table.componentPopupMenu = menu
        table.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mousePressed(event: java.awt.event.MouseEvent) = select(event)

            override fun mouseReleased(event: java.awt.event.MouseEvent) = select(event)

            private fun select(event: java.awt.event.MouseEvent) {
                if (!event.isPopupTrigger) return
                val row = table.rowAtPoint(event.point)
                if (row >= 0) table.setRowSelectionInterval(row, row)
            }
        })
    }

    private class WrappingRenderer : TableCellRenderer {
        private val area = JTextArea()

        init {
            area.lineWrap = true
            area.wrapStyleWord = true
            area.isOpaque = true
        }

        override fun getTableCellRendererComponent(
            table: JTable,
            value: Any?,
            selected: Boolean,
            focused: Boolean,
            row: Int,
            column: Int
        ): Component {
            area.text = value?.toString().orEmpty()
            area.font = table.font
            area.background = if (selected) table.selectionBackground else table.background
            area.foreground = if (selected) table.selectionForeground else table.foreground
            val width = table.columnModel.getColumn(column).width
            area.setSize(width, Short.MAX_VALUE.toInt())
            val height = maxOf(table.rowHeight, area.preferredSize.height)
            if (table.getRowHeight(row) < height) table.setRowHeight(row, height)
            return area
        }
    }

    companion object {
        const val KEY_COLUMN = 0
        const val VALUE_COLUMN = 1
        private const val KEY_WIDTH = 200
        private const val VALUE_WIDTH = 500

        fun copyToSystemClipboard(text: String) {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }
}
