package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Window
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.table.DefaultTableModel

object DeviceInfoDialog {
    fun show(owner: Window) {
        val model = object : DefaultTableModel(arrayOf(Messages.text("details.key"), Messages.text("details.value")), 0) {
            override fun isCellEditable(row: Int, column: Int): Boolean = false
        }
        DeviceInfo.collect().forEach { (name, value) -> model.addRow(arrayOf(name, value)) }
        val table = JTable(model)
        table.autoCreateRowSorter = true
        table.accessibleContext.accessibleName = Messages.text("device.title")
        val content = JPanel(BorderLayout(0, 8))
        content.add(JLabel(Messages.text("device.scope")), BorderLayout.NORTH)
        content.add(JScrollPane(table), BorderLayout.CENTER)
        content.preferredSize = Dimension(650, 400)
        DialogSupport.message(owner, content, Messages.text("device.title"), JOptionPane.PLAIN_MESSAGE)
    }
}
