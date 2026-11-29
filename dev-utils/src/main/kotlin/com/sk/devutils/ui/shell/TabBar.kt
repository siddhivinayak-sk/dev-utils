package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatClientProperties
import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.tab.UtilityTabView
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.BiConsumer
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.DefaultListCellRenderer
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities

class TabBar(
    private val tabManager: TabManager,
    private val viewFactory: (UtilityTab) -> UtilityTabView,
    private val onRenameRequest: (UtilityTab) -> Unit,
    private val onCloseRequest: (UtilityTab) -> Unit,
    private val releasedKeys: List<KeyStroke> = emptyList(),
    private val welcome: JComponent? = null
) : JPanel(CardLayout()), AutoCloseable {

    val tabbedPane = JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT)
    val overflowButton = JButton(ChevronIcon())
    val closeAllButton = JButton(ActionIcons.icon(ActionIcons.CLOSE_ALL))
    private val trailingControls = JPanel(BorderLayout())

    private val views = HashMap<Long, UtilityTabView>()
    private val activeViewListeners = CopyOnWriteArrayList<(UtilityTabView?) -> Unit>()
    private val tabListener = SyncListener()
    private val mouseHandler = TabMouseHandler()
    private var hookedAreas: List<Component> = emptyList()
    private var syncing = false
    private var closed = false

    init {
        configureOverflowButton()
        tabbedPane.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true)
        tabbedPane.putClientProperty(
            FlatClientProperties.TABBED_PANE_TAB_CLOSE_TOOLTIPTEXT,
            Messages.text("tabbar.close.tooltip")
        )
        tabbedPane.putClientProperty(
            FlatClientProperties.TABBED_PANE_TAB_CLOSE_CALLBACK,
            BiConsumer<JTabbedPane, Int> { _, index -> requestClose(index) }
        )
        tabbedPane.putClientProperty(
            FlatClientProperties.TABBED_PANE_TABS_POPUP_POLICY,
            FlatClientProperties.TABBED_PANE_POLICY_NEVER
        )
        tabbedPane.putClientProperty(FlatClientProperties.TABBED_PANE_TRAILING_COMPONENT, trailingControls)
        tabbedPane.accessibleContext.accessibleName = Messages.text("tabbar.accessible")
        tabbedPane.addChangeListener { selectionChanged() }
        tabbedPane.addPropertyChangeListener(UI_PROPERTY) { hookTabArea() }
        hookTabArea()
        ShortcutGuard.release(tabbedPane, releasedKeys)
        add(tabbedPane, TABS_CARD)
        welcome?.let { add(it, WELCOME_CARD) }
        tabManager.addListener(tabListener)
        rebuild(tabManager.openTabs(), tabManager.activeIndex)
        showCard()
    }

    val tabCount: Int get() = tabbedPane.tabCount

    val welcomeVisible: Boolean get() = welcome != null && tabManager.size == 0

    private fun showCard() {
        val card = if (welcomeVisible) WELCOME_CARD else TABS_CARD
        (layout as CardLayout).show(this, card)
    }

    fun titleAt(index: Int): String = tabbedPane.getTitleAt(index)

    fun activeView(): UtilityTabView? = tabManager.activeTab()?.let { views[it.id] }

    fun viewFor(tab: UtilityTab): UtilityTabView? = views[tab.id]

    fun createdViews(): List<UtilityTabView> = views.values.toList()

    fun addActiveViewListener(listener: (UtilityTabView?) -> Unit): AutoCloseable {
        activeViewListeners.add(listener)
        return AutoCloseable { activeViewListeners.remove(listener) }
    }

    fun showOverflowList() {
        val entries = TabOverflow.entries(tabManager.openTabs(), tabManager.activeIndex)
        if (entries.isEmpty()) return
        val list = JList(entries.toTypedArray())
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.visibleRowCount = TabOverflow.visibleRows(entries.size)
        list.accessibleContext.accessibleName = Messages.text("tabbar.overflow.accessible")
        list.cellRenderer = OverflowRenderer()
        val active = entries.indexOfFirst { it.active }
        if (active >= 0) {
            list.selectedIndex = active
            list.ensureIndexIsVisible(active)
        }
        val popup = JPopupMenu()
        val scroll = JScrollPane(list)
        scroll.border = BorderFactory.createEmptyBorder()
        popup.add(scroll)
        val choose: () -> Unit = {
            popup.isVisible = false
            list.selectedValue?.let { entry -> if (entry.index < tabManager.size) tabManager.activate(entry.index) }
        }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(event: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(event)) choose()
            }
        })
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), CHOOSE_KEY)
        list.actionMap.put(CHOOSE_KEY, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent?) = choose()
        })
        if (overflowButton.isShowing) {
            popup.show(overflowButton, 0, overflowButton.height)
        } else {
            popup.show(tabbedPane, 0, 0)
        }
        list.requestFocusInWindow()
    }

    override fun close() {
        if (closed) return
        closed = true
        tabManager.removeListener(tabListener)
        unhookTabArea()
        views.values.forEach(::closeView)
        views.clear()
    }

    private fun configureOverflowButton() {
        configureStripButton(overflowButton, "tabbar.overflow.tooltip", "tabbar.overflow.accessible")
        overflowButton.addActionListener { showOverflowList() }
        configureStripButton(closeAllButton, "tabbar.closeAll.tooltip", "tabbar.closeAll.accessible")
        closeAllButton.addActionListener { if (!closed && tabManager.size > 0) tabManager.closeAll() }
        val buttons = Box.createHorizontalBox()
        buttons.add(closeAllButton)
        buttons.add(overflowButton)
        trailingControls.isOpaque = false
        trailingControls.add(buttons, BorderLayout.EAST)
    }

    private fun configureStripButton(button: JButton, tooltipKey: String, accessibleKey: String) {
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON)
        button.toolTipText = Messages.text(tooltipKey)
        button.accessibleContext.accessibleName = Messages.text(accessibleKey)
        button.isFocusable = false
    }

    private fun rebuild(tabs: List<UtilityTab>, activeIndex: Int) {
        withSync {
            views.values.forEach(::closeView)
            views.clear()
            tabbedPane.removeAll()
            tabs.forEachIndexed { index, tab -> insert(tab, JPanel(), index) }
        }
        activate(tabs.getOrNull(activeIndex), activeIndex)
    }

    private fun insert(tab: UtilityTab, component: Component, index: Int) {
        tabbedPane.insertTab(tab.title, null, component, tab.utility.descriptor.displayName, index)
    }

    private fun activate(tab: UtilityTab?, index: Int) {
        if (tab != null && index in 0 until tabbedPane.tabCount) {
            withSync { tabbedPane.selectedIndex = index }
            viewAt(index, tab)
        }
        val view = activeView()
        activeViewListeners.forEach { it(view) }
    }

    private fun viewAt(index: Int, tab: UtilityTab): UtilityTabView? {
        views[tab.id]?.let { return it }
        val view = try {
            viewFactory(tab)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=${tab.utilityId} error=${failure.javaClass.name} stage=tab-view")
            withSync { tabbedPane.setComponentAt(index, failedPlaceholder()) }
            return null
        }
        views[tab.id] = view
        ShortcutGuard.release(view, releasedKeys)
        withSync { tabbedPane.setComponentAt(index, view) }
        return view
    }

    private fun failedPlaceholder(): JComponent =
        JLabel(Messages.text("tabbar.view.failed"), SwingConstants.CENTER)

    private fun syncSelection() {
        val index = tabManager.activeIndex
        if (index in 0 until tabbedPane.tabCount && tabbedPane.selectedIndex != index) {
            withSync { tabbedPane.selectedIndex = index }
        }
    }

    private fun selectionChanged() {
        if (syncing || closed) return
        val index = tabbedPane.selectedIndex
        if (index in 0 until tabManager.size && index != tabManager.activeIndex) tabManager.activate(index)
    }

    private fun requestClose(index: Int) {
        tabManager.openTabs().getOrNull(index)?.let(onCloseRequest)
    }

    private fun closeView(view: UtilityTabView) {
        try {
            view.close()
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=${view.tab.utilityId} error=${failure.javaClass.name} stage=tab-view-close")
        }
    }

    private fun withSync(block: () -> Unit) {
        val previous = syncing
        syncing = true
        try {
            block()
        } finally {
            syncing = previous
        }
    }

    private fun hookTabArea() {
        unhookTabArea()
        val areas = listOf<Component>(tabbedPane)
        areas.forEach { area ->
            area.addMouseListener(mouseHandler)
            area.addMouseMotionListener(mouseHandler)
        }
        hookedAreas = areas
    }

    private fun unhookTabArea() {
        hookedAreas.forEach { area ->
            area.removeMouseListener(mouseHandler)
            area.removeMouseMotionListener(mouseHandler)
        }
        hookedAreas = emptyList()
    }

    private fun spans(): List<TabSpan> =
        (0 until tabbedPane.tabCount).map { index ->
            val bounds = tabbedPane.getBoundsAt(index)
            if (bounds == null) TabSpan(Int.MIN_VALUE, Int.MIN_VALUE) else TabSpan(bounds.x, bounds.x + bounds.width)
        }

    internal fun tabMenu(tab: UtilityTab): JPopupMenu {
        val context = ShellContext.forTab(tabManager.indexOf(tab), tabManager.size, tabManager.closedCount)
        val menu = JPopupMenu()
        menu.accessibleContext.accessibleName = Messages.text("tabbar.menu.accessible")
        menu.add(menuItem("tabbar.menu.rename", ShortcutActions.RENAME_TAB, context) { onRenameRequest(tab) })
        menu.add(menuItem("tabbar.menu.duplicate", ShellActionIds.DUPLICATE_TAB, context) { ifOpen(tab, tabManager::duplicate) })
        menu.addSeparator()
        menu.add(menuItem("tabbar.menu.close", ShortcutActions.CLOSE_TAB, context) { onCloseRequest(tab) })
        menu.add(menuItem("tabbar.menu.closeOthers", ShellActionIds.CLOSE_OTHER_TABS, context) { ifOpen(tab, tabManager::closeOthers) })
        menu.add(menuItem("tabbar.menu.closeRight", ShellActionIds.CLOSE_TABS_RIGHT, context) { ifOpen(tab, tabManager::closeToTheRight) })
        menu.add(menuItem("tabbar.menu.closeAll", ShellActionIds.CLOSE_ALL_TABS, context) { tabManager.closeAll() })
        menu.addSeparator()
        menu.add(menuItem("tabbar.menu.reopen", ShortcutActions.REOPEN_TAB, context) { tabManager.reopenLast() })
        return menu
    }

    private fun menuItem(labelKey: String, actionId: String, context: ShellContext, perform: () -> Unit): JMenuItem {
        val label = Messages.text(labelKey)
        val item = JMenuItem(label)
        item.accessibleContext.accessibleName = label
        item.actionCommand = actionId
        item.isEnabled = ShellActionRules.isEnabled(actionId, context)
        item.addActionListener { if (!closed) perform() }
        return item
    }

    private fun ifOpen(tab: UtilityTab, command: (UtilityTab) -> Unit) {
        if (tabManager.indexOf(tab) >= 0) command(tab)
    }

    private fun showTabMenu(tab: UtilityTab, point: Point) {
        tabMenu(tab).show(tabbedPane, point.x, point.y)
    }

    private inner class TabMouseHandler : MouseAdapter() {
        private var pressIndex = TabDrag.NO_TARGET
        private var pressPoint: Point? = null
        private var dragging = false

        override fun mousePressed(event: MouseEvent) {
            val point = toPane(event)
            if (event.isPopupTrigger) {
                popup(point)
                return
            }
            if (SwingUtilities.isLeftMouseButton(event)) {
                pressIndex = tabbedPane.indexAtLocation(point.x, point.y)
                pressPoint = point
            }
        }

        override fun mouseDragged(event: MouseEvent) {
            val start = pressPoint ?: return
            if (pressIndex < 0 || dragging) return
            val point = toPane(event)
            if (TabDrag.started(point.x - start.x, point.y - start.y)) {
                dragging = true
                tabbedPane.cursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
            }
        }

        override fun mouseReleased(event: MouseEvent) {
            val point = toPane(event)
            if (event.isPopupTrigger) {
                reset()
                popup(point)
                return
            }
            if (dragging) {
                val from = pressIndex
                val target = TabDrag.targetIndex(spans(), point.x, from)
                if (target != TabDrag.NO_TARGET && target != from && from < tabManager.size) {
                    tabManager.move(from, target)
                }
            }
            reset()
        }

        override fun mouseClicked(event: MouseEvent) {
            val point = toPane(event)
            val index = tabbedPane.indexAtLocation(point.x, point.y)
            val tab = tabManager.openTabs().getOrNull(index) ?: return
            when {
                SwingUtilities.isLeftMouseButton(event) && event.clickCount == 2 -> onRenameRequest(tab)
                SwingUtilities.isMiddleMouseButton(event) && event.clickCount == 1 -> onCloseRequest(tab)
            }
        }

        private fun popup(point: Point) {
            val index = tabbedPane.indexAtLocation(point.x, point.y)
            tabManager.openTabs().getOrNull(index)?.let { showTabMenu(it, point) }
        }

        private fun reset() {
            if (dragging) tabbedPane.cursor = Cursor.getDefaultCursor()
            dragging = false
            pressIndex = TabDrag.NO_TARGET
            pressPoint = null
        }

        private fun toPane(event: MouseEvent): Point =
            if (event.component === tabbedPane) event.point else SwingUtilities.convertPoint(event.component, event.point, tabbedPane)
    }

    private inner class SyncListener : TabManagerListener {
        override fun tabOpened(tab: UtilityTab, index: Int) {
            withSync { insert(tab, JPanel(), index) }
            showCard()
        }

        override fun tabClosed(tab: UtilityTab, index: Int) {
            if (index in 0 until tabbedPane.tabCount) withSync { tabbedPane.removeTabAt(index) }
            views.remove(tab.id)?.let(::closeView)
            syncSelection()
            showCard()
        }

        override fun tabRenamed(tab: UtilityTab) {
            val index = tabManager.indexOf(tab)
            if (index in 0 until tabbedPane.tabCount) tabbedPane.setTitleAt(index, tab.title)
        }

        override fun tabMoved(tab: UtilityTab, fromIndex: Int, toIndex: Int) {
            withSync {
                val component = tabbedPane.getComponentAt(fromIndex)
                tabbedPane.removeTabAt(fromIndex)
                insert(tab, component, toIndex)
            }
            syncSelection()
        }

        override fun activeTabChanged(tab: UtilityTab?, index: Int) = activate(tab, index)

        override fun tabsReplaced(tabs: List<UtilityTab>, activeIndex: Int) {
            rebuild(tabs, activeIndex)
            showCard()
        }
    }

    private class OverflowRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val component = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
            val entry = value as? OverflowEntry ?: return component
            text = entry.title
            toolTipText = entry.detail
            font = font.deriveFont(if (entry.active) Font.BOLD else Font.PLAIN)
            return component
        }
    }

    private class ChevronIcon : Icon {
        override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
            val painter = graphics.create() as Graphics2D
            try {
                painter.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                painter.color = component?.foreground ?: painter.color
                val xs = intArrayOf(x + 1, x + ICON_SIZE - 1, x + ICON_SIZE / 2)
                val ys = intArrayOf(y + ICON_SIZE / 3, y + ICON_SIZE / 3, y + ICON_SIZE * 3 / 4)
                painter.fillPolygon(xs, ys, xs.size)
            } finally {
                painter.dispose()
            }
        }

        override fun getIconWidth(): Int = ICON_SIZE

        override fun getIconHeight(): Int = ICON_SIZE
    }

    private companion object {
        const val UI_PROPERTY = "UI"
        const val TABS_CARD = "tabs"
        const val WELCOME_CARD = "welcome"
        const val CHOOSE_KEY = "dev-utils.tabbar.choose"
        const val ICON_SIZE = 10
    }
}
