package com.sk.devutils.ui.preset

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Path
import java.util.UUID
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.UIManager
import javax.swing.WindowConstants
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel

interface ExportPrompts {
    fun chooseFile(parent: Component?, defaultName: String): Path?

    fun inform(parent: Component?, message: String)
}

class ExportTableModel(private val controller: ExportPresetsController) : AbstractTableModel() {

    var rows: List<ExportRow> = emptyList()
        private set

    fun setRows(values: List<ExportRow>) {
        rows = values
        fireTableDataChanged()
    }

    fun refreshSelection() {
        if (rows.isNotEmpty()) fireTableRowsUpdated(0, rows.lastIndex)
    }

    fun indexOf(id: UUID): Int = rows.indexOfFirst { it.id == id }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = COLUMN_KEYS.size

    override fun getColumnName(column: Int): String = Messages.text(COLUMN_KEYS[column])

    override fun getColumnClass(column: Int): Class<*> =
        if (column == INCLUDE) Boolean::class.javaObjectType else String::class.java

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = columnIndex == INCLUDE && !controller.busy

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            INCLUDE -> controller.isSelected(row.id)
            UTILITY -> row.utilityName
            KEY -> row.key
            else -> PresetTableModel.secretsText(row.holdsSecrets)
        }
    }

    override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
        if (columnIndex != INCLUDE) return
        controller.setSelected(rows[rowIndex].id, value == true)
    }

    companion object {
        const val INCLUDE: Int = 0
        const val UTILITY: Int = 1
        const val KEY: Int = 2
        const val SECRETS: Int = 3

        private val COLUMN_KEYS = listOf(
            "preset.export.column.include",
            "preset.manage.column.utility",
            "preset.manage.column.key",
            "preset.manage.column.secrets"
        )
    }
}

