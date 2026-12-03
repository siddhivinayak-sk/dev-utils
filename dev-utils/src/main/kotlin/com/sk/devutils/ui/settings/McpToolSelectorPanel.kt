package com.sk.devutils.ui.settings

import com.sk.devutils.app.McpSelectionState
import com.sk.devutils.app.McpServerController
import com.sk.devutils.i18n.Messages
import com.sk.devutils.mcp.ToolProfile
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.ItemEvent
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSpinner
import javax.swing.JTextField
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class McpToolSelectorPanel(
    private val controller: McpServerController,
    private val unavailable: () -> Map<String, String> = { emptyMap() },
    private val onHelp: (() -> Unit)? = null,
    private val confirm: (Component, String, String) -> Boolean = McpSelectorDialogs::confirm
) : JPanel(BorderLayout(GAP, GAP)), AutoCloseable {

    private class GroupBox(val box: JCheckBox, val label: String, val names: List<String>)

    private val profileCombo = JComboBox(ToolProfile.entries.toTypedArray())
    private val search = JTextField(SEARCH_COLUMNS)
    private val selectAll = JButton(Messages.text("settings.mcp.selector.selectAll"))
    private val selectNone = JButton(Messages.text("settings.mcp.selector.selectNone"))
    private val reset = JButton(Messages.text("settings.mcp.selector.reset"))
    private val counts = JLabel(" ")
    private val saveError = JLabel(" ")
    private val toolList = JPanel()
    private val unavailableLabel = JLabel(" ")
    private val resultSize = JSpinner(SpinnerNumberModel(1, 1, MAX_RESULT_MIB, 1))
    private val resultWarning = JLabel(" ")
    private val privateAddresses = JCheckBox(Messages.text("settings.mcp.private"))
    private val privateWarning = JLabel(" ")
    private val fileList = FileAllowListPanel(onChange = { controller.setFileAllowList(it) })
    private val hostList = HostAllowListPanel { controller.setHostAllowList(it) }

    private val toolBoxes = LinkedHashMap<String, JCheckBox>()
    private val groupBoxes = ArrayList<GroupBox>()
    private var entries: List<McpToolEntry> = emptyList()
    private var builtSignature: List<String>? = null
    private var updating = false
    private var closed = false
    private val subscription: AutoCloseable

    init {
        border = BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING)
        profileCombo.renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                selected: Boolean,
                focus: Boolean
            ): Component {
                val text = (value as? ToolProfile)?.let { Messages.text("settings.mcp.profile.${it.id}") } ?: ""
                return super.getListCellRendererComponent(list, text, index, selected, focus)
            }
        }
        profileCombo.accessibleContext.accessibleName = Messages.text("settings.mcp.profile")
        search.accessibleContext.accessibleName = Messages.text("settings.mcp.selector.search")
        search.toolTipText = Messages.text("settings.mcp.selector.search")
        resultSize.accessibleContext.accessibleName = Messages.text("settings.mcp.resultSize")
        counts.accessibleContext.accessibleName = Messages.text("settings.mcp.selector.countsName")
        toolList.layout = BoxLayout(toolList, BoxLayout.Y_AXIS)
        add(header(), BorderLayout.NORTH)
        val scroll = JScrollPane(toolList)
        scroll.preferredSize = java.awt.Dimension(LIST_WIDTH, LIST_HEIGHT)
        scroll.accessibleContext.accessibleName = Messages.text("settings.mcp.selector.title")
        val center = JPanel()
        center.layout = BoxLayout(center, BoxLayout.Y_AXIS)
        center.add(scroll)
        center.add(unavailableLabel)
        center.add(fileList)
        center.add(hostList)
        center.add(accessControls())
        add(center, BorderLayout.CENTER)
        add(saveError, BorderLayout.SOUTH)
        getAccessibleContext().accessibleName = Messages.text("settings.mcp.selector.title")
        wire()
        subscription = controller.addSelectionListener { state -> onEdt { render(state) } }
        render(controller.selection)
    }

    val enabledCountText: String get() = counts.text

    val visibleToolNames: List<String> get() = toolBoxes.keys.toList()

    fun setSearchText(text: String) {
        search.text = text
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
    }

    private fun header(): JComponent {
        val bar = JPanel()
        bar.layout = BoxLayout(bar, BoxLayout.Y_AXIS)
        val title = JLabel(Messages.text("settings.mcp.selector.title"))
        title.font = title.font.deriveFont(Font.BOLD)
        val first = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        first.add(title)
        if (onHelp != null) {
            val help = JButton(Messages.text("settings.mcp.help"))
            help.accessibleContext.accessibleName = Messages.text("settings.mcp.help.name")
            help.addActionListener { onHelp.invoke() }
            first.add(help)
        }
        val second = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        val profileLabel = JLabel(Messages.text("settings.mcp.profile"))
        profileLabel.labelFor = profileCombo
        second.add(profileLabel)
        second.add(profileCombo)
        val searchLabel = JLabel(Messages.text("settings.mcp.selector.search"))
        searchLabel.labelFor = search
        second.add(searchLabel)
        second.add(search)
        val third = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        third.add(selectAll)
        third.add(selectNone)
        third.add(reset)
        third.add(counts)
        bar.add(first)
        bar.add(second)
        bar.add(third)
        return bar
    }

    private fun accessControls(): JComponent {
        val panel = JPanel()
        panel.layout = BoxLayout(panel, BoxLayout.Y_AXIS)
        panel.border = BorderFactory.createTitledBorder(Messages.text("settings.mcp.access.title"))
        val size = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        val sizeLabel = JLabel(Messages.text("settings.mcp.resultSize"))
        sizeLabel.labelFor = resultSize
        size.add(sizeLabel)
        size.add(resultSize)
        size.add(resultWarning)
        val priv = JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0))
        priv.add(privateAddresses)
        priv.add(privateWarning)
        panel.add(size)
        panel.add(priv)
        return panel
    }

    private fun wire() {
        selectAll.addActionListener { selectEverything(true) }
        selectNone.addActionListener { selectEverything(false) }
        reset.addActionListener { controller.resetToDefaults() }
        profileCombo.addItemListener {
            if (!updating && it.stateChange == ItemEvent.SELECTED) {
                val profile = profileCombo.selectedItem as? ToolProfile ?: return@addItemListener
                if (profile != controller.selection.profile) controller.applyProfile(profile)
            }
        }
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent?) = rebuild()

            override fun removeUpdate(event: DocumentEvent?) = rebuild()

            override fun changedUpdate(event: DocumentEvent?) = rebuild()
        })
        resultSize.addChangeListener {
            if (!updating) controller.setMaxResultBytes(McpToolSelectorModel.resultBytes(resultSize.value as Int))
            refreshAccessWarnings()
        }
        privateAddresses.addActionListener {
            if (updating) return@addActionListener
            val wanted = privateAddresses.isSelected
            if (wanted && !confirm(this, Messages.text("settings.mcp.private.confirm"), Messages.text("settings.mcp.confirm.title"))) {
                privateAddresses.isSelected = false
            } else {
                controller.setAllowPrivateAddresses(wanted)
            }
            refreshAccessWarnings()
        }
    }

    private fun selectEverything(on: Boolean) {
        if (on) {
            val warnings = McpToolSelectorModel.confirmWarnings(entries, true)
            if (warnings.isNotEmpty() && !confirmEnable(entries.filter { !it.enabled }, warnings)) return
            controller.selectAll()
        } else {
            controller.selectNone()
        }
    }

    private fun render(state: McpSelectionState) {
        if (closed) return
        updating = true
        try {
            entries = McpToolSelectorModel.entries(controller.toolCatalog(), controller::utilityCategory)
            val signature = entries.map { it.name }.sorted()
            if (signature != builtSignature) buildList(signature) else syncRows()
            profileCombo.selectedItem = state.profile
            counts.text = Messages.text(
                "settings.mcp.selector.counts",
                McpToolSelectorModel.enabledCount(entries),
                entries.size,
                McpToolSelectorModel.tokenEstimate(entries)
            )
            fileList.setEntries(state.access.fileAllowList)
            hostList.setEntries(state.access.hostAllowList)
            resultSize.value = McpToolSelectorModel.resultMebibytes(state.access.maxResultBytes).coerceAtMost(MAX_RESULT_MIB)
            privateAddresses.isSelected = state.access.allowPrivateAddresses
            saveError.text = state.saveError ?: " "
            refreshAccessWarnings()
            renderUnavailable()
        } finally {
            updating = false
        }
    }

    private fun rebuild() {
        if (closed) return
        val wasUpdating = updating
        updating = true
        try {
            buildList(entries.map { it.name }.sorted())
        } finally {
            updating = wasUpdating
        }
    }

    private fun buildList(signature: List<String>) {
        builtSignature = signature
        toolBoxes.clear()
        groupBoxes.clear()
        toolList.removeAll()
        val groups = McpToolSelectorModel.groups(entries, search.text, ::categoryLabel)
        if (groups.isEmpty()) toolList.add(JLabel(Messages.text("settings.mcp.selector.none")))
        groups.forEach { group ->
            addGroup(group.entries.map { it.name }, categoryLabel(group.key), 0)
            group.actionGroups.forEach { action ->
                addGroup(action.entries.map { it.name }, Messages.text("settings.mcp.selector.actionGroup", action.id), INDENT)
                action.entries.forEach { addTool(it, INDENT * 2) }
            }
            group.ungrouped.forEach { addTool(it, INDENT) }
        }
        toolList.revalidate()
        toolList.repaint()
        syncRows()
    }

    private fun addGroup(names: List<String>, label: String, indent: Int) {
        val box = JCheckBox(label)
        box.font = box.font.deriveFont(Font.BOLD)
        box.accessibleContext.accessibleName = Messages.text("settings.mcp.selector.groupName", label)
        val group = GroupBox(box, label, names)
        groupBoxes.add(group)
        box.addActionListener {
            if (updating) return@addActionListener
            applyGroup(group, box.isSelected)
        }
        toolList.add(rowOf(box, null, indent))
    }

    private fun addTool(entry: McpToolEntry, indent: Int) {
        val box = JCheckBox(entry.title)
        box.toolTipText = entry.description
        box.accessibleContext.accessibleName = entry.title
        box.accessibleContext.accessibleDescription = entry.description + " " + badgeText(entry)
        toolBoxes[entry.name] = box
        box.addActionListener {
            if (updating) return@addActionListener
            applyTools(listOf(entry.name), box.isSelected)
        }
        val detail = JLabel(
            "<html><body style='width:${DETAIL_WIDTH}pt'>" + escape(entry.description) +
                "<br><i>" + escape(badgeText(entry)) + "</i></body></html>"
        )
        detail.border = BorderFactory.createEmptyBorder(0, CHECK_OFFSET, GAP, 0)
        toolList.add(rowOf(box, detail, indent))
    }

    private fun rowOf(box: JCheckBox, detail: JComponent?, indent: Int): JComponent {
        val row = JPanel(BorderLayout())
        row.border = BorderFactory.createEmptyBorder(0, indent, 0, 0)
        row.alignmentX = Component.LEFT_ALIGNMENT
        row.add(box, BorderLayout.NORTH)
        if (detail != null) row.add(detail, BorderLayout.CENTER)
        row.maximumSize = java.awt.Dimension(Int.MAX_VALUE, row.preferredSize.height)
        return row
    }

    private fun syncRows() {
        val byName = entries.associateBy { it.name }
        toolBoxes.forEach { (name, box) -> box.isSelected = byName[name]?.enabled == true }
        groupBoxes.forEach { group ->
            val members = group.names.mapNotNull { byName[it] }
            val on = members.count { it.enabled }
            group.box.isSelected = members.isNotEmpty() && on == members.size
            group.box.text = Messages.text("settings.mcp.selector.groupLabel", group.label, on, members.size)
        }
    }

    private fun applyGroup(group: GroupBox, on: Boolean) {
        applyTools(group.names, on)
    }

    private fun applyTools(names: List<String>, on: Boolean) {
        val byName = entries.associateBy { it.name }
        val targets = names.mapNotNull { byName[it] }
        val changing = targets.filter { it.enabled != on }
        if (changing.isEmpty()) {
            syncRows()
            return
        }
        val warnings = McpToolSelectorModel.confirmWarnings(changing, on)
        if (warnings.isNotEmpty() && !confirmEnable(changing, warnings)) {
            val wasUpdating = updating
            updating = true
            try {
                syncRows()
            } finally {
                updating = wasUpdating
            }
            return
        }
        controller.setToolsEnabled(McpToolSelectorModel.toggleTargets(targets, on))
    }

    private fun confirmEnable(changing: List<McpToolEntry>, warnings: List<McpToolWarning>): Boolean {
        val lines = warnings.joinToString("\n") { "- " + Messages.text("settings.mcp.warning.${it.key}") }
        val shown = changing.filter { it.needsEnableWarning }.take(MAX_LISTED).joinToString(", ") { it.name }
        val message = Messages.text("settings.mcp.confirm.enable", shown) + "\n\n" + lines
        return confirm(this, message, Messages.text("settings.mcp.confirm.title"))
    }

    private fun badgeText(entry: McpToolEntry): String {
        val parts = ArrayList<String>()
        if (entry.readOnly) parts += Messages.text("settings.mcp.badge.readOnly")
        if (entry.destructive) parts += Messages.text("settings.mcp.badge.destructive")
        if (entry.network) parts += Messages.text("settings.mcp.badge.network")
        if (entry.fileAccess) parts += Messages.text("settings.mcp.badge.file")
        if (!entry.defaultEnabled) parts += Messages.text("settings.mcp.badge.defaultOff")
        return parts.joinToString(" | ")
    }

    private fun refreshAccessWarnings() {
        val bytes = McpToolSelectorModel.resultBytes(resultSize.value as Int)
        resultWarning.text = if (McpToolSelectorModel.resultSizeLarge(bytes)) Messages.text("settings.mcp.resultSize.warning") else " "
        privateWarning.text = if (privateAddresses.isSelected) Messages.text("settings.mcp.private.warning") else " "
    }

    private fun renderUnavailable() {
        val missing = unavailable()
        unavailableLabel.text = if (missing.isEmpty()) {
            " "
        } else {
            "<html><b>" + escape(Messages.text("settings.mcp.unavailable")) + "</b><br>" +
                missing.entries.sortedBy { it.key }.joinToString("<br>") { escape(it.key + ": " + it.value) } + "</html>"
        }
    }

    private fun categoryLabel(key: String): String = Messages.text("settings.mcp.category.$key")

    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    private companion object {
        const val PADDING = 12
        const val GAP = 8
        const val INDENT = 18
        const val CHECK_OFFSET = 24
        const val DETAIL_WIDTH = 520
        const val SEARCH_COLUMNS = 18
        const val LIST_WIDTH = 560
        const val LIST_HEIGHT = 300
        const val MAX_RESULT_MIB = 1024
        const val MAX_LISTED = 5
    }
}

internal fun mcpTabContent(settings: JComponent, selector: JComponent?): JComponent {
    val content = JPanel(BorderLayout())
    content.add(settings, BorderLayout.NORTH)
    if (selector != null) content.add(selector, BorderLayout.CENTER)
    return content
}
