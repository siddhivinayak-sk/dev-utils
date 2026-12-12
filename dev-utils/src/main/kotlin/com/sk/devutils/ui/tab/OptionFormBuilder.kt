package com.sk.devutils.ui.tab

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.editor.EditorCharsets
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.AbstractButton
import javax.swing.Box
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTextArea
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SpinnerNumberModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.basic.BasicHTML
import javax.swing.text.View
import kotlin.math.ceil
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.JTextComponent

class OptionForm internal constructor(val state: OptionFormState) : JPanel(GridBagLayout()), Scrollable {
    private val bindings = LinkedHashMap<String, ControlBinding>()
    private val labels = HashMap<String, JLabel>()
    private val labelCells = HashMap<String, JComponent>()
    private val helpIcons = HashMap<String, JLabel>()
    private val changeListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val generalLabel = JLabel()
    private var syncing = false

    val hasOptions: Boolean
        get() = state.options.isNotEmpty()

    internal fun bind(binding: ControlBinding, label: JLabel, labelCell: JComponent, helpIcon: JLabel?) {
        val key = binding.option.key
        bindings[key] = binding
        labels[key] = label
        labelCells[key] = labelCell
        if (helpIcon != null) helpIcons[key] = helpIcon
    }

    fun labelFor(key: String): JLabel? = labels[key]

    fun helpIconFor(key: String): JLabel? = helpIcons[key]

    fun componentFor(key: String): JComponent? = bindings[key]?.component

    fun errorLabelFor(key: String): JLabel? = bindings[key]?.errorLabel

    override fun doLayout() {
        var resized = false
        bindings.values.forEach { binding ->
            relaxMinimumWidth(binding.component)
            resized = fitWrappedLabel(binding.errorLabel, binding.component.width) || resized
        }
        resized = fitWrappedLabel(generalLabel, width - insets.left - insets.right - CELL_GAP * 2) || resized
        super.doLayout()
        if (resized) SwingUtilities.invokeLater { revalidate() }
    }

    private fun fitWrappedLabel(label: JLabel, availableWidth: Int): Boolean {
        val before = label.preferredSize.takeIf { label.isPreferredSizeSet }
        label.preferredSize = null
        label.minimumSize = null
        val natural = label.preferredSize
        val view = label.getClientProperty(BasicHTML.propertyKey) as? View
        val size = if (view == null || availableWidth <= 0 || natural.width <= availableWidth) {
            null
        } else {
            view.setSize(availableWidth.toFloat(), 0f)
            val labelInsets = label.insets
            val height = ceil(view.getPreferredSpan(View.Y_AXIS)).toInt() + labelInsets.top + labelInsets.bottom
            Dimension(availableWidth, height)
        }
        label.preferredSize = size
        val shown = size ?: natural
        label.minimumSize = Dimension(minOf(shown.width, MIN_FIELD_WIDTH), shown.height)
        return before != size
    }

