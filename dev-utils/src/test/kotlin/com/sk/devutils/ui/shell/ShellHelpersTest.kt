package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PersistedAppearance
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.SessionState
import com.sk.devutils.persist.WindowBounds
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutActions
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ShellHelpersTest {

    private class FakeUtility(id: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id.uppercase(Locale.ROOT),
            category = UtilityCategory.ENCODING,
            summary = id,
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

    private val screen = WindowBounds(0, 0, 1920, 1040)
    private val second = WindowBounds(1920, 0, 1280, 1024)

    @Test
    fun `tab and file actions are unavailable without an active view`() {
        val empty = ShellContext(utilityCount = 3, tabCount = 0, hasActiveView = false, runEnabled = false, loadEnabled = false, saveEnabled = false)
        val gated = listOf(
            ShortcutActions.CLOSE_TAB,
            ShortcutActions.RENAME_TAB,
            ShortcutActions.NEXT_TAB,
            ShortcutActions.PREVIOUS_TAB,
            ShortcutActions.RUN,
            ShortcutActions.LOAD_FILE,
            ShortcutActions.SAVE_FILE,
            ShortcutActions.FIND,
            ShortcutActions.REPLACE,
            ShortcutActions.GO_TO_LINE,
            ShellActionIds.TAB_LIST,
            ShellActionIds.OPEN_RECENT,
            ShellActionIds.PIPELINE,
            ShellActionIds.SEND_OUTPUT
        )
        gated.forEach { assertFalse(ShellActionRules.isEnabled(it, empty), it) }
        val always = listOf(
            ShortcutActions.NEW_TAB,
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.SETTINGS,
            ShellActionIds.EXIT,
            ShellActionIds.ABOUT,
            ShellActionIds.SHORTCUTS,
            ShellActionIds.TOGGLE_CATALOG
        )
        always.forEach { assertTrue(ShellActionRules.isEnabled(it, empty), it) }
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.NEW_TAB, ShellContext.EMPTY))
    }

    @Test
    fun `run load save and tab switching follow the active view state`() {
        val single = ShellContext(utilityCount = 2, tabCount = 1, hasActiveView = true, runEnabled = false, loadEnabled = true, saveEnabled = true)
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.RUN, single))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.LOAD_FILE, single))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.SAVE_FILE, single))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.CLOSE_TAB, single))
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.NEXT_TAB, single))
        val many = single.copy(tabCount = 3, runEnabled = true, loadEnabled = false)
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.RUN, many))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.NEXT_TAB, many))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.PREVIOUS_TAB, many))
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.LOAD_FILE, many))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.OPEN_RECENT, many))
    }

    @Test
    fun `tab commands follow the target tab position and the closed tab count`() {
        val only = ShellContext.forTab(tabIndex = 0, tabCount = 1, closedCount = 0)
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.RENAME_TAB, only))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.CLOSE_TAB, only))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.DUPLICATE_TAB, only))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.CLOSE_ALL_TABS, only))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.CLOSE_OTHER_TABS, only))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.CLOSE_TABS_RIGHT, only))
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.REOPEN_TAB, only))

        val first = ShellContext.forTab(tabIndex = 0, tabCount = 3, closedCount = 2)
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.CLOSE_OTHER_TABS, first))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.CLOSE_TABS_RIGHT, first))
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.REOPEN_TAB, first))

        val last = first.copy(tabIndex = 2)
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.CLOSE_OTHER_TABS, last))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.CLOSE_TABS_RIGHT, last))

        val none = ShellContext.forTab(tabIndex = ShellContext.NO_TAB, tabCount = 0, closedCount = 1)
        listOf(
            ShellActionIds.DUPLICATE_TAB,
            ShellActionIds.CLOSE_OTHER_TABS,
            ShellActionIds.CLOSE_TABS_RIGHT,
            ShellActionIds.CLOSE_ALL_TABS,
            ShortcutActions.CLOSE_TAB,
            ShortcutActions.RENAME_TAB
        ).forEach { assertFalse(ShellActionRules.isEnabled(it, none), it) }
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.REOPEN_TAB, none))
    }

    @Test
    fun `file menu follows the specified order`() {
        val file = MenuLayout.standard().first { it.labelKey == "menu.file" }
        val sep = "-"
        val order = file.slots.map { MenuLayout.actionIdOf(it) ?: sep }
        assertEquals(
            listOf(
                ShortcutActions.NEW_TAB,
                ShellActionIds.DUPLICATE_TAB,
                sep,
                ShortcutActions.LOAD_FILE,
                ShellActionIds.OPEN_RECENT,
                sep,
                ShortcutActions.SAVE_FILE,
                ShortcutActions.SAVE_INPUT,
                sep,
                ShellActionIds.IMPORT_PRESETS,
                ShellActionIds.EXPORT_PRESETS,
                sep,
                ShortcutActions.CLOSE_TAB,
                ShellActionIds.CLOSE_OTHER_TABS,
                ShellActionIds.CLOSE_ALL_TABS,
                ShortcutActions.REOPEN_TAB,
                sep,
                ShellActionIds.EXIT
            ),
            order
        )
        val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        assertEquals("Ctrl+W", scheme.keyText(ShortcutActions.CLOSE_TAB))
        assertEquals("Ctrl+Shift+T", scheme.keyText(ShortcutActions.REOPEN_TAB))
        assertEquals("Cmd+Shift+T", KeyboardShortcutScheme(ShortcutPlatform.MAC).keyText(ShortcutActions.REOPEN_TAB))
        assertEquals("Reopen Closed Tab", MenuBarBuilder.labelFor(ShortcutActions.REOPEN_TAB, scheme))
        assertEquals("Duplicate Tab", MenuBarBuilder.labelFor(ShellActionIds.DUPLICATE_TAB, scheme))
        assertEquals("Open Input File...", MenuBarBuilder.labelFor(ShortcutActions.LOAD_FILE, scheme))
        assertEquals("Save Output As...", MenuBarBuilder.labelFor(ShortcutActions.SAVE_FILE, scheme))
        assertEquals("Save Input As...", MenuBarBuilder.labelFor(ShortcutActions.SAVE_INPUT, scheme))
        assertEquals("Ctrl+O", scheme.keyText(ShortcutActions.LOAD_FILE))
        assertEquals("Ctrl+S", scheme.keyText(ShortcutActions.SAVE_FILE))
        assertEquals("Ctrl+Shift+S", scheme.keyText(ShortcutActions.SAVE_INPUT))
    }

    @Test
    fun `edit menu adds the output and input commands with their shortcuts`() {
        val edit = MenuLayout.standard().first { it.labelKey == "menu.edit" }
        val ids = edit.slots.mapNotNull(MenuLayout::actionIdOf)
        val start = ids.indexOf(ShortcutActions.SELECT_ALL) + 1
        assertEquals(
            listOf(ShortcutActions.COPY_OUTPUT, ShellActionIds.CLEAR_INPUT, ShortcutActions.USE_OUTPUT),
            ids.subList(start, start + 3)
        )
        val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        assertEquals("Ctrl+Shift+C", scheme.keyText(ShortcutActions.COPY_OUTPUT))
        assertEquals("Ctrl+Shift+U", scheme.keyText(ShortcutActions.USE_OUTPUT))
        assertEquals("Cmd+Shift+U", KeyboardShortcutScheme(ShortcutPlatform.MAC).keyText(ShortcutActions.USE_OUTPUT))
        assertEquals("Clear Input", MenuBarBuilder.labelFor(ShellActionIds.CLEAR_INPUT, scheme))
        assertEquals("Use Output as Input", MenuBarBuilder.labelFor(ShortcutActions.USE_OUTPUT, scheme))
    }

    @Test
    fun `input commands are disabled when the utility takes no input`() {
        val noInput = ShellContext(utilityCount = 1, tabCount = 1, hasActiveView = true, runEnabled = true, loadEnabled = false, saveEnabled = true)
        val withInput = noInput.copy(acceptsInput = true, loadEnabled = true)
        listOf(ShortcutActions.LOAD_FILE, ShortcutActions.SAVE_INPUT, ShellActionIds.CLEAR_INPUT, ShortcutActions.USE_OUTPUT).forEach {
            assertFalse(ShellActionRules.isEnabled(it, noInput), it)
            assertTrue(ShellActionRules.isEnabled(it, withInput), it)
        }
        assertTrue(ShellActionRules.isEnabled(ShortcutActions.COPY_OUTPUT, noInput))
        assertFalse(ShellActionRules.isEnabled(ShortcutActions.COPY_OUTPUT, ShellContext.EMPTY))
    }

    @Test
    fun `new tab prefers the active then the empty-tab utility`() {
        val base64 = FakeUtility("base64")
        val json = FakeUtility("json")
        val registry = UtilityRegistry(listOf(json, base64))
        val policy = SessionPolicy()
        assertSame(json, ShellActionRules.newTabUtility(json, registry, policy))
        assertSame(base64, ShellActionRules.newTabUtility(null, registry, policy))
        assertSame(json, ShellActionRules.newTabUtility(null, registry, policy.copy(emptyTabUtilityId = "missing")))
        assertNull(ShellActionRules.newTabUtility(null, UtilityRegistry(), policy))
    }

    @Test
    fun `on-screen bounds are kept and oversized bounds are clamped`() {
        val saved = WindowBounds(100, 80, 1200, 800)
        assertEquals(saved, WindowPlacement.place(saved, listOf(screen, second)))
        val onSecond = WindowBounds(2000, 50, 900, 700)
        assertEquals(onSecond, WindowPlacement.place(onSecond, listOf(screen, second)))
        assertEquals(WindowBounds(0, 0, 1920, 1040), WindowPlacement.place(WindowBounds(-50, -20, 4000, 3000), listOf(screen)))
        assertEquals(WindowBounds(1120, 240, 800, 800), WindowPlacement.place(WindowBounds(1500, 240, 800, 800), listOf(screen)))
        assertEquals(WindowBounds(10, 10, 640, 480), WindowPlacement.place(WindowBounds(10, 10, 100, 50), listOf(screen)))
    }

    @Test
    fun `off-screen or missing bounds are centred on the primary screen`() {
        val expected = WindowBounds(192, 104, 1536, 832)
        assertEquals(expected, WindowPlacement.place(WindowBounds(5000, 5000, 800, 600), listOf(screen, second)))
        assertEquals(expected, WindowPlacement.place(null, listOf(screen, second)))
        assertEquals(expected, WindowPlacement.place(WindowBounds(0, 0, 0, 0), listOf(screen)))
        assertNull(WindowPlacement.place(WindowBounds(0, 0, 800, 600), emptyList()))
        val tiny = WindowBounds(0, 0, 500, 400)
        assertEquals(WindowBounds(0, 0, 500, 400), WindowPlacement.place(null, listOf(tiny)))
    }

    @Test
    fun `window state updates only the window fields of the session`() {
        val session = SessionState(
            windowBounds = WindowBounds(1, 2, 3, 4),
            windowMaximized = false,
            appearance = PersistedAppearance(mapOf("theme" to "dark")),
            tabs = emptyList(),
            activeTabIndex = SessionState.NO_ACTIVE_TAB,
            favorites = listOf("json"),
            recentFiles = emptyList(),
            dismissedSecurityNotices = listOf("notice")
        )
        val bounds = WindowBounds(10, 20, 800, 600)
        val updated = WindowPlacement.applyTo(session, WindowState(bounds, true))
        assertEquals(session.copy(windowBounds = bounds, windowMaximized = true), updated)
        assertEquals(WindowState(bounds, true), WindowPlacement.stateOf(updated))
        assertEquals(session.windowBounds, WindowPlacement.applyTo(session, WindowState(null, true)).windowBounds)
    }

    @Test
    fun `overflow entries list every tab and mark the active one`() {
        val entries = TabOverflow.entries(listOf("One", "Two", "Three"), listOf("A", "B", "C"), 1)
        assertEquals(listOf(0, 1, 2), entries.map { it.index })
        assertEquals(listOf("One", "Two", "Three"), entries.map { it.title })
        assertEquals(listOf(false, true, false), entries.map { it.active })
        assertEquals("Two", entries[1].toString())
        assertEquals(1, TabOverflow.visibleRows(0))
        assertEquals(5, TabOverflow.visibleRows(5))
        assertEquals(TabOverflow.MAX_VISIBLE_ROWS, TabOverflow.visibleRows(100))
    }

    @Test
    fun `drag past the threshold targets the tab under the pointer`() {
        assertFalse(TabDrag.started(3, 3))
        assertTrue(TabDrag.started(TabDrag.THRESHOLD, 0))
        val spans = listOf(TabSpan(0, 100), TabSpan(104, 200), TabSpan(204, 300))
        assertEquals(2, TabDrag.targetIndex(spans, 250, 0))
        assertEquals(0, TabDrag.targetIndex(spans, 10, 2))
        assertEquals(1, TabDrag.targetIndex(spans, 150, 1))
        assertEquals(0, TabDrag.targetIndex(spans, -40, 1))
        assertEquals(2, TabDrag.targetIndex(spans, 900, 0))
        assertEquals(0, TabDrag.targetIndex(spans, 102, 0))
        assertEquals(1, TabDrag.targetIndex(spans, 102, 2))
        assertEquals(TabDrag.NO_TARGET, TabDrag.targetIndex(emptyList(), 5, 0))
        assertEquals(TabDrag.NO_TARGET, TabDrag.targetIndex(spans, 5, 7))
    }

    @Test
    fun `menu layout covers the shortcut scheme with labelled items`() {
        val menus = MenuLayout.standard()
        val ids = MenuLayout.actionIds(menus)
        val required = listOf(
            ShortcutActions.NEW_TAB,
            ShortcutActions.CLOSE_TAB,
            ShortcutActions.NEXT_TAB,
            ShortcutActions.PREVIOUS_TAB,
            ShortcutActions.COMMAND_PALETTE,
            ShortcutActions.RUN,
            ShortcutActions.FIND,
            ShortcutActions.REPLACE,
            ShortcutActions.LOAD_FILE,
            ShortcutActions.SAVE_FILE,
            ShortcutActions.SETTINGS
        )
        assertTrue(ids.containsAll(required), "missing ${required - ids.toSet()}")
        menus.forEach { menu ->
            val own = menu.slots.mapNotNull(MenuLayout::actionIdOf)
            assertEquals(own.size, own.toSet().size, menu.labelKey)
        }
        menus.forEach { assertTrue(Messages.contains(Locale.ROOT, it.labelKey), it.labelKey) }
        val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)
        ids.forEach { assertNotEquals(it, MenuBarBuilder.labelFor(it, scheme), "unlabelled $it") }
        required.forEach { assertTrue(scheme.keyStroke(it) != null, "no shortcut for $it") }
    }

    @Test
    fun `present drops unavailable items and redundant separators`() {
        val slots = listOf(
            MenuSlot.Separator,
            MenuSlot.Item("a"),
            MenuSlot.Separator,
            MenuSlot.Item("gone"),
            MenuSlot.Separator,
            MenuSlot.Submenu("b"),
            MenuSlot.Separator
        )
        val shown = MenuLayout.present(slots) { it != "gone" }
        assertEquals(listOf(MenuSlot.Item("a"), MenuSlot.Separator, MenuSlot.Submenu("b")), shown)
        assertEquals(emptyList(), MenuLayout.present(slots) { false })
    }

    @Test
    fun `menu mnemonics come from the first letter or digit`() {
        assertEquals(java.awt.event.KeyEvent.VK_F, MenuBarBuilder.mnemonicFor("File"))
        assertEquals(java.awt.event.KeyEvent.VK_H, MenuBarBuilder.mnemonicFor("  Help"))
        assertNull(MenuBarBuilder.mnemonicFor("..."))
    }
}
