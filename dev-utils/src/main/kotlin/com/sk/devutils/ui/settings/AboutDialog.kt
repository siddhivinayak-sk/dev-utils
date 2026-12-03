package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.AppIcons
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dialog
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.font.TextAttribute
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants
import javax.swing.table.AbstractTableModel

class LibraryTableModel(private val rows: List<LibraryRow>) : AbstractTableModel() {
    private val columns = listOf(
        Messages.text("about.column.library"),
        Messages.text("about.column.version"),
        Messages.text("about.column.license"),
        Messages.text("about.column.website")
    )

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = columns.size

    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            0 -> row.name
            1 -> row.version ?: Messages.text("about.version.unavailable")
            2 -> row.license
            else -> row.url
        }
    }

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = false
}

class AboutDialog(owner: Window?, info: AboutInfo = AboutInfoFactory.create()) :
    JDialog(owner, Messages.text("about.title"), Dialog.ModalityType.APPLICATION_MODAL) {

    init {
        defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        val content = JPanel(BorderLayout(0, SECTION_GAP))
        content.border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        content.add(headerWithIcon(info), BorderLayout.NORTH)
        content.add(librariesPanel(info), BorderLayout.CENTER)
        content.add(buttons(), BorderLayout.SOUTH)
        contentPane = content
        installEscapeClose()
        preferredSize = Dimension(PREFERRED_WIDTH, PREFERRED_HEIGHT)
        pack()
        DialogSupport.prepare(this, owner, rootPane.defaultButton)
    }

    private fun headerWithIcon(info: AboutInfo): JComponent {
        val panel = JPanel(BorderLayout(SECTION_GAP, 0))
        AppIcons.aboutIcon()?.let { icon ->
            val label = JLabel(icon)
            label.verticalAlignment = SwingConstants.TOP
            label.accessibleContext.accessibleName = Messages.text("about.appName")
            panel.add(label, BorderLayout.LINE_START)
        }
        panel.add(header(info), BorderLayout.CENTER)
        return panel
    }

    private fun header(info: AboutInfo): JComponent {
        val panel = JPanel(GridBagLayout())
        val title = JLabel(Messages.text("about.appName"))
        title.font = title.font.deriveFont(Font.BOLD, title.font.size2D * TITLE_SCALE)
        val constraints = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            gridwidth = 2
            anchor = GridBagConstraints.LINE_START
            insets = Insets(0, 0, SECTION_GAP, 0)
        }
        panel.add(title, constraints)
        val rows = listOf(
            "about.version" to textValue("about.version", info.versionLabel),
            "about.buildDate" to textValue(
                "about.buildDate",
                info.buildDate ?: Messages.text("about.buildDate.unknown")
            ),
            "about.javaRuntime" to textValue("about.javaRuntime", info.javaRuntime),
            "about.operatingSystem" to textValue("about.operatingSystem", info.operatingSystem),
            "about.createdBy" to textValue("about.createdBy", info.author ?: Messages.text("about.metadata.unknown")),
            "about.repository" to linkValue("about.repository", info.repositoryUrl),
            "about.issues" to linkValue("about.issues", info.issuesUrl)
        )
        rows.forEachIndexed { index, (key, value) ->
            val label = JLabel(Messages.text(key))
            label.labelFor = value
            panel.add(label, cell(0, index + 1, 0.0))
            panel.add(value, cell(1, index + 1, 1.0))
        }
        return panel
    }

    private fun textValue(key: String, value: String): JComponent {
        val valueLabel = JLabel(value)
        valueLabel.accessibleContext.accessibleName = Messages.text(key) + " " + value
        return valueLabel
    }

    private fun linkValue(key: String, url: String?): JComponent {
        if (AboutLinks.toUri(url) == null) return textValue(key, Messages.text("about.metadata.unknown"))
        val address = url.orEmpty().trim()
        val panel = JPanel(FlowLayout(FlowLayout.LEADING, LABEL_GAP, 0))
        panel.add(linkButton(key, address))
        panel.add(copyButton(key, address))
        return panel
    }

    private fun linkButton(key: String, address: String): JButton {
        val button = JButton(address)
        button.isBorderPainted = false
        button.isContentAreaFilled = false
        button.margin = Insets(0, 0, 0, 0)
        button.horizontalAlignment = SwingConstants.LEADING
        button.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        button.foreground = UIManager.getColor(LINK_COLOR_KEY) ?: Color.BLUE
        button.font = button.font.deriveFont(mapOf(TextAttribute.UNDERLINE to TextAttribute.UNDERLINE_ON))
        button.toolTipText = Messages.text("about.link.open.accessible", address)
        button.accessibleContext.accessibleName =
            Messages.text(key) + " " + Messages.text("about.link.open.accessible", address)
        button.addActionListener { AboutLinks.openOrCopy(address) }
        return button
    }

    private fun copyButton(key: String, address: String): JButton {
        val button = JButton(Messages.text("about.link.copy"))
        button.accessibleContext.accessibleName =
            Messages.text("about.link.copy.accessible", Messages.text(key).trimEnd(':', ' '))
        button.addActionListener { AboutLinks.copy(address) }
        return button
    }

    private fun librariesPanel(info: AboutInfo): JComponent {
        val panel = JPanel(BorderLayout(0, ROW_GAP))
        panel.add(JLabel(Messages.text("about.libraries")), BorderLayout.NORTH)
        val table = JTable(LibraryTableModel(info.libraries))
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.autoCreateRowSorter = true
        table.fillsViewportHeight = true
        table.accessibleContext.accessibleName = Messages.text("about.libraries")
        table.columnModel.getColumn(0).preferredWidth = NAME_COLUMN_WIDTH
        table.columnModel.getColumn(1).preferredWidth = VERSION_COLUMN_WIDTH
        table.columnModel.getColumn(2).preferredWidth = LICENSE_COLUMN_WIDTH
        table.columnModel.getColumn(3).preferredWidth = URL_COLUMN_WIDTH
        panel.add(JScrollPane(table), BorderLayout.CENTER)
        return panel
    }

    private fun buttons(): JComponent {
        val panel = JPanel(FlowLayout(FlowLayout.TRAILING, 0, 0))
        val close = JButton(Messages.text("about.close"))
        close.addActionListener { dispose() }
        panel.add(close)
        rootPane.defaultButton = close
        return panel
    }

    private fun installEscapeClose() {
        val key = "dev-utils.about.close"
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), key)
        rootPane.actionMap.put(key, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = dispose()
        })
    }

    private fun cell(column: Int, row: Int, weight: Double): GridBagConstraints =
        GridBagConstraints().apply {
            gridx = column
            gridy = row
            weightx = weight
            anchor = GridBagConstraints.LINE_START
            insets = Insets(ROW_GAP / 2, 0, ROW_GAP / 2, LABEL_GAP)
        }

    companion object {
        private const val LINK_COLOR_KEY = "Component.linkColor"
        private const val PADDING = 16
        private const val SECTION_GAP = 12
        private const val ROW_GAP = 6
        private const val LABEL_GAP = 12
        private const val TITLE_SCALE = 1.5f
        private const val PREFERRED_WIDTH = 820
        private const val PREFERRED_HEIGHT = 560
        private const val NAME_COLUMN_WIDTH = 220
        private const val VERSION_COLUMN_WIDTH = 90
        private const val LICENSE_COLUMN_WIDTH = 240
        private const val URL_COLUMN_WIDTH = 260

        fun show(owner: Component?) {
            val window = owner?.let { it as? Window ?: SwingUtilities.getWindowAncestor(it) }
            AboutDialog(window).isVisible = true
        }
    }
}