    override fun getMinimumSize(): Dimension {
        if (isMinimumSizeSet) return super.getMinimumSize()
        val labelWidth = labelCells.values.filter { it.isVisible }.maxOfOrNull { it.preferredSize.width } ?: 0
        val width = labelWidth + MIN_FIELD_WIDTH + CELL_GAP * 4 + insets.left + insets.right
        return Dimension(minOf(width, preferredSize.width), 0)
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = SCROLL_UNIT

    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int {
        val extent = if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width
        return (extent - SCROLL_UNIT).coerceAtLeast(SCROLL_UNIT)
    }

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean {
        val viewport = parent as? JViewport ?: return false
        return viewport.height > preferredSize.height
    }

    private fun relaxMinimumWidth(component: JComponent) {
        component.minimumSize = null
        val preferred = component.preferredSize
        component.minimumSize = Dimension(minOf(preferred.width, MIN_FIELD_WIDTH), preferred.height)
    }

    fun setDerived(values: Map<String, String>): Boolean {
        if (!state.setDerived(values)) return false
        refreshFindings()
        return true
    }

    internal fun finishLayout(row: Int) {
        generalLabel.isVisible = false
        add(generalLabel, constraints(0, row, 2, GridBagConstraints.HORIZONTAL, 1.0))
        add(JPanel().apply { isOpaque = false }, constraints(0, row + 1, 2, GridBagConstraints.BOTH, 1.0, 1.0))
        syncControls()
        refreshFindings()
    }

    fun addChangeListener(listener: (String) -> Unit): AutoCloseable {
        changeListeners.add(listener)
        return AutoCloseable { changeListeners.remove(listener) }
    }

    var sharedGroups: List<List<String>> = emptyList()

    fun setValues(values: Map<String, String>) {
        state.replaceAll(values)
        fillSharedFromGroup(values)
        syncControls()
        refreshFindings()
    }

    private fun fillSharedFromGroup(given: Map<String, String>) {
        for (group in sharedGroups) {
            val source = group.firstOrNull { !given[it].isNullOrEmpty() } ?: continue
            val value = given.getValue(source)
            group.filter { it != source && given[it].isNullOrEmpty() && accepts(it, value) }.forEach { state.update(it, value) }
        }
    }

    private fun mirrorShared(key: String, old: String?, value: String): List<String> {
        val changed = mutableListOf<String>()
        val visible = state.visibleKeys()
        for (group in sharedGroups.filter { key in it }) {
            for (member in group) {
                if (member == key || member in visible || value.isEmpty() || !accepts(member, value)) continue
                val current = state.value(member).orEmpty()
                val untouched = current.isEmpty() || current == old || current == defaultOf(member)
                if (untouched && !losesPrivateKey(current, value) && state.update(member, value)) {
                    bindings[member]?.let { syncBinding(it) }
                    changed += member
                }
            }
        }
        return changed
    }

    private fun losesPrivateKey(current: String, value: String): Boolean =
        PRIVATE_PEM.containsMatchIn(current) && !PRIVATE_PEM.containsMatchIn(value)

    private fun accepts(key: String, value: String): Boolean = when (val option = state.options.firstOrNull { it.key == key }) {
        null -> false
        is UtilityOption.Choice -> value in option.values
        is UtilityOption.TextField -> true
        else -> false
    }

    private fun defaultOf(key: String): String? = when (val option = state.options.firstOrNull { it.key == key }) {
        is UtilityOption.Choice -> option.default
        is UtilityOption.TextField -> option.default
        else -> null
    }

    private fun syncBinding(binding: ControlBinding) {
        syncing = true
        try {
            binding.write(state.value(binding.option.key).orEmpty())
        } finally {
            syncing = false
        }
    }

    fun resetToDefaults() {
        val before = state.values
        setValues(emptyMap())
        val after = state.values
        val changed = state.options.map { it.key }.filter { before[it] != after[it] }
        changed.forEach { key -> changeListeners.forEach { it(key) } }
    }

    fun refreshFindings() {
        val visible = state.visibleKeys()
        for (binding in bindings.values) {
            val key = binding.option.key
            val shown = key in visible
            labels[key]?.isVisible = shown
            labelCells[key]?.isVisible = shown
            helpIcons[key]?.isVisible = shown
            binding.component.isVisible = shown
            render(binding, if (shown) state.findingFor(key) else null)
        }
        val general = state.generalFindings
        generalLabel.text = general.joinToString(" ") { describe(it) }
        generalLabel.foreground = errorColor()
        generalLabel.isVisible = general.isNotEmpty()
        revalidate()
        repaint()
    }

    fun markFindings(findings: List<UtilityFinding>) {
        if (state.applyUtilityFindings(state.beginValidation(), findings)) refreshFindings()
    }

    internal fun controlChanged(key: String, value: String) {
        if (syncing) return
        val old = state.value(key)
        if (!state.update(key, value)) return
        val mirrored = mirrorShared(key, old, value)
        refreshFindings()
        (listOf(key) + mirrored).forEach { changed -> changeListeners.forEach { it(changed) } }
    }

    private fun syncControls() {
        syncing = true
        try {
            for (binding in bindings.values) {
                binding.write(state.value(binding.option.key).orEmpty())
            }
        } finally {
            syncing = false
        }
    }

    private fun render(binding: ControlBinding, finding: UtilityFinding?) {
        binding.outlineTarget.putClientProperty(OUTLINE_PROPERTY, if (finding == null) null else OUTLINE_ERROR)
        binding.errorLabel.isVisible = finding != null
        binding.errorLabel.foreground = errorColor()
        binding.errorLabel.text = finding?.let { "<html>" + escape(describe(it)) + "</html>" }.orEmpty()
        binding.errorLabel.toolTipText = finding?.let { allowedText(it.allowedValues, Int.MAX_VALUE) }
        binding.outlineTarget.repaint()
    }

    internal companion object {
        const val OUTLINE_PROPERTY = "JComponent.outline"
        const val OUTLINE_ERROR = "error"
        private const val MAX_ALLOWED_SHOWN = 8
        private val FALLBACK_ERROR = Color(0xC6, 0x28, 0x28)

        fun describe(finding: UtilityFinding): String {
            val allowed = allowedText(finding.allowedValues, MAX_ALLOWED_SHOWN)
            return if (allowed == null) finding.reason else finding.reason + " " + allowed
        }

        fun allowedText(values: List<String>, limit: Int): String? {
            if (values.isEmpty()) return null
            val shown = values.take(limit).joinToString(", ")
            val more = if (values.size > limit) ", …" else ""
            return Messages.text("option.allowed.label", shown + more)
        }

        fun errorColor(): Color =
            UIManager.getColor("Component.error.focusedBorderColor") ?: UIManager.getColor("Actions.Red") ?: FALLBACK_ERROR

        fun escape(text: String): String =
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        fun constraints(
            column: Int,
            row: Int,
            width: Int,
            fill: Int,
            weightX: Double,
            weightY: Double = 0.0
        ): GridBagConstraints = GridBagConstraints().apply {
            gridx = column
            gridy = row
            gridwidth = width
            this.fill = fill
            weightx = weightX
            weighty = weightY
            anchor = GridBagConstraints.NORTHWEST
            insets = Insets(CELL_GAP, CELL_GAP, CELL_GAP, CELL_GAP)
        }

        private const val CELL_GAP = 3
        private val PRIVATE_PEM = Regex("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----|\"d\"\\s*:")
        private const val SCROLL_UNIT = 16
        const val MIN_FIELD_WIDTH = 120
    }
}

internal class ControlBinding(
    val option: UtilityOption,
    val component: JComponent,
    val outlineTarget: JComponent,
    val errorLabel: JLabel,
    val labelTarget: JComponent = component,
    val write: (String) -> Unit
)

object OptionFormBuilder {
    private const val TEXT_ROWS = 2
    private const val TEXT_COLUMNS = 22
    private const val EDITOR_PROPERTY = "editor"
    private const val HELP_ICON_GAP = 4
    private const val MAX_LABEL_WIDTH = 240
    private const val MIN_LABEL_WIDTH = 80
    const val REVEAL_STYLE = "showRevealButton: true"