class ExportPresetsDialog(
    owner: Window?,
    val controller: ExportPresetsController,
    private val prompts: ExportPrompts
) : JDialog(owner, Messages.text("preset.export.title"), ModalityType.APPLICATION_MODAL) {

    val model = ExportTableModel(controller)
    val table = JTable(model)
    val filterField = JTextField(FILTER_COLUMNS)
    val includeRecipes = JCheckBox(Messages.text("preset.export.recipes"))
    val includeSecrets = JCheckBox(Messages.text("preset.export.secrets"))
    val passphraseField = JPasswordField(PASSWORD_COLUMNS)
    val confirmField = JPasswordField(PASSWORD_COLUMNS)
    val passphraseError = JLabel(" ")
    val statusLabel = JLabel(" ")
    private val passphraseLabel = JLabel(Messages.text("preset.export.passphrase"))
    private val confirmLabel = JLabel(Messages.text("preset.export.passphrase.confirm"))
    private var attempted = false

    val selectAllAction: Action = dialogAction("preset.export.selectAll", "preset.export.selectAll.tooltip") {
        controller.selectShown(true)
    }
    val selectNoneAction: Action = dialogAction("preset.export.selectNone", "preset.export.selectNone.tooltip") {
        controller.selectShown(false)
    }
    val exportAction: Action = dialogAction("preset.export.ok", "preset.export.ok.tooltip") { exportNow() }
    private val cancelAction: Action = dialogAction("preset.export.cancel", "preset.export.cancel.tooltip") { close() }

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        configureControls()
        controller.addListener { sync() }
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

    private fun configureControls() {
        table.selectionModel.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        table.fillsViewportHeight = true
        table.accessibleContext.accessibleName = Messages.text("preset.export.table.accessible")
        table.columnModel.getColumn(ExportTableModel.INCLUDE).maxWidth = INCLUDE_WIDTH
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), NO_ACTION)
        filterField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("preset.export.filter.placeholder"))
        filterField.accessibleContext.accessibleName = Messages.text("preset.export.filter.accessible")
        filterField.document.addDocumentListener(changes { controller.filterBy(filterField.text) })
        includeRecipes.accessibleContext.accessibleName = Messages.text("preset.export.recipes.accessible")
        includeRecipes.toolTipText = Messages.text("preset.export.recipes.tooltip")
        includeRecipes.addActionListener { controller.setIncludeRecipes(includeRecipes.isSelected) }
        includeSecrets.accessibleContext.accessibleName = Messages.text("preset.export.secrets.accessible")
        includeSecrets.toolTipText = Messages.text("preset.export.secrets.tooltip")
        includeSecrets.addActionListener { controller.setIncludeSecrets(includeSecrets.isSelected) }
        passphraseField.accessibleContext.accessibleName = Messages.text("preset.export.passphrase.accessible")
        confirmField.accessibleContext.accessibleName = Messages.text("preset.export.passphrase.confirm.accessible")
        passphraseLabel.labelFor = passphraseField
        confirmLabel.labelFor = confirmField
        passphraseField.document.addDocumentListener(changes { updatePassphraseError() })
        confirmField.document.addDocumentListener(changes { updatePassphraseError() })
        passphraseError.foreground = UIManager.getColor(ERROR_COLOR_KEY) ?: Color.RED
        passphraseError.accessibleContext.accessibleName = Messages.text("preset.export.passphrase.error.accessible")
        statusLabel.accessibleContext.accessibleName = Messages.text("preset.export.status.accessible")
    }

    private fun buildContent(): JComponent {
        val filterLabel = JLabel(Messages.text("preset.manage.filter")).apply { labelFor = filterField }
        val filterRow = JPanel(BorderLayout(GAP, 0))
        filterRow.add(filterLabel, BorderLayout.WEST)
        filterRow.add(filterField, BorderLayout.CENTER)
        val selectButtons = JPanel(FlowLayout(FlowLayout.TRAILING, GAP, 0))
        selectButtons.add(JButton(selectAllAction))
        selectButtons.add(JButton(selectNoneAction))
        filterRow.add(selectButtons, BorderLayout.EAST)
        val scroll = JScrollPane(table)
        scroll.preferredSize = Dimension(TABLE_WIDTH, TABLE_HEIGHT)
        val options = JPanel(GridBagLayout())
        options.add(includeRecipes, cell(0, 0, span = 2))
        options.add(includeSecrets, cell(0, 1, span = 2))
        options.add(passphraseLabel, cell(0, 2))
        options.add(passphraseField, cell(1, 2, fill = true))
        options.add(confirmLabel, cell(0, 3))
        options.add(confirmField, cell(1, 3, fill = true))
        options.add(passphraseError, cell(1, 4, fill = true))
        val center = JPanel(BorderLayout(GAP, GAP * 2))
        center.add(scroll, BorderLayout.CENTER)
        center.add(options, BorderLayout.SOUTH)
        val exportButton = JButton(exportAction)
        rootPane.defaultButton = exportButton
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING, GAP, 0))
        buttons.add(exportButton)
        buttons.add(JButton(cancelAction))
        val footer = JPanel(BorderLayout(GAP, 0))
        footer.add(statusLabel, BorderLayout.CENTER)
        footer.add(buttons, BorderLayout.EAST)
        val content = JPanel(BorderLayout(GAP * 2, GAP * 2))
        content.border = BorderFactory.createEmptyBorder(GAP * 3, GAP * 3, GAP * 3, GAP * 3)
        content.add(filterRow, BorderLayout.NORTH)
        content.add(center, BorderLayout.CENTER)
        content.add(footer, BorderLayout.SOUTH)
        return content
    }

    private fun sync() {
        val shown = controller.shown
        if (shown != model.rows) model.setRows(shown) else model.refreshSelection()
        val busy = controller.busy
        includeRecipes.isVisible = controller.recipesAvailable
        includeRecipes.isSelected = controller.includeRecipes
        includeSecrets.isSelected = controller.includeSecrets
        val secrets = controller.includeSecrets
        passphraseField.isEnabled = secrets && !busy
        confirmField.isEnabled = secrets && !busy
        passphraseLabel.isEnabled = secrets
        confirmLabel.isEnabled = secrets
        includeRecipes.isEnabled = !busy
        includeSecrets.isEnabled = !busy
        filterField.isEnabled = !busy
        selectAllAction.isEnabled = !busy && shown.isNotEmpty()
        selectNoneAction.isEnabled = !busy && shown.isNotEmpty()
        exportAction.isEnabled = controller.canExport
        statusLabel.text = controller.message ?: Messages.text(
            "preset.export.count",
            controller.selectedRows.size,
            controller.rows.size
        )
        cursor = if (busy) Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR) else Cursor.getDefaultCursor()
        updatePassphraseError()
    }

    private fun updatePassphraseError() {
        if (!controller.includeSecrets) {
            passphraseError.text = " "
            return
        }
        val first = passphraseField.password
        val second = confirmField.password
        try {
            val show = attempted || (first.isNotEmpty() && second.isNotEmpty())
            passphraseError.text = if (show) controller.passphraseProblem(first, second) ?: " " else " "
        } finally {
            first.fill(BLANK)
            second.fill(BLANK)
        }
    }

    private fun exportNow() {
        if (!controller.canExport) return
        if (controller.includeSecrets) {
            attempted = true
            val first = passphraseField.password
            val second = confirmField.password
            val problem = try {
                controller.passphraseProblem(first, second)
            } finally {
                first.fill(BLANK)
                second.fill(BLANK)
            }
            if (problem != null) {
                passphraseError.text = problem
                passphraseField.requestFocusInWindow()
                return
            }
        }
        val path = prompts.chooseFile(this, controller.defaultFileName()) ?: return
        val passphrase = if (controller.includeSecrets) passphraseField.password else null
        val confirmation = if (controller.includeSecrets) confirmField.password else null
        controller.export(path, passphrase, confirmation, this).thenAccept { result ->
            if (result is ExportResult.Exported) {
                clearPassphrases()
                dispose()
                prompts.inform(owner, controller.summaryText(result))
            }
        }
    }

    private fun close() {
        if (controller.busy) return
        clearPassphrases()
        dispose()
    }

    private fun clearPassphrases() {
        passphraseField.text = ""
        confirmField.text = ""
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

    private fun changes(block: () -> Unit): DocumentListener =
        object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = block()

            override fun removeUpdate(event: DocumentEvent) = block()

            override fun changedUpdate(event: DocumentEvent) = Unit
        }

    private fun cell(x: Int, y: Int, span: Int = 1, fill: Boolean = false): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = x
            gridy = y
            gridwidth = span
            this.fill = if (fill) GridBagConstraints.HORIZONTAL else GridBagConstraints.NONE
            weightx = if (fill) 1.0 else 0.0
            anchor = GridBagConstraints.LINE_START
            insets = Insets(GAP, GAP, GAP, GAP)
        }

    companion object {
        private const val GAP = 4
        private const val FILTER_COLUMNS = 24
        private const val PASSWORD_COLUMNS = 24
        private const val TABLE_WIDTH = 620
        private const val TABLE_HEIGHT = 280
        private const val INCLUDE_WIDTH = 70
        private const val BLANK = '\u0000'
        private const val CANCEL_KEY = "dev-utils.preset.export.cancel"
        private const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        private const val ERROR_COLOR_KEY = "Component.error.focusedBorderColor"
        private const val NO_ACTION = "none"

        fun show(owner: Window?, controller: ExportPresetsController, preselected: Collection<UUID>, prompts: ExportPrompts) {
            val dialog = ExportPresetsDialog(owner, controller, prompts)
            controller.refresh(preselected)
            dialog.setLocationRelativeTo(owner)
            dialog.isVisible = true
        }
    }
}
