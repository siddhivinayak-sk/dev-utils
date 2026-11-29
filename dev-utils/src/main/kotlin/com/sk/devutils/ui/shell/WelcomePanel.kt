package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.ui.catalog.PaletteEntry
import com.sk.devutils.ui.catalog.PaletteEntryRenderer
import com.sk.devutils.ui.catalog.PalettePresets
import com.sk.devutils.ui.catalog.PaletteSearch
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants
import javax.swing.UIManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

data class WelcomeShortcut(val actionId: String, val name: String, val keys: String) {
    val text: String get() = Messages.text("welcome.shortcut.entry", name, keys)
}

class WelcomeContent(
    private val registry: UtilityRegistry,
    private val scheme: KeyboardShortcutScheme,
    private val favoriteIds: () -> List<String>,
    private val recentUtilityIds: () -> List<String>,
    private val presetSummaries: () -> List<PresetSummary>,
    private val utilityIdFor: (String) -> String = { it }
) {

    private val search = PaletteSearch(registry, presets = PalettePresets(presetSummaries, utilityIdFor), favoriteIds = favoriteIds)

    fun search(query: String): List<PaletteEntry> {
        if (query.isBlank()) return emptyList()
        return search.search(query).filter { it is PaletteEntry.UtilityEntry || it is PaletteEntry.PresetEntry }
    }

    fun favorites(): List<PaletteEntry.UtilityEntry> = utilityEntries(favoriteIds(), Int.MAX_VALUE)

    fun recentUtilities(): List<PaletteEntry.UtilityEntry> = utilityEntries(recentUtilityIds(), MAX_RECENT)

    fun recentPresets(): List<PaletteEntry.PresetEntry> =
        presetSummaries()
            .filter { it.preset.lastUsedAt != null }
            .sortedWith(compareByDescending<PresetSummary> { it.preset.lastUsedAt }.thenBy { it.preset.key })
            .mapNotNull { summary ->
                val utility = registry.find(utilityIdFor(summary.preset.utilityId))
                utility?.takeIf { it.descriptor.listed }?.let { PaletteEntry.PresetEntry(it, summary) }
            }
            .take(MAX_RECENT)

    fun shortcuts(): List<WelcomeShortcut> =
        SHORTCUT_ACTIONS.mapNotNull { id ->
            val entry = scheme.entry(id) ?: return@mapNotNull null
            WelcomeShortcut(id, entry.displayName, scheme.keyText(entry))
        }

    private fun utilityEntries(ids: List<String>, limit: Int): List<PaletteEntry.UtilityEntry> {
        val favorites = favoriteIds().toSet()
        return ids.asSequence()
            .map { registry.replacementFor(it) ?: it }
            .distinct()
            .mapNotNull { registry.find(it) }
            .filter { it.descriptor.listed }
            .map { PaletteEntry.UtilityEntry(it, it.descriptor.id in favorites) }
            .take(limit)
            .toList()
    }

    companion object {
        const val MAX_RECENT: Int = 8

        val SHORTCUT_ACTIONS: List<String> = listOf(
            ShortcutActions.NEW_TAB,
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.REOPEN_TAB,
            ShortcutActions.HELP_UTILITY
        )
    }
}