    const val FILTER_THRESHOLD = 30

    fun build(
        state: OptionFormState,
        utilityId: String? = null,
        support: OptionFieldSupport = OptionFieldSupport(),
        onOptionHelp: (String) -> Unit = {}
    ): OptionForm {
        val form = OptionForm(state)
        form.isOpaque = false
        var row = 0
        for (option in state.options) {
            val binding = controlFor(form, option, utilityId, support)
            val label = JLabel(option.label)
            label.labelFor = binding.labelTarget
            binding.component.accessibleContext.accessibleName = option.label
            if (binding.labelTarget !== binding.component) {
                binding.labelTarget.accessibleContext.accessibleName =
                    if (binding.component is CheckListField && binding.component.filterField === binding.labelTarget) {
                        Messages.text("option.multiChoice.filter", option.label)
                    } else {
                        option.label
                    }
            }
            val help = OptionLabels.help(utilityId, option)
            val helpIcon = help?.let { helpIcon(option, it, onOptionHelp) }
            if (help != null) {
                label.toolTipText = help
                applyHelp(binding, help)
            }
            val labelCell = labelCell(label, helpIcon)
            form.add(labelCell, OptionForm.constraints(0, row, 1, GridBagConstraints.NONE, 0.0))
            form.add(binding.component, OptionForm.constraints(1, row, 1, GridBagConstraints.HORIZONTAL, 1.0))
            binding.errorLabel.isVisible = false
            form.add(binding.errorLabel, OptionForm.constraints(1, row + 1, 1, GridBagConstraints.HORIZONTAL, 1.0))
            form.bind(binding, label, labelCell, helpIcon)
            row += 2
        }
        form.finishLayout(row)
        return form
    }

