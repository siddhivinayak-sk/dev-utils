package com.sk.devutils.ui.shell

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.catalog.PaletteEntry
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.settings.ShortcutPlatform
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.event.KeyEvent
import java.time.Instant
import java.util.UUID
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomePanelTest {

    private class NamedUtility(id: String, name: String, listed: Boolean = true) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.ENCODING,
            summary = name,
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            listed = listed
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        override fun supportsStreaming(): Boolean = false
    }

    private val registry = UtilityRegistry(
        listOf(
            NamedUtility("alpha", "Alpha"),
            NamedUtility("beta", "Beta"),
            NamedUtility("gamma", "Gamma"),
            NamedUtility("crypto.hash-identifier", "Old Hash", listed = false),
            NamedUtility("hash-identifier", "Hash Identifier")
        )
    )

    private val scheme = KeyboardShortcutScheme(ShortcutPlatform.STANDARD)

    private fun summary(utilityId: String, key: String, used: Instant?): PresetSummary =
        PresetSummary(
            Preset(
                UUID.randomUUID(), utilityId, key, null, emptyMap(), emptyMap(), null, null, "UTF-8", false,
                Instant.EPOCH, Instant.EPOCH, used
            ),
            emptySet()
        )

    private fun content(
        favorites: List<String> = emptyList(),
        recents: List<String> = emptyList(),
        presets: List<PresetSummary> = emptyList()
    ) = WelcomeContent(registry, scheme, { favorites }, { recents }, { presets })

    @Test
    fun `recent utilities keep order, skip unknown ids, map hidden ids and cap at eight`() {
        val ids = listOf("gamma", "missing", "crypto.hash-identifier", "alpha", "hash-identifier", "beta")
        assertEquals(
            listOf("Gamma", "Hash Identifier", "Alpha", "Beta"),
            content(recents = ids).recentUtilities().map { it.displayName }
        )
        val many = UtilityRegistry((1..12).map { NamedUtility("u$it", "U$it") })
        val capped = WelcomeContent(many, scheme, { emptyList() }, { (1..12).map { "u$it" } }, { emptyList() })
        assertEquals(8, capped.recentUtilities().size)
    }

    @Test
    fun `favorites exclude hidden and unknown utilities`() {
        assertEquals(
            listOf("Beta", "Hash Identifier"),
            content(favorites = listOf("beta", "nope", "crypto.hash-identifier")).favorites().map { it.displayName }
        )
    }

    @Test
    fun `recent presets are ordered by last use, skip unused, and cap at eight`() {
        val presets = (1..10).map { summary("alpha", "k$it", Instant.ofEpochSecond(it.toLong())) } +
            summary("beta", "never", null) + summary("ghost", "orphan", Instant.ofEpochSecond(100))
        val recent = content(presets = presets).recentPresets()
        assertEquals((10 downTo 3).map { "Alpha > k$it" }, recent.map { it.displayName })
    }

    @Test
    fun `shortcuts list New Tab, Command Palette, Reopen Closed Tab and Help with platform keys`() {
        assertEquals(
            listOf("New Tab: Ctrl+T", "Command Palette: Ctrl+Shift+P", "Reopen Closed Tab: Ctrl+Shift+T", "Help for Current Utility: F1"),
            content().shortcuts().map { it.text }
        )
        val mac = WelcomeContent(registry, KeyboardShortcutScheme(ShortcutPlatform.MAC), { emptyList() }, { emptyList() }, { emptyList() })
        assertEquals("New Tab: Cmd+T", mac.shortcuts().first().text)
    }

    @Test
    fun `search finds utilities and presets, ignores blank queries, and hides non-matching`() {
        val preset = summary("beta", "uniquekey", Instant.EPOCH)
        val welcome = content(presets = listOf(preset))
        assertEquals(emptyList(), welcome.search("  "))
        assertEquals("Alpha", welcome.search("alpha").first().displayName)
        assertTrue(welcome.search("uniquekey").any { it is PaletteEntry.PresetEntry })
        assertEquals(emptyList(), welcome.search("zzzzqqqq"))
    }

    @Test
    fun `panel buttons open utilities and presets in one click`() = onEdt {
        val opened = ArrayList<String>()
        val preset = summary("beta", "k1", Instant.ofEpochSecond(5))
        val panel = WelcomePanel(
            content(favorites = listOf("alpha"), recents = listOf("gamma", "beta"), presets = listOf(preset)),
            { opened.add("u:" + it.descriptor.id) },
            { opened.add("p:" + it.key) },
            { opened.add("shortcuts") }
        )
        assertEquals(listOf("Alpha"), panel.favoriteButtons().map { it.text })
        assertEquals(listOf("Gamma", "Beta"), panel.recentUtilityButtons().map { it.text })
        assertEquals(listOf("Beta > k1"), panel.recentPresetButtons().map { it.text })
        panel.favoriteButtons().single().doClick()
        panel.recentUtilityButtons().last().doClick()
        panel.recentPresetButtons().single().doClick()
        panel.shortcutsButton.doClick()
        assertEquals(listOf("u:alpha", "u:beta", "p:k1", "shortcuts"), opened)
        assertEquals(4, panel.shortcutTexts().size)
        panel.favoriteButtons().plus(panel.recentUtilityButtons()).forEach {
            assertEquals(it.text, it.accessibleContext.accessibleName)
        }
    }

    @Test
    fun `empty sections show a hint instead of buttons`() = onEdt {
        val panel = WelcomePanel(content(), {}, {}, {})
        assertTrue(panel.favoriteButtons().isEmpty())
        assertTrue(panel.recentUtilityButtons().isEmpty())
        assertTrue(panel.recentPresetButtons().isEmpty())
        assertEquals(
            listOf("Favorites", "Recent utilities", "Recent presets", "Shortcuts"),
            panel.sectionTitles()
        )
    }

    @Test
    fun `search field filters, arrows move the selection, and Enter opens the chosen result`() = onEdt {
        val opened = ArrayList<String>()
        val panel = WelcomePanel(content(), { opened.add(it.descriptor.id) }, {}, {})
        assertFalse(panel.openSelected())
        panel.setQuery("a")
        val found = panel.results()
        assertTrue(found.size >= 2)
        assertEquals(found.first(), panel.selectedResult())
        press(panel, KeyEvent.VK_DOWN)
        assertEquals(found[1], panel.selectedResult())
        press(panel, KeyEvent.VK_UP)
        press(panel, KeyEvent.VK_UP)
        assertEquals(found.first(), panel.selectedResult())
        press(panel, KeyEvent.VK_DOWN)
        press(panel, KeyEvent.VK_ENTER)
        assertEquals(listOf((found[1] as PaletteEntry.UtilityEntry).id), opened)
        panel.setQuery("")
        assertTrue(panel.results().isEmpty())
    }

    @Test
    fun `welcome card shows with no tabs and is replaced when a tab opens and returns on last close`() {
        StoreTestDatabase.withSession(StoreTestDatabase.newLocation()) { service ->
            UtilityExecutor(workerCount = 1).use { executor ->
                onEdt {
                    val manager = TabManager(service, autoPersist = false)
                    val welcome = JPanel()
                    val bar = TabBar(manager, { tab -> UtilityTabView(tab, executor) }, {}, { manager.close(it) }, welcome = welcome)
                    assertTrue(bar.welcomeVisible)
                    assertTrue(welcome.isVisible)
                    assertFalse(bar.tabbedPane.isVisible)
                    val tab = manager.open(registry.get("alpha"))
                    assertFalse(bar.welcomeVisible)
                    assertFalse(welcome.isVisible)
                    assertTrue(bar.tabbedPane.isVisible)
                    manager.close(tab)
                    assertTrue(bar.welcomeVisible)
                    assertTrue(welcome.isVisible)
                    manager.open(registry.get("beta"))
                    manager.reopenLast()
                    assertFalse(bar.welcomeVisible)
                    manager.closeAll()
                    assertTrue(welcome.isVisible)
                    bar.close()
                }
            }
        }
    }

    private fun press(panel: WelcomePanel, keyCode: Int) {
        val field = panel.searchField
        val name = field.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(keyCode, 0))
        field.actionMap.get(name).actionPerformed(null)
    }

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
