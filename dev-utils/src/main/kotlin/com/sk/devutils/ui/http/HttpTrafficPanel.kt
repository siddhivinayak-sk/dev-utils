package com.sk.devutils.ui.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.WrapLayout
import com.sk.devutils.util.http.ExchangeFilter
import com.sk.devutils.util.http.HarFormatException
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.capture.CaptureReplay
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.nio.file.Files
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.table.DefaultTableModel

class HttpTrafficPanel(
    private val session: HttpClientSession,
    private val traffic: com.sk.devutils.util.http.TrafficInspectorModel = session.traffic,
    private val sendToClient: (HttpRequestModel) -> Unit
) : JPanel(BorderLayout()) {

    private val model = object : DefaultTableModel(
        arrayOf("#", Messages.text("http.traffic.time"), Messages.text("http.traffic.method"), "URL",
            Messages.text("http.traffic.status"), "ms", Messages.text("http.traffic.size"), Messages.text("http.traffic.source")),
        0
    ) {
        override fun isCellEditable(row: Int, column: Int): Boolean = false
    }
    private val table = JTable(model)
    private val methodField = JTextField(8)
    private val hostField = JTextField(12)
    private val textField = JTextField(14)
    private val revealBox = JCheckBox(Messages.text("http.reveal"))
    private val includeSecretsBox = JCheckBox(Messages.text("http.includeSecrets"))
    private val requestArea = HttpUi.readOnlyArea(Messages.text("http.traffic.request"))
    private val responseArea = HttpUi.readOnlyArea(Messages.text("http.traffic.response"))
    private val detailArea = HttpUi.readOnlyArea(Messages.text("http.traffic.details"))
    private val summary = JLabel(" ")
    private val selectedActions = linkedMapOf<String, JButton>()

    init {
        table.selectionModel.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        table.accessibleContext.accessibleName = Messages.text("http.traffic.table")
        val filters = JPanel(WrapLayout(FlowLayout.LEFT))
        filters.add(JLabel(Messages.text("http.traffic.method")))
        filters.add(methodField)
        filters.add(JLabel(Messages.text("http.traffic.host")))
        filters.add(hostField)
        filters.add(JLabel(Messages.text("http.traffic.text")))
        filters.add(textField)
        filters.add(button("http.traffic.apply", ActionIcons.FIND, primary = true) { refresh() })
        filters.add(revealBox)
        val actions = JPanel(WrapLayout(FlowLayout.LEFT))
        actions.add(button("http.traffic.clear", ActionIcons.CLEAR) { clear() }.also { selectedActions[it.name] = it })
        actions.add(button("http.traffic.compare", ActionIcons.SIDE_BY_SIDE) { compare() }.also { selectedActions[it.name] = it })
        actions.add(button("http.traffic.exportHar", ActionIcons.EXPORT) { exportHar() }.also { selectedActions[it.name] = it })
        actions.add(includeSecretsBox)
        actions.add(button("http.traffic.importHar", ActionIcons.IMPORT) { importHar() })
        actions.add(button("http.traffic.sendToClient", ActionIcons.MOVE) { sendSelected() }.also { selectedActions[it.name] = it })
        actions.add(summary)
        val top = JPanel(BorderLayout())
        top.add(filters, BorderLayout.NORTH)
        top.add(actions, BorderLayout.CENTER)
        val details = JTabbedPane()
        details.addTab(Messages.text("http.traffic.request"), JScrollPane(requestArea))
        details.addTab(Messages.text("http.traffic.response"), JScrollPane(responseArea))
        details.addTab(Messages.text("http.traffic.details"), JScrollPane(detailArea))
        val split = JSplitPane(JSplitPane.VERTICAL_SPLIT, JScrollPane(table), details)
        split.resizeWeight = SPLIT
        add(top, BorderLayout.NORTH)
        add(split, BorderLayout.CENTER)
        table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) showSelected() }
        revealBox.addActionListener {
            traffic.reveal = revealBox.isSelected
            refresh()
        }
        refresh()
    }

    fun refresh() {
        val selected = selectedIds().toSet()
        val methods = methodField.text.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        traffic.filter = ExchangeFilter(methods = methods, host = hostField.text.trim(), text = textField.text.trim())
        val rows = traffic.rows()
        table.selectionModel.valueIsAdjusting = true
        try {
            model.rowCount = 0
            rows.forEachIndexed { index, row ->
                model.addRow(arrayOf<Any>(row.id, row.time.toString(), row.method, row.url, row.status, row.durationMillis, row.sizeBytes, row.source.name))
                if (row.id in selected) table.addRowSelectionInterval(index, index)
            }
        } finally {
            table.selectionModel.valueIsAdjusting = false
        }
        showSelected()
        summary.text = Messages.text("http.traffic.count", rows.size, traffic.store.size())
    }

    private fun selectedIds(): List<Long> = table.selectedRows.map { model.getValueAt(table.convertRowIndexToModel(it), 0) as Long }

    private fun showSelected() {
        selectedActions["http.traffic.clear"]?.isEnabled = traffic.store.size() > 0
        selectedActions["http.traffic.exportHar"]?.isEnabled = model.rowCount > 0
        selectedActions["http.traffic.compare"]?.isEnabled = table.selectedRowCount == 2
        selectedActions["http.traffic.sendToClient"]?.isEnabled = table.selectedRowCount > 0
        val id = selectedIds().firstOrNull()
        val exchange = id?.let { traffic.store.get(it) }
        if (exchange == null) {
            requestArea.text = ""
            responseArea.text = ""
            detailArea.text = ""
            return
        }
        val detail = traffic.detail(exchange.id) ?: return
        requestArea.text = detail.requestText
        responseArea.text = detail.responseText
        detailArea.text = buildString {
            detail.phases.forEach { appendLine("${it.name}: ${it.display}") }
            appendLine()
            val tls = detail.tls
            if (tls == null) {
                appendLine(Messages.text("http.tls.none"))
            } else {
                appendLine(tls.describe())
            }
            appendLine()
            appendLine(Messages.text("http.traffic.compression", detail.compression.compressed, detail.compression.encodings.joinToString(","),
                detail.compression.encodedSize, detail.compression.decodedSize))
        }
        requestArea.caretPosition = 0
        responseArea.caretPosition = 0
    }

    private fun clear() {
        traffic.clear()
        refresh()
    }

    private fun compare() {
        val ids = selectedIds()
        if (ids.size != 2) {
            HttpUi.info(this, Messages.text("http.traffic.selectTwo"))
            return
        }
        val comparison = traffic.compare(ids[0], ids[1]) ?: return
        val text = buildString {
            appendLine(Messages.text("http.traffic.requestHeaders"))
            comparison.requestHeaderDiff.forEach { appendLine("${it.change} ${it.name}: ${it.left.orEmpty()} | ${it.right.orEmpty()}") }
            appendLine()
            appendLine(Messages.text("http.traffic.responseHeaders"))
            comparison.responseHeaderDiff.forEach { appendLine("${it.change} ${it.name}: ${it.left.orEmpty()} | ${it.right.orEmpty()}") }
        }
        val tabs = JTabbedPane()
        val left = HttpUi.readOnlyArea("left")
        left.text = comparison.leftText
        val right = HttpUi.readOnlyArea("right")
        right.text = comparison.rightText
        tabs.addTab(Messages.text("http.traffic.headerDiff"), JScrollPane(HttpUi.readOnlyArea("diff").also { it.text = text }))
        tabs.addTab("A", JScrollPane(left))
        tabs.addTab("B", JScrollPane(right))
        tabs.preferredSize = java.awt.Dimension(DIALOG_WIDTH, DIALOG_HEIGHT)
        DialogSupport.message(this, tabs, Messages.text("http.traffic.compare"), JOptionPane.PLAIN_MESSAGE)
    }

    private fun exportHar() {
        val ids = selectedIds().ifEmpty { traffic.visible().map { it.id } }
        val secrets = includeSecretsBox.isSelected
        if (secrets && !HttpUi.confirmBlocking(this, Messages.text("http.includeSecrets.confirm"), Messages.text("http.warning.title"))) return
        HttpUi.saveText(this, traffic.export(ids, secrets), "traffic.har")
    }

    private fun importHar() {
        val path = HttpUi.chooseOpen(this) ?: return
        try {
            val count = traffic.import(Files.readString(path))
            refresh()
            HttpUi.info(this, Messages.text("http.traffic.imported", count))
        } catch (e: HarFormatException) {
            HttpUi.error(this, e.message.orEmpty())
        } catch (e: java.io.IOException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    private fun sendSelected() {
        val id = selectedIds().firstOrNull() ?: return
        val exchange = traffic.store.get(id) ?: return
        try {
            sendToClient(CaptureReplay.toRequestModel(exchange))
        } catch (e: IllegalArgumentException) {
            HttpUi.error(this, HttpUi.failureText(e))
        }
    }

    private fun button(key: String, icon: String, primary: Boolean = false, action: () -> Unit): JButton =
        ActionButtons.button(key, icon, primary, action)

    companion object {
        private const val SPLIT = 0.5
        private const val DIALOG_WIDTH = 700
        private const val DIALOG_HEIGHT = 450
    }
}