    private fun wrapLongLabel(label: JLabel) {
        val text = label.text
        if (label.preferredSize.width <= MAX_LABEL_WIDTH) return
        val escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        label.text = "<html><body style='width:${MAX_LABEL_WIDTH}pt'>$escaped</body></html>"
        label.minimumSize = Dimension(MIN_LABEL_WIDTH, label.preferredSize.height)
        if (label.toolTipText == null) label.toolTipText = text
    }

    private fun labelCell(label: JLabel, helpIcon: JLabel?): JComponent {
        wrapLongLabel(label)
        if (helpIcon == null) return label
        return Box.createHorizontalBox().apply {
            add(label)
            add(Box.createHorizontalStrut(HELP_ICON_GAP))
            add(helpIcon)
        }
    }

    private fun helpIcon(option: UtilityOption, help: String, onOptionHelp: (String) -> Unit): JLabel = JLabel(ActionIcons.info()).apply {
        toolTipText = help
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) = onOptionHelp(option.key)
        })
        accessibleContext.accessibleName = Messages.text("option.help.accessible", option.label)
        accessibleContext.accessibleDescription = help
    }

    private fun applyHelp(binding: ControlBinding, help: String) {
        val component = binding.component
        component.accessibleContext.accessibleDescription = help
        binding.labelTarget.accessibleContext.accessibleDescription = help
        ((component as? JScrollPane)?.viewport?.view as? JComponent)?.accessibleContext?.accessibleDescription = help
        applyTooltip(component, help)
    }

    private fun applyTooltip(component: JComponent, help: String) {
        component.toolTipText = help
        for (child in component.components) {
            if (child is AbstractButton && child.toolTipText != null) continue
            if (child is JComponent) applyTooltip(child, help)
        }
    }

    private fun controlFor(
        form: OptionForm,
        option: UtilityOption,
        utilityId: String?,
        support: OptionFieldSupport
    ): ControlBinding = when (option) {
        is UtilityOption.Choice -> choiceControl(form, option, utilityId)
        is UtilityOption.MultiChoice -> multiChoiceControl(form, option, utilityId)
        is UtilityOption.Toggle -> toggleControl(form, option)
        is UtilityOption.IntRange -> integerControl(form, option)
        is UtilityOption.TextField -> textControl(form, option, support)
        is UtilityOption.Charset -> charsetControl(form, option)
    }

    private fun choiceControl(form: OptionForm, option: UtilityOption.Choice, utilityId: String?): ControlBinding {
        val labels = option.values.associateWith { OptionLabels.choice(utilityId, option, it) }
        val labelOf = { value: String -> labels[value] ?: value }
        if (option.values.size > FILTER_THRESHOLD) return filterChoiceControl(form, option, labelOf)
        val combo = JComboBox(option.values.toTypedArray())
        combo.renderer = ChoiceCellRenderer(labelOf)
        combo.addActionListener { form.controlChanged(option.key, combo.selectedItem as? String ?: "") }
        return ControlBinding(option, combo, combo, JLabel()) { value ->
            if (value in option.values) combo.selectedItem = value else combo.selectedIndex = -1
        }
    }

    private fun filterChoiceControl(
        form: OptionForm,
        option: UtilityOption.Choice,
        labelOf: (String) -> String
    ): ControlBinding {
        val combo = FilterComboBox(option.values, labelOf)
        combo.addActionListener { combo.committedValue?.let { form.controlChanged(option.key, it) } }
        return ControlBinding(option, combo, combo, JLabel(), combo.editorField) { value -> combo.select(value) }
    }

    private fun multiChoiceControl(form: OptionForm, option: UtilityOption.MultiChoice, utilityId: String?): ControlBinding {
        val field = CheckListField(option, { OptionLabels.choice(utilityId, option, it) }) { value ->
            form.controlChanged(option.key, value)
        }
        return ControlBinding(option, field, field.scrollPane, JLabel(), field.filterField ?: field) { value -> field.setValue(value) }
    }

    private fun toggleControl(form: OptionForm, option: UtilityOption.Toggle): ControlBinding {
        val box = JCheckBox()
        box.addItemListener { form.controlChanged(option.key, box.isSelected.toString()) }
        return ControlBinding(option, box, box, JLabel()) { value -> box.isSelected = value == OptionValidator.TRUE_VALUE }
    }

    private fun integerControl(form: OptionForm, option: UtilityOption.IntRange): ControlBinding {
        val initial = option.default.coerceIn(option.min, option.max)
        val spinner = JSpinner(SpinnerNumberModel(initial, option.min, option.max, 1))
        val editor = JSpinner.NumberEditor(spinner, "#")
        spinner.editor = editor
        val field = editor.textField
        spinner.addChangeListener { form.controlChanged(option.key, spinner.value.toString()) }
        onTextChange(field) { form.controlChanged(option.key, field.text) }
        return ControlBinding(option, spinner, spinner, JLabel()) { value ->
            val number = value.trim().toIntOrNull()
            if (number != null && number in option.min..option.max) spinner.value = number else field.text = value
        }
    }

    private fun textControl(form: OptionForm, option: UtilityOption.TextField, support: OptionFieldSupport): ControlBinding {
        if (option.secret && option.rows <= 1) return passwordControl(form, option)
        if (option.secret) return secretBlockControl(form, option, support)
        val area = JTextArea(maxOf(TEXT_ROWS, option.rows), TEXT_COLUMNS)
        area.lineWrap = true
        area.wrapStyleWord = false
        area.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null)
        area.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null)
        area.accessibleContext.accessibleName = option.label
        onTextChange(area) { form.controlChanged(option.key, area.text) }
        val write = { value: String ->
            area.text = value
            area.caretPosition = 0
        }
        if (option.fileLoad == FileLoad.NONE) {
            val scroll = JScrollPane(area)
            return ControlBinding(option, scroll, scroll, JLabel(), write = write)
        }
        val block = TextBlockField(option, area, support)
        return ControlBinding(option, block, block.scrollPane, JLabel(), area, write)
    }

    private fun passwordControl(form: OptionForm, option: UtilityOption.TextField): ControlBinding {
        val field = JPasswordField(TEXT_COLUMNS)
        field.putClientProperty(FlatClientProperties.STYLE, REVEAL_STYLE)
        onTextChange(field) { form.controlChanged(option.key, String(field.password)) }
        return ControlBinding(option, field, field, JLabel()) { value -> field.text = value }
    }

    private fun secretBlockControl(
        form: OptionForm,
        option: UtilityOption.TextField,
        support: OptionFieldSupport
    ): ControlBinding {
        val field = SecretBlockField(option, support, { form.state.values }) { value -> form.controlChanged(option.key, value) }
        return ControlBinding(option, field, field, JLabel()) { value -> field.setText(value) }
    }

    private fun charsetControl(form: OptionForm, option: UtilityOption.Charset): ControlBinding {
        val names = EditorCharsets.selectable.map { it.name() }
        val combo = JComboBox(names.toTypedArray())
        combo.isEditable = true
        combo.addActionListener { form.controlChanged(option.key, combo.selectedItem?.toString().orEmpty()) }
        val attach = {
            (combo.editor?.editorComponent as? JTextComponent)?.let { text ->
                onTextChange(text) { form.controlChanged(option.key, text.text) }
            }
        }
        attach()
        combo.addPropertyChangeListener(EDITOR_PROPERTY) { attach() }
        return ControlBinding(option, combo, combo, JLabel()) { value -> combo.selectedItem = value }
    }

    private fun onTextChange(component: JTextComponent, action: () -> Unit) {
        component.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = action()
            override fun removeUpdate(event: DocumentEvent) = action()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
    }
}
