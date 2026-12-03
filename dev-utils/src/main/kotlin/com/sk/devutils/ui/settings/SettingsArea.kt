package com.sk.devutils.ui.settings

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.McpServerController
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Window
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.Locale
import java.util.concurrent.ExecutionException
import javax.swing.BorderFactory
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JColorChooser
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTabbedPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.UIManager
import javax.swing.WindowConstants
import javax.swing.table.AbstractTableModel

class ShortcutTableModel(private val rows: List<ShortcutRow>) : AbstractTableModel() {
    private val columns = listOf(
        Messages.text("settings.shortcuts.column.category"),
        Messages.text("settings.shortcuts.column.action"),
        Messages.text("settings.shortcuts.column.keys")
    )

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = columns.size

    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            0 -> row.category
            1 -> row.action
            else -> row.keys
        }
    }

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = false
}

private class LabelRenderer<T>(private val label: (T) -> String) : DefaultListCellRenderer() {
    override fun getListCellRendererComponent(
        list: JList<*>?,
        value: Any?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        @Suppress("UNCHECKED_CAST")
        val text = (value as? T)?.let(label) ?: ""
        return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus)
    }
}

private data class FontFamilies(val ui: List<String>, val editor: List<String>)

class SettingsArea(
    private val appearanceService: AppearanceService,
    val shortcutScheme: KeyboardShortcutScheme = KeyboardShortcutScheme(),
    mcpController: McpServerController? = null,
    masterPassword: MasterPasswordControl? = null,
    securityPrompts: SecurityPrompts = SwingSecurityPrompts(),
    onMcpHelp: (() -> Unit)? = null
) : JPanel(BorderLayout()), AutoCloseable {

    private val tabs = JTabbedPane()
    private val mcpPanel: McpSettingsPanel? = mcpController?.let(::McpSettingsPanel)
    private val mcpSelector: McpToolSelectorPanel? = mcpController?.let { McpToolSelectorPanel(it, it::unavailableTools, onMcpHelp) }
    private val mcpTab: JComponent? = mcpPanel?.let { JScrollPane(mcpTabContent(it, mcpSelector)) }
    val securityPanel = SecurityPanel(SecurityController(masterPassword, securityPrompts))
    private val securityTab = JScrollPane(securityPanel)

    private val themeCombo = JComboBox(ThemeCatalog.entries.toTypedArray())
    private val uiFontCombo = JComboBox<String>()
    private val uiSizeSpinner = sizeSpinner()
    private val editorFontCombo = JComboBox<String>()
    private val editorSizeSpinner = sizeSpinner()
    private val ligaturesCheck = JCheckBox(Messages.text("settings.ligatures"))
    private val accentField = JTextField(ACCENT_COLUMNS)
    private val accentChooseButton = JButton(Messages.text("settings.accent.choose"))
    private val accentResetButton = JButton(Messages.text("settings.accent.reset"))
    private val lightSchemeCombo = JComboBox(SyntaxSchemes.entries.toTypedArray())
    private val darkSchemeCombo = JComboBox(SyntaxSchemes.entries.toTypedArray())
    private val compactnessCombo = JComboBox(Compactness.entries.toTypedArray())
    private val zoomCombo = JComboBox(Density.ZOOM_STEPS.toTypedArray())
    private val feedbackLabel = JLabel(" ")
    private val aboutButton = JButton(Messages.text("settings.about"))
    private val subscription: AutoCloseable
    private var updating = false
    private var closed = false

    init {
        configureRenderers()
        tabs.addTab(Messages.text("settings.tab.appearance"), JScrollPane(appearancePanel()))
        tabs.addTab(Messages.text("settings.tab.shortcuts"), shortcutsPanel())
        tabs.addTab(Messages.text("settings.tab.security"), securityTab)
        mcpTab?.let { tabs.addTab(Messages.text("settings.tab.mcp"), it) }
        add(tabs, BorderLayout.CENTER)
        add(footer(), BorderLayout.SOUTH)
        getAccessibleContext().accessibleName = Messages.text("settings.title")
        refresh(appearanceService.current())
        installListeners()
        subscription = appearanceService.addAppearanceListener { settings -> onEdt { refresh(settings) } }
        loadFontFamilies()
    }

    val hasMcpTab: Boolean get() = mcpPanel != null

    val selectedTabTitle: String? get() = tabs.selectedIndex.takeIf { it >= 0 }?.let(tabs::getTitleAt)

    fun selectMcpTab(): Boolean {
        val tab = mcpTab ?: return false
        tabs.selectedComponent = tab
        return true
    }

    fun selectSecurityTab() {
        tabs.selectedComponent = securityTab
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
        mcpSelector?.close()
        mcpPanel?.close()
        securityPanel.close()
    }

    private fun configureRenderers() {
        themeCombo.renderer = LabelRenderer<ThemeEntry> { it.displayName }
        lightSchemeCombo.renderer = LabelRenderer<SyntaxSchemeEntry> { it.displayName }
        darkSchemeCombo.renderer = LabelRenderer<SyntaxSchemeEntry> { it.displayName }
        compactnessCombo.renderer = LabelRenderer<Compactness> { compactnessLabel(it) }
        zoomCombo.renderer = LabelRenderer<Int> { Messages.text("settings.zoom.value", it.toString()) }
        uiFontCombo.renderer = LabelRenderer<String> { if (it.isEmpty()) Messages.text("settings.uiFont.default") else it }
        themeCombo.maximumRowCount = COMBO_ROWS
        uiFontCombo.maximumRowCount = COMBO_ROWS
        editorFontCombo.maximumRowCount = COMBO_ROWS
        accentField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("settings.accent.placeholder"))
        feedbackLabel.foreground = UIManager.getColor("Component.error.focusedBorderColor") ?: FALLBACK_ERROR_COLOR
    }

    private fun appearancePanel(): JComponent {
        val form = FormBuilder()
        form.section(Messages.text("settings.section.theme"))
        form.row("settings.theme", themeCombo)
        form.row("settings.accent", accentField, accentChooseButton, accentResetButton)
        form.section(Messages.text("settings.section.fonts"))
        form.row("settings.uiFont", uiFontCombo, labelled(uiSizeSpinner, "settings.fontSize"))
        form.row("settings.editorFont", editorFontCombo, labelled(editorSizeSpinner, "settings.fontSize"))
        form.row(null, ligaturesCheck)
        form.section(Messages.text("settings.section.syntax"))
        form.row("settings.syntaxScheme.light", lightSchemeCombo)
        form.row("settings.syntaxScheme.dark", darkSchemeCombo)
        form.section(Messages.text("settings.section.density"))
        form.row("settings.compactness", compactnessCombo)
        form.row("settings.zoom", zoomCombo)
        form.row(null, feedbackLabel)
        return form.finish()
    }

    private fun shortcutsPanel(): JComponent {
        val panel = JPanel(BorderLayout(0, GAP))
        panel.border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        val hint = Messages.text("settings.shortcuts.hint", shortcutScheme.platform.menuLabel)
        panel.add(JLabel(hint), BorderLayout.NORTH)
        val table = JTable(ShortcutTableModel(shortcutScheme.rows()))
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.autoCreateRowSorter = true
        table.fillsViewportHeight = true
        table.accessibleContext.accessibleName = Messages.text("settings.tab.shortcuts")
        panel.add(JScrollPane(table), BorderLayout.CENTER)
        return panel
    }

    private fun footer(): JComponent {
        val panel = JPanel(FlowLayout(FlowLayout.LEADING, GAP, GAP))
        aboutButton.addActionListener { AboutDialog.show(this) }
        panel.add(aboutButton)
        return panel
    }

    private fun installListeners() {
        themeCombo.addActionListener {
            (themeCombo.selectedItem as? ThemeEntry)?.let { submit(SettingsChange.Theme(it.choice)) }
        }
        uiFontCombo.addActionListener {
            (uiFontCombo.selectedItem as? String)?.let { submit(SettingsChange.UiFontFamily(it)) }
        }
        editorFontCombo.addActionListener {
            (editorFontCombo.selectedItem as? String)?.let { submit(SettingsChange.EditorFontFamily(it)) }
        }
        uiSizeSpinner.addChangeListener { submit(SettingsChange.UiFontSize(spinnerValue(uiSizeSpinner))) }
        editorSizeSpinner.addChangeListener { submit(SettingsChange.EditorFontSize(spinnerValue(editorSizeSpinner))) }
        ligaturesCheck.addActionListener { submit(SettingsChange.Ligatures(ligaturesCheck.isSelected)) }
        lightSchemeCombo.addActionListener {
            (lightSchemeCombo.selectedItem as? SyntaxSchemeEntry)?.let { submit(SettingsChange.LightSyntaxScheme(it.id)) }
        }
        darkSchemeCombo.addActionListener {
            (darkSchemeCombo.selectedItem as? SyntaxSchemeEntry)?.let { submit(SettingsChange.DarkSyntaxScheme(it.id)) }
        }
        compactnessCombo.addActionListener {
            (compactnessCombo.selectedItem as? Compactness)?.let { submit(SettingsChange.DensityCompactness(it)) }
        }
        zoomCombo.addActionListener {
            (zoomCombo.selectedItem as? Int)?.let { submit(SettingsChange.Zoom(it)) }
        }
        accentField.addActionListener { submitAccent(accentField.text) }
        accentField.addFocusListener(object : FocusAdapter() {
            override fun focusLost(event: FocusEvent?) = submitAccent(accentField.text)
        })
        accentChooseButton.addActionListener { chooseAccent() }
        accentResetButton.addActionListener { submitAccent(AppearanceSettings.THEME_ACCENT) }
    }

    private fun submitAccent(text: String) {
        val normalized = SettingsForm.normalizeAccent(text)
        if (normalized != null && normalized == appearanceService.current().accentColor) {
            accentField.text = normalized
            feedbackLabel.text = " "
            return
        }
        submit(SettingsChange.AccentColor(text))
    }

    private fun chooseAccent() {
        val current = appearanceService.current().accentColor
        val initial = if (current.isEmpty()) UIManager.getColor("Component.accentColor") else Color.decode(current)
        val chosen = JColorChooser.showDialog(this, Messages.text("settings.accent.dialog"), initial) ?: return
        submitAccent(SettingsForm.accentHex(chosen.rgb))
    }

    private fun submit(change: SettingsChange) {
        if (updating || closed) return
        when (val result = SettingsForm.apply(appearanceService.current(), change)) {
            is SettingsFormResult.Accepted -> {
                feedbackLabel.text = " "
                if (result.settings != appearanceService.current()) appearanceService.apply(result.settings)
            }
            is SettingsFormResult.Rejected -> feedbackLabel.text = Messages.text(result.messageKey)
        }
    }

    private fun refresh(settings: AppearanceSettings) {
        if (closed) return
        updating = true
        try {
            themeCombo.selectedItem = ThemeCatalog.entryFor(settings.theme)
            select(uiFontCombo, settings.uiFontFamily)
            select(editorFontCombo, settings.editorFontFamily)
            uiSizeSpinner.value = settings.uiFontSize
            editorSizeSpinner.value = settings.editorFontSize
            ligaturesCheck.isSelected = settings.ligatures
            if (!accentField.isFocusOwner) accentField.text = settings.accentColor
            lightSchemeCombo.selectedItem = SyntaxSchemes.find(settings.lightSyntaxScheme)
            darkSchemeCombo.selectedItem = SyntaxSchemes.find(settings.darkSyntaxScheme)
            compactnessCombo.selectedItem = settings.density.compactness
            zoomCombo.selectedItem = settings.density.zoomPercent
        } finally {
            updating = false
        }
    }

    private fun select(combo: JComboBox<String>, family: String) {
        val model = combo.model as DefaultComboBoxModel<String>
        if (model.size == 0) model.addElement(family)
        val index = (0 until model.size).firstOrNull { model.getElementAt(it).equals(family, ignoreCase = true) }
        combo.selectedIndex = index ?: -1
    }

    private fun loadFontFamilies() {
        val worker = object : SwingWorker<FontFamilies, Unit>() {
            override fun doInBackground(): FontFamilies =
                FontFamilies(listOf("") + EditorFontCatalog.allFamilies, EditorFontCatalog.families)

            override fun done() {
                if (closed) return
                try {
                    populate(get())
                } catch (failure: ExecutionException) {
                    AppLogger.warn("Font families could not be listed (${failure.cause?.javaClass?.simpleName})")
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        worker.execute()
    }

    private fun populate(families: FontFamilies) {
        updating = true
        try {
            uiFontCombo.model = DefaultComboBoxModel(families.ui.toTypedArray())
            editorFontCombo.model = DefaultComboBoxModel(families.editor.toTypedArray())
        } finally {
            updating = false
        }
        refresh(appearanceService.current())
    }

    private fun labelled(component: JComponent, key: String): JComponent {
        val panel = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        val label = JLabel(Messages.text(key))
        label.labelFor = component
        panel.add(label)
        panel.add(component)
        return panel
    }

    private fun sizeSpinner(): JSpinner {
        val spinner = JSpinner(
            SpinnerNumberModel(
                AppearanceSettings.DEFAULT_UI_FONT_SIZE,
                AppearanceSettings.MIN_FONT_SIZE,
                AppearanceSettings.MAX_FONT_SIZE,
                1
            )
        )
        spinner.preferredSize = Dimension(SPINNER_WIDTH, spinner.preferredSize.height)
        return spinner
    }

    private fun spinnerValue(spinner: JSpinner): Int = (spinner.value as Number).toInt()

    private fun compactnessLabel(compactness: Compactness): String =
        Messages.textOrNull("settings.compactness." + compactness.name.lowercase(Locale.ROOT))
            ?: compactness.name.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    private class FormBuilder {
        private val panel = JPanel(GridBagLayout())
        private var row = 0

        init {
            panel.border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        }

        fun section(title: String) {
            val label = JLabel(title)
            label.font = label.font.deriveFont(Font.BOLD)
            val constraints = constraints(0, 2, 1.0)
            constraints.insets = Insets(if (row == 0) 0 else SECTION_GAP, 0, GAP, 0)
            panel.add(label, constraints)
            row++
        }

        fun row(labelKey: String?, vararg components: JComponent) {
            if (labelKey != null) {
                val label = JLabel(Messages.text(labelKey))
                label.labelFor = components.first()
                panel.add(label, constraints(0, 1, 0.0))
            }
            val holder = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
            components.forEach { holder.add(it) }
            panel.add(holder, constraints(1, 1, 1.0))
            row++
        }

        fun finish(): JComponent {
            val filler = constraints(0, 2, 1.0)
            filler.weighty = 1.0
            panel.add(JPanel(), filler)
            return panel
        }

        private fun constraints(column: Int, width: Int, weight: Double): GridBagConstraints =
            GridBagConstraints().apply {
                gridx = column
                gridy = row
                gridwidth = width
                weightx = weight
                anchor = GridBagConstraints.LINE_START
                fill = GridBagConstraints.NONE
                insets = Insets(GAP / 2, 0, GAP / 2, GAP)
            }
    }

    companion object {
        private const val PADDING = 12
        private const val GAP = 8
        private const val SECTION_GAP = 16
        private const val ACCENT_COLUMNS = 9
        private const val COMBO_ROWS = 16
        private const val SPINNER_WIDTH = 64
        private const val DIALOG_WIDTH = 760
        private const val DIALOG_HEIGHT = 620
        private const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        private val FALLBACK_ERROR_COLOR = Color(0xC0, 0x30, 0x30)

        fun showDialog(
            owner: Component?,
            appearanceService: AppearanceService,
            shortcutScheme: KeyboardShortcutScheme = KeyboardShortcutScheme(),
            mcpController: McpServerController? = null,
            openMcpTab: Boolean = false,
            masterPassword: MasterPasswordControl? = null,
            openSecurityTab: Boolean = false,
            onMcpHelp: (() -> Unit)? = null
        ): JDialog {
            val window = owner?.let { it as? Window ?: SwingUtilities.getWindowAncestor(it) }
            val area = SettingsArea(
                appearanceService, shortcutScheme, mcpController, masterPassword, onMcpHelp = onMcpHelp
            )
            if (openMcpTab) area.selectMcpTab()
            if (openSecurityTab) area.selectSecurityTab()
            val dialog = JDialog(window, Messages.text("settings.title"))
            dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            dialog.contentPane = area
            dialog.addWindowListener(object : WindowAdapter() {
                override fun windowClosed(event: WindowEvent?) = area.close()
            })
            dialog.size = Dimension(DIALOG_WIDTH, DIALOG_HEIGHT)
            DialogSupport.prepare(dialog, window)
            dialog.isVisible = true
            return dialog
        }
    }
}
