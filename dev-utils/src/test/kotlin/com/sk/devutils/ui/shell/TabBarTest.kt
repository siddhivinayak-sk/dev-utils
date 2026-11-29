package com.sk.devutils.ui.shell

import com.formdev.flatlaf.FlatClientProperties
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.BorderLayout
import java.awt.Container
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TabBarTest {

    private class NamedUtility(name: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = name.lowercase(),
            displayName = name,
            category = UtilityCategory.ENCODING,
            summary = name,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        override fun supportsStreaming(): Boolean = false
    }

    @Test
    fun `tab bar mirrors the tab manager and creates views lazily`() {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            UtilityExecutor(workerCount = 1).use { executor ->
                onEdt {
                    val manager = TabManager(service, autoPersist = false)
                    val first = manager.open(NamedUtility("Alpha"))
                    val second = manager.open(NamedUtility("Beta"))
                    val third = manager.open(NamedUtility("Gamma"))
                    val created = ArrayList<UtilityTabView>()
                    val bar = TabBar(manager, { tab -> UtilityTabView(tab, executor).also(created::add) }, {}, { manager.close(it) })
                    assertEquals(listOf("Alpha", "Beta", "Gamma"), titles(bar))
                    assertEquals(2, bar.tabbedPane.selectedIndex)
                    assertEquals(listOf(third), created.map { it.tab })
                    assertSame(bar.viewFor(third), bar.activeView())

                    bar.tabbedPane.selectedIndex = 0
                    assertEquals(0, manager.activeIndex)
                    assertEquals(listOf(third, first), created.map { it.tab })
                    assertSame(bar.tabbedPane.getComponentAt(0), bar.viewFor(first))

                    manager.move(0, 2)
                    assertEquals(listOf("Beta", "Gamma", "Alpha"), titles(bar))
                    assertEquals(2, bar.tabbedPane.selectedIndex)
                    assertSame(bar.tabbedPane.getComponentAt(2), bar.viewFor(first))

                    manager.rename(second, "Renamed")
                    assertEquals("Renamed", bar.titleAt(0))

                    val closing = assertNotNull(bar.viewFor(first))
                    manager.close(first)
                    assertEquals(listOf("Renamed", "Gamma"), titles(bar))
                    assertNull(bar.viewFor(first))
                    assertNull(closing.parent)
                    assertEquals(manager.activeIndex, bar.tabbedPane.selectedIndex)

                    bar.close()
                    manager.open(NamedUtility("Delta"))
                    assertEquals(2, bar.tabCount)
                }
            }
        }
    }

    @Test
    fun `tab context menu lists the tab commands and disables those that cannot apply`() {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            UtilityExecutor(workerCount = 1).use { executor ->
                onEdt {
                    val manager = TabManager(service, autoPersist = false)
                    val first = manager.open(NamedUtility("Alpha"))
                    manager.open(NamedUtility("Beta"))
                    val last = manager.open(NamedUtility("Gamma"))
                    val bar = TabBar(manager, { tab -> UtilityTabView(tab, executor) }, {}, { manager.close(it) })

                    val lastMenu = items(bar.tabMenu(last))
                    assertEquals(
                        listOf(
                            "Rename...", "Duplicate", null, "Close", "Close Others", "Close Tabs to the Right",
                            "Close All", null, "Reopen Closed Tab"
                        ),
                        lastMenu.map { it?.text }
                    )
                    lastMenu.filterNotNull().forEach { assertEquals(it.text, it.accessibleContext.accessibleName) }
                    assertFalse(item(lastMenu, ShellActionIds.CLOSE_TABS_RIGHT).isEnabled)
                    assertFalse(item(lastMenu, ShortcutActions.REOPEN_TAB).isEnabled)
                    assertTrue(item(lastMenu, ShellActionIds.CLOSE_OTHER_TABS).isEnabled)

                    item(items(bar.tabMenu(first)), ShellActionIds.CLOSE_TABS_RIGHT).doClick()
                    assertEquals(listOf("Alpha"), titles(bar))

                    val single = items(bar.tabMenu(first))
                    assertFalse(item(single, ShellActionIds.CLOSE_OTHER_TABS).isEnabled)
                    assertTrue(item(single, ShortcutActions.REOPEN_TAB).isEnabled)
                    item(single, ShortcutActions.REOPEN_TAB).doClick()
                    assertEquals(listOf("Alpha", "Beta"), titles(bar))
                    bar.close()
                }
            }
        }
    }

    @Test
    fun `strip controls stay at the right edge and close all tabs at once`() {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            UtilityExecutor(workerCount = 1).use { executor ->
                onEdt {
                    val manager = TabManager(service, autoPersist = false)
                    manager.open(NamedUtility("Alpha"))
                    manager.open(NamedUtility("Beta"))
                    manager.open(NamedUtility("Gamma"))
                    val bar = TabBar(manager, { tab -> UtilityTabView(tab, executor) }, {}, { manager.close(it) })
                    val trailing = assertIs<JPanel>(bar.tabbedPane.getClientProperty(FlatClientProperties.TABBED_PANE_TRAILING_COMPONENT))
                    val layout = assertIs<BorderLayout>(trailing.layout)
                    val east = assertIs<Container>(layout.getLayoutComponent(BorderLayout.EAST))
                    assertEquals(listOf(bar.closeAllButton, bar.overflowButton), east.components.toList())
                    assertFalse(trailing.isOpaque)
                    assertEquals("Close all tabs", bar.closeAllButton.toolTipText)
                    assertEquals("Close all tabs", bar.closeAllButton.accessibleContext.accessibleName)
                    assertNotNull(bar.closeAllButton.icon)
                    bar.closeAllButton.doClick()
                    assertEquals(0, manager.size)
                    assertEquals(0, bar.tabCount)
                    manager.reopenLast()
                    assertEquals(1, bar.tabCount)
                    bar.close()
                }
            }
        }
    }

    private fun items(menu: JPopupMenu): List<JMenuItem?> =
        menu.components.map { it as? JMenuItem }

    private fun item(items: List<JMenuItem?>, actionId: String): JMenuItem =
        assertNotNull(items.firstOrNull { it?.actionCommand == actionId }, actionId)

    private fun titles(bar: TabBar): List<String> = (0 until bar.tabCount).map(bar::titleAt)

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }
}
