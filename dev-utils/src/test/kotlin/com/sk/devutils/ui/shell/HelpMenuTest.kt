package com.sk.devutils.ui.shell

import com.sk.devutils.ui.catalog.CatalogSamples
import com.sk.devutils.ui.catalog.CommandPalette
import com.sk.devutils.ui.catalog.PaletteEntry
import com.sk.devutils.ui.catalog.PaletteSearch
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.util.spi.Utility
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.KeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HelpMenuTest {

    private val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)

    @Test
    fun helpMenuListsTheRequiredItemsInOrder() {
        val help = MenuLayout.standard().first { it.labelKey == "menu.help" }
        val ids = help.slots.mapNotNull(MenuLayout::actionIdOf)
        assertEquals(
            listOf(
                ShortcutActions.HELP_UTILITY,
                ShellActionIds.GETTING_STARTED,
                ShellActionIds.SHORTCUTS,
                ShellActionIds.OPEN_LOG_FOLDER,
                ShellActionIds.CHECK_UPDATES,
                ShellActionIds.ABOUT_DEVICE,
                ShellActionIds.ABOUT
            ),
            ids
        )
        assertEquals(
            listOf("Help for Current Utility", "Getting Started", "Keyboard Shortcuts", "Open Log Folder", "Check for Updates", "About Your Device", "About Dev Utils"),
            ids.map { MenuBarBuilder.labelFor(it, scheme) }
        )
    }

    @Test
    fun builtHelpMenuCarriesF1OnTheCurrentUtilityItem() {
        val ids = MenuLayout.actionIds(MenuLayout.standard())
        val actions = ids.associateWith { id ->
            ShellAction(id, MenuBarBuilder.labelFor(id, scheme), scheme.keyStroke(id), { true }) {}
        }
        val submenus = mapOf(
            ShellActionIds.OPEN_RECENT to JMenu("recent"),
            ShellActionIds.SEND_OUTPUT to JMenu("send")
        )
        val bar = MenuBarBuilder(actions, submenus, scheme.platform, onMenuSelected = {}).build()
        val menu = (0 until bar.menuCount).map { bar.getMenu(it) }.last { it.text == "Help" }
        val items = menu.menuComponents.filterIsInstance<JMenuItem>()
        assertEquals(7, items.size)
        assertEquals("Help for Current Utility", items.first().text)
        assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), items.first().accelerator)
    }

    @Test
    fun helpActionsFollowTheActiveTab() {
        val none = ShellContext.EMPTY.copy(utilityCount = 2)
        val tab = none.copy(tabCount = 1, hasActiveView = true)
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.HELP_UTILITY, none))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.HELP_UTILITY, tab))
        listOf(ShellActionIds.GETTING_STARTED, ShellActionIds.OPEN_LOG_FOLDER).forEach {
            assertTrue(ShellActionRules.isEnabled(it, none), it)
        }
    }

    @Test
    fun f1IsRegisteredAsHelpUtilityWithoutClashes() {
        assertEquals(ShortcutActions.HELP_UTILITY, scheme.actionFor(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0))?.actionId)
        assertEquals("F1", scheme.keyText(ShortcutActions.HELP_UTILITY))
        assertEquals(scheme.entries.size, scheme.entries.map { scheme.keyStroke(it) }.toSet().size)
    }

    @Test
    fun paletteListsHelpEntriesWhenSearchingForHelpAndActivatesThem() {
        val registry = CatalogSamples.registry()
        val search = PaletteSearch(registry)
        assertTrue(search.search("json").none { it is PaletteEntry.HelpEntry })
        assertTrue(search.search("").none { it is PaletteEntry.HelpEntry })
        val entries = search.search("help json")
        assertEquals(listOf("Help: JSON Formatter"), entries.map { it.displayName }.take(1))
        assertEquals(listOf("help:json", "help:json-yaml").sorted(), entries.map { it.id }.sorted().filter { it.startsWith("help:json") })
        val all = search.search("help")
        assertEquals(registry.listed().size, all.count { it is PaletteEntry.HelpEntry })
        val ranked = search.search("help base64")
        assertTrue(ranked.first() is PaletteEntry.HelpEntry)
        val opened = mutableListOf<Utility>()
        val palette = CommandPalette(null, search, onOpenUtility = {}, onOpenHelp = { opened += it })
        palette.activate(entries.first())
        assertEquals(listOf("json"), opened.map { it.descriptor.id })
    }

    @Test
    fun logFolderOpensThroughTheInjectedOpenerAndReportsFailure() {
        val directory = Files.createTempDirectory("devutils-logs").resolve("logs")
        var target: Path? = null
        assertTrue(LogFolder.open(directory) { target = it })
        assertEquals(directory, target)
        assertTrue(Files.isDirectory(directory))
        assertFalse(LogFolder.open(directory) { throw UnsupportedOperationException("no desktop") })
    }
}
