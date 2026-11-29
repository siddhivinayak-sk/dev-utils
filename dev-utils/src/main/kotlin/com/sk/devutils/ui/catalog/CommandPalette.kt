package com.sk.devutils.ui.catalog

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.Utility
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dialog
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class CommandPalette(
    private val owner: Window?,
    private val search: PaletteSearch,
    private val onOpenUtility: (Utility) -> Unit,
    private val onOpenPreset: (PaletteEntry.PresetEntry) -> Unit = {},
    private val onOpenHelp: (Utility) -> Unit = {}
) {
    private val searchField = JTextField()
    private val model = DefaultListModel<PaletteEntry>()
    private val list = JList(model)
    private val emptyLabel = JLabel(Messages.text("palette.empty"))
    private val content = JPanel(BorderLayout())
    private var dialog: JDialog? = null

    init {
        searchField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("palette.search.placeholder"))
        searchField.accessibleContext.accessibleName = Messages.text("palette.search.accessible")
        searchField.border = BorderFactory.createCompoundBorder(
            searchField.border,
            BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        )
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = refresh()
            override fun removeUpdate(event: DocumentEvent) = refresh()
            override fun changedUpdate(event: DocumentEvent) = refresh()
        })
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.isFocusable = false
        list.visibleRowCount = VISIBLE_ROWS
        list.cellRenderer = PaletteEntryRenderer()
        list.accessibleContext.accessibleName = Messages.text("palette.results.accessible")
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                val index = list.locationToIndex(event.point)
                if (index >= 0 && list.getCellBounds(index, index)?.contains(event.point) == true) {
                    activate(model[index])
                }
            }
        })
        bind(KeyEvent.VK_UP) { move(-1) }
        bind(KeyEvent.VK_DOWN) { move(1) }
        bind(KeyEvent.VK_PAGE_UP) { move(-VISIBLE_ROWS) }
        bind(KeyEvent.VK_PAGE_DOWN) { move(VISIBLE_ROWS) }
        bind(KeyEvent.VK_ENTER) { list.selectedValue?.let(::activate) }
        bind(KeyEvent.VK_ESCAPE) { close() }
        emptyLabel.border = BorderFactory.createEmptyBorder(GAP, GAP * 2, GAP, GAP * 2)
        emptyLabel.isVisible = false
        content.border = BorderFactory.createLineBorder(borderColor())
        content.add(searchField, BorderLayout.NORTH)
        content.add(JScrollPane(list), BorderLayout.CENTER)
        content.add(emptyLabel, BorderLayout.SOUTH)
        content.accessibleContext.accessibleName = Messages.text("palette.title")
        refresh()
    }

    val isOpen: Boolean get() = dialog?.isVisible == true

    val query: String get() = searchField.text

    fun results(): List<PaletteEntry> = (0 until model.size()).map { model[it] }

    fun selectedEntry(): PaletteEntry? = list.selectedValue

    fun open() {
        syncLookAndFeel()
        val window = dialog ?: createDialog().also { dialog = it }
        searchField.text = ""
        refresh()
        window.pack()
        window.setSize(paletteWidth(), window.height)
        position(window)
        window.isVisible = true
        window.toFront()
        searchField.requestFocusInWindow()
    }

    fun close() {
        dialog?.isVisible = false
    }

    fun dispose() {
        dialog?.dispose()
        dialog = null
    }

    private fun syncLookAndFeel() {
        val current = UIManager.getLookAndFeel()
        if (content.getClientProperty(LOOK_AND_FEEL_KEY) !== current) {
            SwingUtilities.updateComponentTreeUI(content)
            content.putClientProperty(LOOK_AND_FEEL_KEY, current)
        }
        content.border = BorderFactory.createLineBorder(borderColor())
    }

    private fun createDialog(): JDialog {
        val window = JDialog(owner, Messages.text("palette.title"), Dialog.ModalityType.MODELESS)
        window.isUndecorated = true
        window.defaultCloseOperation = JDialog.HIDE_ON_CLOSE
        window.contentPane = content
        window.addWindowFocusListener(object : WindowAdapter() {
            override fun windowLostFocus(event: WindowEvent) = close()
        })
        window.addWindowListener(object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) {
                searchField.requestFocusInWindow()
            }
        })
        return window
    }

    private fun refresh() {
        val entries = search.search(searchField.text)
        model.clear()
        entries.forEach(model::addElement)
        if (!model.isEmpty) list.selectedIndex = 0
        emptyLabel.isVisible = model.isEmpty
        content.revalidate()
        content.repaint()
    }

    private fun move(delta: Int) {
        if (model.isEmpty) return
        val current = list.selectedIndex.coerceAtLeast(0)
        val target = (current + delta).coerceIn(0, model.size() - 1)
        list.selectedIndex = target
        list.ensureIndexIsVisible(target)
    }

    internal fun activate(entry: PaletteEntry) {
        close()
        when (entry) {
            is PaletteEntry.UtilityEntry -> onOpenUtility(entry.utility)
            is PaletteEntry.ActionEntry -> entry.action.run()
            is PaletteEntry.PresetEntry -> onOpenPreset(entry)
            is PaletteEntry.HelpEntry -> onOpenHelp(entry.utility)
        }
    }

    private fun paletteWidth(): Int {
        val ownerWidth = owner?.takeIf { it.isShowing }?.width ?: PREFERRED_WIDTH
        return minOf(PREFERRED_WIDTH, maxOf(MIN_WIDTH, ownerWidth * WIDTH_PERCENT / 100))
    }

    private fun position(window: JDialog) {
        val parent = owner?.takeIf { it.isShowing }
        if (parent == null) {
            window.setLocationRelativeTo(null)
            return
        }
        val x = parent.x + (parent.width - window.width) / 2
        val y = parent.y + minOf(TOP_OFFSET, parent.height / 6)
        window.setLocation(x, y)
    }

    private fun bind(keyCode: Int, action: () -> Unit) {
        val key = "dev-utils.palette.$keyCode"
        searchField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyCode, 0), key)
        searchField.actionMap.put(key, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = action()
        })
    }

    private companion object {
        const val GAP = 4
        const val VISIBLE_ROWS = 12
        const val PREFERRED_WIDTH = 600
        const val MIN_WIDTH = 360
        const val WIDTH_PERCENT = 60
        const val TOP_OFFSET = 96
        const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        const val LOOK_AND_FEEL_KEY = "dev-utils.palette.lookAndFeel"

        fun borderColor(): Color =
            UIManager.getColor("Component.borderColor") ?: UIManager.getColor("controlShadow") ?: Color.GRAY
    }
}