class WelcomePanel(
    private val content: WelcomeContent,
    private val onOpenUtility: (Utility) -> Unit,
    private val onOpenPreset: (Preset) -> Unit,
    private val onShowShortcuts: () -> Unit
) : JPanel(BorderLayout()) {

    val searchField = JTextField()
    val resultList = JList(DefaultListModel<PaletteEntry>())
    val shortcutsButton = JButton(Messages.text("welcome.shortcuts.all"))

    private val resultModel: DefaultListModel<PaletteEntry> get() = resultList.model as DefaultListModel<PaletteEntry>
    private val resultsScroll = JScrollPane(resultList)
    private val emptyResults = JLabel()
    private val sections = JPanel()
    private val sectionButtons = LinkedHashMap<String, List<JButton>>()
    private val shortcutLabels = ArrayList<JLabel>()

    init {
        getAccessibleContext().accessibleName = Messages.text("welcome.accessible")
        border = BorderFactory.createEmptyBorder(PAD, PAD, PAD, PAD)
        configureSearch()
        configureResults()
        sections.layout = BoxLayout(sections, BoxLayout.Y_AXIS)
        sections.isOpaque = false
        val top = JPanel()
        top.layout = BoxLayout(top, BoxLayout.Y_AXIS)
        top.isOpaque = false
        top.add(aligned(heading()))
        top.add(aligned(subtitle()))
        top.add(Box.createVerticalStrut(PAD))
        top.add(aligned(searchField))
        top.add(aligned(emptyResults))
        top.add(aligned(resultsScroll))
        top.add(Box.createVerticalStrut(PAD))
        val body = JPanel(BorderLayout())
        body.isOpaque = false
        body.add(top, BorderLayout.NORTH)
        body.add(sections, BorderLayout.CENTER)
        val scroll = JScrollPane(body)
        scroll.border = BorderFactory.createEmptyBorder()
        scroll.viewport.isOpaque = false
        scroll.isOpaque = false
        scroll.verticalScrollBar.unitIncrement = SCROLL_UNIT
        add(scroll, BorderLayout.CENTER)
        shortcutsButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS)
        shortcutsButton.accessibleContext.accessibleName = Messages.text("welcome.shortcuts.all")
        shortcutsButton.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        shortcutsButton.addActionListener { onShowShortcuts() }
        refresh()
    }

    val query: String get() = searchField.text

    fun results(): List<PaletteEntry> = (0 until resultModel.size()).map { resultModel[it] }

    fun selectedResult(): PaletteEntry? = resultList.selectedValue

    fun setQuery(text: String) {
        searchField.text = text
    }

    fun favoriteButtons(): List<JButton> = sectionButtons[FAVORITES].orEmpty()

    fun recentUtilityButtons(): List<JButton> = sectionButtons[RECENT_UTILITIES].orEmpty()

    fun recentPresetButtons(): List<JButton> = sectionButtons[RECENT_PRESETS].orEmpty()

    fun shortcutTexts(): List<String> = shortcutLabels.map { it.text }

    fun sectionTitles(): List<String> =
        sections.components.filterIsInstance<JPanel>().mapNotNull { panel ->
            (panel.getComponent(0) as? JLabel)?.text
        }

    fun focusSearch() {
        searchField.requestFocusInWindow()
    }

    fun openSelected(): Boolean {
        val entry = resultList.selectedValue ?: resultModel.elements().toList().firstOrNull() ?: return false
        open(entry)
        return true
    }

    fun refresh() {
        rebuildSections()
        updateResults()
    }

    private fun open(entry: PaletteEntry) {
        when (entry) {
            is PaletteEntry.UtilityEntry -> onOpenUtility(entry.utility)
            is PaletteEntry.PresetEntry -> onOpenPreset(entry.summary.preset)
            else -> Unit
        }
    }

    private fun configureSearch() {
        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.text("welcome.search.placeholder"))
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true)
        searchField.accessibleContext.accessibleName = Messages.text("welcome.search.accessible")
        searchField.maximumSize = Dimension(MAX_WIDTH, searchField.preferredSize.height)
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = updateResults()
            override fun removeUpdate(event: DocumentEvent) = updateResults()
            override fun changedUpdate(event: DocumentEvent) = updateResults()
        })
        bind(KeyEvent.VK_DOWN) { moveSelection(1) }
        bind(KeyEvent.VK_UP) { moveSelection(-1) }
        bind(KeyEvent.VK_ENTER) { openSelected() }
    }

    private fun configureResults() {
        resultList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        resultList.isFocusable = false
        resultList.visibleRowCount = RESULT_ROWS
        resultList.accessibleContext.accessibleName = Messages.text("welcome.results.accessible")
        resultList.cellRenderer = PaletteEntryRenderer()
        resultList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                val index = resultList.locationToIndex(event.point)
                val inside = index >= 0 && resultList.getCellBounds(index, index)?.contains(event.point) == true
                if (inside) open(resultModel[index])
            }
        })
        resultsScroll.isVisible = false
        resultsScroll.maximumSize = Dimension(MAX_WIDTH, Int.MAX_VALUE)
        emptyResults.isVisible = false
    }

    private fun bind(keyCode: Int, perform: () -> Unit) {
        val name = "welcome.key.$keyCode"
        searchField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyCode, 0), name)
        searchField.actionMap.put(name, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = perform()
        })
    }

    private fun moveSelection(delta: Int) {
        val size = resultModel.size()
        if (size == 0) return
        val next = (resultList.selectedIndex + delta).coerceIn(0, size - 1)
        resultList.selectedIndex = next
        resultList.ensureIndexIsVisible(next)
    }

    private fun updateResults() {
        val found = content.search(searchField.text)
        resultModel.clear()
        found.forEach(resultModel::addElement)
        val searching = searchField.text.isNotBlank()
        resultsScroll.isVisible = found.isNotEmpty()
        emptyResults.isVisible = searching && found.isEmpty()
        emptyResults.text = if (emptyResults.isVisible) Messages.text("welcome.search.empty", searchField.text.trim()) else ""
        if (found.isNotEmpty()) resultList.selectedIndex = 0
        revalidate()
        repaint()
    }

    private fun rebuildSections() {
        sections.removeAll()
        sectionButtons.clear()
        shortcutLabels.clear()
        addSection(
            FAVORITES,
            "welcome.favorites",
            "welcome.favorites.hint",
            content.favorites().map { it.displayName to { onOpenUtility(it.utility) } },
            content.favorites().map { Messages.text("welcome.entry.utility.tooltip", it.displayName) }
        )
        addSection(
            RECENT_UTILITIES,
            "welcome.recentUtilities",
            "welcome.recentUtilities.hint",
            content.recentUtilities().map { it.displayName to { onOpenUtility(it.utility) } },
            content.recentUtilities().map { Messages.text("welcome.entry.utility.tooltip", it.displayName) }
        )
        addSection(
            RECENT_PRESETS,
            "welcome.recentPresets",
            "welcome.recentPresets.hint",
            content.recentPresets().map { it.displayName to { onOpenPreset(it.summary.preset) } },
            content.recentPresets().map { Messages.text("welcome.entry.preset.tooltip", it.displayName) }
        )
        addShortcuts()
        sections.revalidate()
        sections.repaint()
    }

    private fun addSection(
        id: String,
        titleKey: String,
        hintKey: String,
        entries: List<Pair<String, () -> Unit>>,
        tooltips: List<String>
    ) {
        val panel = sectionPanel(Messages.text(titleKey))
        val buttons = ArrayList<JButton>()
        if (entries.isEmpty()) {
            panel.add(aligned(hint(Messages.text(hintKey))))
        } else {
            entries.forEachIndexed { index, (label, action) ->
                val button = linkButton(label, tooltips[index], action)
                buttons.add(button)
                panel.add(aligned(button))
            }
        }
        sectionButtons[id] = buttons
        sections.add(panel)
    }

    private fun addShortcuts() {
        val panel = sectionPanel(Messages.text("welcome.shortcuts"))
        content.shortcuts().forEach { shortcut ->
            val label = JLabel(shortcut.text)
            label.accessibleContext.accessibleName = shortcut.text
            shortcutLabels.add(label)
            panel.add(aligned(label))
        }
        panel.add(aligned(shortcutsButton))
        sections.add(panel)
    }

    private fun sectionPanel(title: String): JPanel {
        val panel = JPanel()
        panel.layout = BoxLayout(panel, BoxLayout.Y_AXIS)
        panel.isOpaque = false
        panel.alignmentX = Component.LEFT_ALIGNMENT
        panel.border = BorderFactory.createEmptyBorder(0, 0, PAD, 0)
        val label = JLabel(title)
        label.font = label.font.deriveFont(Font.BOLD)
        label.accessibleContext.accessibleName = title
        panel.add(aligned(label))
        return panel
    }

    private fun linkButton(text: String, tooltip: String, action: () -> Unit): JButton {
        val button = JButton(text)
        button.horizontalAlignment = SwingConstants.LEFT
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS)
        button.toolTipText = tooltip
        button.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        button.accessibleContext.accessibleName = text
        button.addActionListener { action() }
        return button
    }

    private fun heading(): JLabel {
        val label = JLabel(Messages.text("welcome.title"))
        label.font = label.font.deriveFont(Font.BOLD, label.font.size2D * HEADING_SCALE)
        return label
    }

    private fun subtitle(): JLabel = hint(Messages.text("welcome.subtitle"))

    private fun hint(text: String): JLabel {
        val label = JLabel(text)
        label.foreground = UIManager.getColor("Label.disabledForeground") ?: label.foreground
        return label
    }

    private fun <T : JComponent> aligned(component: T): T {
        component.alignmentX = Component.LEFT_ALIGNMENT
        return component
    }

    private companion object {
        const val FAVORITES = "favorites"
        const val RECENT_UTILITIES = "recentUtilities"
        const val RECENT_PRESETS = "recentPresets"
        const val PAD = 16
        const val MAX_WIDTH = 560
        const val RESULT_ROWS = 6
        const val SCROLL_UNIT = 16
        const val HEADING_SCALE = 1.6f
    }
}
