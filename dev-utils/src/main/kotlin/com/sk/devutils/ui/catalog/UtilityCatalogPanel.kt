package com.sk.devutils.ui.catalog

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.FavoritesStore
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.JTree
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeCellRenderer
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

class UtilityCatalogPanel(
    private val registry: UtilityRegistry,
    private val favoritesStore: FavoritesStore,
    private val onOpen: (Utility) -> Unit
) : JPanel(BorderLayout()) {
    private val filterModel = CatalogFilterModel(registry)
    private val searchField = JTextField()
    private val root = DefaultMutableTreeNode()
    private val treeModel = DefaultTreeModel(root)
    private val tree = JTree(treeModel)
    private val emptyLabel = JLabel()
    private val collapsedGroups = HashSet<CatalogGroupKey>()
    private val favoritesListeners = CopyOnWriteArrayList<(List<String>) -> Unit>()
    private var favoriteIds: List<String> = favoritesStore.favorites()
    private var rebuilding = false

    init {
        configureSearchField()
        configureTree()
        emptyLabel.border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        emptyLabel.isVisible = false
        val north = JPanel(BorderLayout())
        north.border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        north.add(searchField, BorderLayout.CENTER)
        add(north, BorderLayout.NORTH)
        add(JScrollPane(tree), BorderLayout.CENTER)
        add(emptyLabel, BorderLayout.SOUTH)
        getAccessibleContext().accessibleName = Messages.text("catalog.accessible")
        rebuild()
    }

    var filterText: String
        get() = searchField.text
        set(value) {
            searchField.text = value
        }

    fun focusSearch() {
        searchField.requestFocusInWindow()
        searchField.selectAll()
    }

    fun favoriteIds(): List<String> = favoriteIds

    fun isFavorite(utility: Utility): Boolean = utility.descriptor.id in favoriteIds

    fun groups(): List<CatalogGroup> = filterModel.groups(searchField.text, favoriteIds)

    fun selectedUtility(): Utility? = selectedLeaf()?.utility

    fun setFavorite(utility: Utility, favorite: Boolean) {
        favoritesStore.setFavorite(utility.descriptor.id, favorite)
        refreshFavorites()
    }

    fun toggleFavorite(utility: Utility) = setFavorite(utility, !isFavorite(utility))

    fun refreshFavorites() {
        val reloaded = favoritesStore.favorites()
        val changed = reloaded != favoriteIds
        favoriteIds = reloaded
        rebuild()
        if (changed) favoritesListeners.forEach { it(reloaded) }
    }

    fun refresh() = rebuild()

    fun addFavoritesListener(listener: (List<String>) -> Unit): AutoCloseable {
        favoritesListeners.add(listener)
        return AutoCloseable { favoritesListeners.remove(listener) }
    }

    private fun configureSearchField() {
        searchField.putClientProperty(PLACEHOLDER_PROPERTY, Messages.text("catalog.search.placeholder"))
        searchField.putClientProperty(CLEAR_BUTTON_PROPERTY, true)
        searchField.accessibleContext.accessibleName = Messages.text("catalog.search.accessible")
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = rebuild()
            override fun removeUpdate(event: DocumentEvent) = rebuild()
            override fun changedUpdate(event: DocumentEvent) = rebuild()
        })
        bind(searchField, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), FOCUS_TREE_KEY) { focusFirstLeaf() }
        bind(searchField, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), OPEN_FIRST_KEY) { openFirstMatch() }
        bind(searchField, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CLEAR_KEY) { searchField.text = "" }
    }

    private fun configureTree() {
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        tree.cellRenderer = CatalogRenderer()
        tree.accessibleContext.accessibleName = Messages.text("catalog.accessible")
        ToolTipManager.sharedInstance().registerComponent(tree)
        tree.addTreeExpansionListener(object : TreeExpansionListener {
            override fun treeExpanded(event: TreeExpansionEvent) = trackExpansion(event.path, expanded = true)
            override fun treeCollapsed(event: TreeExpansionEvent) = trackExpansion(event.path, expanded = false)
        })
        tree.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) = handleMouse(event)
            override fun mouseReleased(event: MouseEvent) = handleMouse(event)
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2 && SwingUtilities.isLeftMouseButton(event)) {
                    leafAt(event)?.let { onOpen(it.utility) }
                }
            }
        })
        bind(tree, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), OPEN_SELECTED_KEY) {
            selectedLeaf()?.let { onOpen(it.utility) }
        }
        bind(tree, KeyStroke.getKeyStroke(KeyEvent.VK_F10, KeyEvent.SHIFT_DOWN_MASK), POPUP_KEY) { showPopupAtSelection() }
        bind(tree, KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), POPUP_KEY) { showPopupAtSelection() }
    }

    private fun rebuild() {
        val previous = selectedLeaf()
        val filtering = searchField.text.isNotBlank()
        val groups = filterModel.groups(searchField.text, favoriteIds)
        val favorites = favoriteIds.toSet()
        rebuilding = true
        try {
            root.removeAllChildren()
            groups.forEach { group ->
                val groupNode = DefaultMutableTreeNode(group)
                group.utilities.forEach { utility ->
                    val leaf = CatalogLeaf(utility, group.key, utility.descriptor.id in favorites)
                    groupNode.add(DefaultMutableTreeNode(leaf, false))
                }
                root.add(groupNode)
            }
            treeModel.reload()
            root.children().asSequence().map { it as DefaultMutableTreeNode }.forEach { node ->
                val key = (node.userObject as CatalogGroup).key
                if (filtering || key !in collapsedGroups) tree.expandPath(TreePath(node.path))
            }
        } finally {
            rebuilding = false
        }
        restoreSelection(previous)
        val hasMatches = groups.any { !it.isFavorites && it.utilities.isNotEmpty() }
        emptyLabel.text = Messages.text("catalog.empty", searchField.text.trim())
        emptyLabel.isVisible = filtering && !hasMatches
        revalidate()
        repaint()
    }

    private fun restoreSelection(previous: CatalogLeaf?) {
        if (previous == null) return
        val node = leafNodes().firstOrNull {
            val leaf = it.userObject as CatalogLeaf
            leaf.groupKey == previous.groupKey && leaf.utility.descriptor.id == previous.utility.descriptor.id
        } ?: return
        tree.selectionPath = TreePath(node.path)
    }

    private fun trackExpansion(path: TreePath, expanded: Boolean) {
        if (rebuilding || searchField.text.isNotBlank()) return
        val group = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? CatalogGroup ?: return
        if (expanded) collapsedGroups.remove(group.key) else collapsedGroups.add(group.key)
    }

    private fun leafNodes(): List<DefaultMutableTreeNode> =
        root.depthFirstEnumeration().asSequence()
            .map { it as DefaultMutableTreeNode }
            .filter { it.userObject is CatalogLeaf }
            .toList()

    private fun focusFirstLeaf() {
        val first = leafNodes().firstOrNull() ?: return
        val path = TreePath(first.path)
        tree.selectionPath = path
        tree.scrollPathToVisible(path)
        tree.requestFocusInWindow()
    }

    private fun openFirstMatch() {
        val target = selectedLeaf() ?: leafNodes().firstOrNull()?.userObject as? CatalogLeaf ?: return
        onOpen(target.utility)
    }

    private fun selectedLeaf(): CatalogLeaf? =
        (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? CatalogLeaf

    private fun leafAt(event: MouseEvent): CatalogLeaf? {
        val path = tree.getPathForLocation(event.x, event.y) ?: return null
        return (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? CatalogLeaf
    }

    private fun handleMouse(event: MouseEvent) {
        if (!event.isPopupTrigger) return
        val path = tree.getPathForLocation(event.x, event.y) ?: return
        tree.selectionPath = path
        val leaf = selectedLeaf() ?: return
        popupFor(leaf).show(tree, event.x, event.y)
    }

    private fun showPopupAtSelection() {
        val leaf = selectedLeaf() ?: return
        val bounds = tree.getPathBounds(tree.selectionPath) ?: return
        popupFor(leaf).show(tree, bounds.x, bounds.y + bounds.height)
    }

    private fun popupFor(leaf: CatalogLeaf): JPopupMenu {
        val menu = JPopupMenu()
        val open = JMenuItem(Messages.text("catalog.open"))
        open.addActionListener { onOpen(leaf.utility) }
        val favoriteKey = if (isFavorite(leaf.utility)) "catalog.favorite.remove" else "catalog.favorite.add"
        val favorite = JMenuItem(Messages.text(favoriteKey), StarIcon())
        favorite.addActionListener { toggleFavorite(leaf.utility) }
        menu.add(open)
        menu.add(favorite)
        return menu
    }

    private fun bind(component: JComponent, stroke: KeyStroke, key: String, action: () -> Unit) {
        component.getInputMap(JComponent.WHEN_FOCUSED).put(stroke, key)
        component.actionMap.put(key, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = action()
        })
    }

    private data class CatalogLeaf(val utility: Utility, val groupKey: CatalogGroupKey, val favorite: Boolean)

    private class CatalogRenderer : DefaultTreeCellRenderer() {
        private val star = StarIcon()
        private val blank = StarIcon(visible = false)

        override fun getTreeCellRendererComponent(
            tree: JTree?,
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean
        ): Component {
            val item = (value as? DefaultMutableTreeNode)?.userObject
            val text = when (item) {
                is CatalogGroup -> Messages.text("catalog.group", item.label, item.utilities.size.toString())
                is CatalogLeaf -> item.utility.descriptor.displayName
                else -> ""
            }
            super.getTreeCellRendererComponent(tree, text, selected, expanded, leaf, row, hasFocus)
            when (item) {
                is CatalogGroup -> {
                    font = tree?.font?.deriveFont(Font.BOLD)
                    icon = if (item.isFavorites) star else null
                    toolTipText = null
                }
                is CatalogLeaf -> {
                    font = tree?.font
                    icon = if (item.favorite) star else blank
                    toolTipText = item.utility.descriptor.summary.ifBlank { null }
                }
                else -> icon = null
            }
            return this
        }
    }

    private companion object {
        const val GAP = 4
        const val PLACEHOLDER_PROPERTY = "JTextField.placeholderText"
        const val CLEAR_BUTTON_PROPERTY = "JTextField.showClearButton"
        const val FOCUS_TREE_KEY = "dev-utils.catalog.focusTree"
        const val OPEN_FIRST_KEY = "dev-utils.catalog.openFirst"
        const val CLEAR_KEY = "dev-utils.catalog.clearSearch"
        const val OPEN_SELECTED_KEY = "dev-utils.catalog.openSelected"
        const val POPUP_KEY = "dev-utils.catalog.popup"
    }
}
