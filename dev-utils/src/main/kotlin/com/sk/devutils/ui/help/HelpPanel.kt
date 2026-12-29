package com.sk.devutils.ui.help

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.HyperlinkEvent
import javax.swing.text.html.HTMLDocument
import javax.swing.text.html.HTMLEditorKit

class HelpPanel(
    private val catalog: HelpCatalog,
    private val actions: HelpActions = HelpActions(),
    private val onClose: () -> Unit = {}
) : JPanel(BorderLayout()) {

    private data class Location(val pageId: String, val anchor: String?)

    private val history = ArrayList<Location>()
    private var position = -1
    private val backButton = JButton(Messages.text("help.back"))
    private val forwardButton = JButton(Messages.text("help.forward"))
    private val closeButton = JButton(Messages.text("help.close"))
    private val searchField = JTextField()
    private val hitModel = DefaultListModel<HelpHit>()
    private val hitList = JList(hitModel)
    private val hitScroll = JScrollPane(hitList)
    private val emptyLabel = JLabel(Messages.text("help.search.empty"))
    private val content = JEditorPane()
    private var resultsPanel: JComponent? = null

    val currentPageId: String? get() = history.getOrNull(position)?.pageId

    val currentAnchor: String? get() = history.getOrNull(position)?.anchor

    val currentUtilityId: String?
        get() = currentPageId?.takeIf { it != HelpCatalog.GETTING_STARTED_ID }

    val canGoBack: Boolean get() = position > 0

    val canGoForward: Boolean get() = position in 0 until history.lastIndex

    val html: String get() = content.text.orEmpty()

    val hits: List<HelpHit> get() = (0 until hitModel.size()).map { hitModel[it] }

    val query: String get() = searchField.text

    init {
        name = PANEL_NAME
        getAccessibleContext().accessibleName = Messages.text("help.panel.accessible")
        border = BorderFactory.createMatteBorder(0, 1, 0, 0, borderColor())
        preferredSize = Dimension(PREFERRED_WIDTH, PREFERRED_HEIGHT)
        configureControls()
        ActionButtons.configure(backButton, ActionIcons.BACK)
        ActionButtons.configure(forwardButton, ActionIcons.FORWARD)
        ActionButtons.configure(closeButton, ActionIcons.CANCEL)
        val bar = JPanel(BorderLayout(GAP, 0))
        bar.border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        val navigation = JPanel()
        navigation.layout = BoxLayout(navigation, BoxLayout.X_AXIS)
        navigation.add(backButton)
        navigation.add(Box.createHorizontalStrut(GAP))
        navigation.add(forwardButton)
        bar.add(navigation, BorderLayout.WEST)
        bar.add(searchField, BorderLayout.CENTER)
        bar.add(closeButton, BorderLayout.EAST)
        val results = JPanel(BorderLayout())
        results.add(hitScroll, BorderLayout.CENTER)
        results.add(emptyLabel, BorderLayout.SOUTH)
        results.name = RESULTS_NAME
        val top = JPanel(BorderLayout())
        top.add(bar, BorderLayout.NORTH)
        top.add(results, BorderLayout.CENTER)
        add(top, BorderLayout.NORTH)
        add(JScrollPane(content), BorderLayout.CENTER)
        hitScroll.isVisible = false
        emptyLabel.isVisible = false
        results.isVisible = false
        resultsPanel = results
        refreshNavigation()
    }

    fun show(pageId: String, anchor: String? = null) {
        val resolved = catalog.pageIdFor(pageId)
        val target = Location(resolved, anchor)
        if (history.getOrNull(position) != target) {
            while (history.size > position + 1) history.removeAt(history.lastIndex)
            history.add(target)
            position = history.lastIndex
        }
        render(target)
    }

    fun showGettingStarted() = show(HelpCatalog.GETTING_STARTED_ID)

    fun showOption(utilityId: String, optionKey: String) {
        show(utilityId, catalog.optionAnchor(utilityId, optionKey))
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        position--
        render(history[position])
        return true
    }

    fun forward(): Boolean {
        if (!canGoForward) return false
        position++
        render(history[position])
        return true
    }

    fun search(text: String) {
        searchField.text = text
    }

    fun clearSearch() {
        searchField.text = ""
    }

    fun openHit(hit: HelpHit) {
        clearSearch()
        show(hit.pageId, hit.anchor)
    }

    fun handleLink(target: String) {
        when (val link = HelpLink.parse(target)) {
            is HelpLink.Example -> {
                val utilityId = link.utilityId ?: currentUtilityId ?: return
                actions.loadExample(utilityId, link.exampleId)
            }
            is HelpLink.Open -> actions.openUtility(link.utilityId)
            is HelpLink.Option -> {
                val utilityId = link.utilityId ?: currentUtilityId ?: return
                showOption(utilityId, link.optionKey)
            }
            is HelpLink.Page -> show(link.pageId, link.anchor)
            is HelpLink.Anchor -> currentPageId?.let { show(it, link.anchor) }
            is HelpLink.External -> if (actions.confirmBrowse(this, link.uri)) actions.browse(link.uri)
            HelpLink.Blocked -> Unit
        }
    }

    fun focusSearch() {
        searchField.requestFocusInWindow()
    }

    private fun configureControls() {
        backButton.name = BACK_NAME
        forwardButton.name = FORWARD_NAME
        closeButton.name = CLOSE_NAME
        searchField.name = SEARCH_NAME
        content.name = CONTENT_NAME
        hitList.name = HITS_NAME
        backButton.accessibleContext.accessibleName = Messages.text("help.back.accessible")
        forwardButton.accessibleContext.accessibleName = Messages.text("help.forward.accessible")
        closeButton.accessibleContext.accessibleName = Messages.text("help.close.accessible")
        backButton.toolTipText = Messages.text("help.back.accessible")
        forwardButton.toolTipText = Messages.text("help.forward.accessible")
        closeButton.toolTipText = Messages.text("help.close.accessible")
        backButton.addActionListener { back() }
        forwardButton.addActionListener { forward() }
        closeButton.addActionListener { onClose() }
        searchField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("help.search.placeholder"))
        searchField.accessibleContext.accessibleName = Messages.text("help.search.accessible")
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = refreshHits()
            override fun removeUpdate(event: DocumentEvent) = refreshHits()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        searchField.addActionListener { hits.firstOrNull()?.let(::openHit) }
        hitList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        hitList.visibleRowCount = VISIBLE_HITS
        hitList.cellRenderer = HitRenderer()
        hitList.accessibleContext.accessibleName = Messages.text("help.results.accessible")
        hitList.addListSelectionListener { event ->
            if (!event.valueIsAdjusting) hitList.selectedValue?.let(::openHit)
        }
        content.isEditable = false
        content.accessibleContext.accessibleName = Messages.text("help.content.accessible")
        content.addHyperlinkListener { event ->
            if (event.eventType == HyperlinkEvent.EventType.ACTIVATED) {
                (event.description ?: event.url?.toString())?.let(::handleLink)
            }
        }
        val escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(escape, CLOSE_KEY)
        actionMap.put(CLOSE_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = onClose()
        })
    }

    private fun refreshHits() {
        val text = searchField.text.orEmpty()
        val found = catalog.search(text)
        hitModel.clear()
        found.forEach(hitModel::addElement)
        val searching = text.isNotBlank()
        hitScroll.isVisible = found.isNotEmpty()
        emptyLabel.isVisible = searching && found.isEmpty()
        resultsPanel?.isVisible = searching
        revalidate()
        repaint()
    }

    private fun render(location: Location) {
        val page = catalog.page(location.pageId)
        content.editorKit = HTMLEditorKit()
        val styles = (content.document as HTMLDocument).styleSheet
        styleRules().forEach(styles::addRule)
        content.accessibleContext.accessibleName = Messages.text("help.content.accessible")
        content.text = HelpRenderer.html(page.markdown)
        content.caretPosition = 0
        val anchor = location.anchor
        if (anchor != null) SwingUtilities.invokeLater { content.scrollToReference(anchor) }
        refreshNavigation()
    }

    private fun refreshNavigation() {
        backButton.isEnabled = canGoBack
        forwardButton.isEnabled = canGoForward
    }

    private fun styleRules(): List<String> {
        val background = UIManager.getColor("Panel.background") ?: Color.WHITE
        val foreground = UIManager.getColor("Label.foreground") ?: Color.BLACK
        val dark = luminance(background) < DARK_LUMINANCE
        val link = if (dark) DARK_LINK else LIGHT_LINK
        val code = if (dark) DARK_CODE else LIGHT_CODE
        val family = UIManager.getFont("Label.font")?.family ?: "SansSerif"
        val size = UIManager.getFont("Label.font")?.size ?: DEFAULT_FONT_SIZE
        content.background = background
        return listOf(
            "body { color: ${hex(foreground)}; background-color: ${hex(background)}; font-family: '$family'; " +
                "font-size: ${size}pt; margin: 8px; }",
            "a { color: $link; }",
            "code, pre { font-family: monospace; background-color: $code; }",
            "td, th { color: ${hex(foreground)}; }"
        )
    }

    private class HitRenderer : ListCellRenderer<HelpHit> {
        private val label = JLabel()

        override fun getListCellRendererComponent(
            list: JList<out HelpHit>,
            value: HelpHit?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            label.text = value?.let { Messages.text("help.hit.label", it.pageTitle, it.section) }.orEmpty()
            label.toolTipText = value?.snippet?.takeIf { it.isNotBlank() }
            label.isOpaque = true
            label.border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
            label.background = if (isSelected) list.selectionBackground else list.background
            label.foreground = if (isSelected) list.selectionForeground else list.foreground
            return label
        }
    }

    companion object {
        const val PANEL_NAME = "help.panel"
        const val BACK_NAME = "help.back"
        const val FORWARD_NAME = "help.forward"
        const val CLOSE_NAME = "help.close"
        const val SEARCH_NAME = "help.search"
        const val CONTENT_NAME = "help.content"
        const val HITS_NAME = "help.hits"
        const val RESULTS_NAME = "help.results"
        private const val CLOSE_KEY = "dev-utils.help.close"
        private const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        private const val GAP = 4
        private const val PREFERRED_WIDTH = 380
        private const val PREFERRED_HEIGHT = 400
        private const val VISIBLE_HITS = 6
        private const val DARK_LUMINANCE = 0.5
        private const val DARK_LINK = "#6cb6ff"
        private const val LIGHT_LINK = "#0969da"
        private const val DARK_CODE = "#2d333b"
        private const val LIGHT_CODE = "#eff1f3"
        private const val DEFAULT_FONT_SIZE = 12
        private const val RED_WEIGHT = 0.2126
        private const val GREEN_WEIGHT = 0.7152
        private const val BLUE_WEIGHT = 0.0722
        private const val CHANNEL_MAX = 255.0

        private fun luminance(color: Color): Double =
            (RED_WEIGHT * color.red + GREEN_WEIGHT * color.green + BLUE_WEIGHT * color.blue) / CHANNEL_MAX

        private fun hex(color: Color): String = String.format("#%02x%02x%02x", color.red, color.green, color.blue)

        private fun borderColor(): Color =
            UIManager.getColor("Component.borderColor") ?: UIManager.getColor("controlShadow") ?: Color.GRAY
    }
}
