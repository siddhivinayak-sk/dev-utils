package com.sk.devutils.ui.help

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.ui.catalog.CatalogFakeUtility
import com.sk.devutils.ui.catalog.CatalogSamples
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.UtilityCategory
import java.awt.event.ActionEvent
import java.net.URI
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.text.html.CSS
import javax.swing.text.html.HTMLEditorKit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HelpPanelTest {

    private val pages = mapOf(
        "docs/getting-started.md" to "# Getting Started\n\n## Tabs\nTabs hold utilities.\n",
        "docs/utilities/base64.md" to "# Base64\n\n## Options\n### Mode\nChoose encode or decode.\n### Variant\nPick the alphabet.\n" +
            "\n## Related utilities\n- [URL](devutils:open/url)\n",
        "docs/utilities/url.md" to "# URL\n\n## What it does\nEncodes URLs.\n"
    )

    private val opened = mutableListOf<String>()
    private val examples = mutableListOf<Pair<String, String>>()
    private val browsed = mutableListOf<URI>()
    private var closed = 0
    private var allowBrowse = true

    private fun panel(): HelpPanel {
        val catalog = HelpCatalog(CatalogSamples.registry()) { pages[it] }
        val actions = HelpActions(
            openUtility = { opened += it },
            loadExample = { utility, example -> examples += utility to example },
            browse = { browsed += it },
            confirmBrowse = { _, _ -> allowBrowse }
        )
        return HelpPanel(catalog, actions) { closed++ }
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

    private fun find(root: JComponent, name: String): JComponent? {
        if (root.name == name) return root
        return root.components.filterIsInstance<JComponent>().firstNotNullOfOrNull { find(it, name) }
    }

    @Test
    fun rendersMarkdownWithHeadingAnchors() = onEdt {
        val panel = panel()
        panel.show("base64")
        assertEquals("base64", panel.currentPageId)
        assertTrue(panel.html.contains("Choose encode or decode."))
        assertTrue(panel.html.contains("name=\"mode\"", ignoreCase = true), panel.html)
        assertTrue(panel.html.contains("name=\"variant\"", ignoreCase = true))
    }

    @Test
    fun backAndForwardWalkTheHistory() = onEdt {
        val panel = panel()
        panel.show("base64")
        panel.show("url")
        panel.showGettingStarted()
        assertFalse(panel.canGoForward)
        assertTrue(panel.back())
        assertEquals("url", panel.currentPageId)
        assertTrue(panel.back())
        assertEquals("base64", panel.currentPageId)
        assertFalse(panel.back())
        assertTrue(panel.forward())
        assertEquals("url", panel.currentPageId)
        panel.show("base64")
        assertFalse(panel.canGoForward)
        val back = find(panel, HelpPanel.BACK_NAME) as JButton
        assertTrue(back.isEnabled)
        back.doClick()
        assertEquals("url", panel.currentPageId)
    }

    @Test
    fun devUtilsLinksCallTheInjectedActions() = onEdt {
        val panel = panel()
        panel.show("base64")
        panel.handleLink("devutils:open/url")
        panel.handleLink("devutils:example/encode-text")
        panel.handleLink("devutils:example/url/decode-component")
        assertEquals(listOf("url"), opened)
        assertEquals(listOf("base64" to "encode-text", "url" to "decode-component"), examples)
        panel.handleLink("devutils:option/variant")
        assertEquals("variant", panel.currentAnchor)
        assertEquals("base64", panel.currentPageId)
    }

    @Test
    fun exampleLinksOnTheGettingStartedPageDoNothing() = onEdt {
        val panel = panel()
        panel.showGettingStarted()
        panel.handleLink("devutils:example/encode-text")
        assertTrue(examples.isEmpty())
    }

    @Test
    fun internalLinksNavigateAndExternalLinksNeedConfirmation() = onEdt {
        val panel = panel()
        panel.show("base64")
        panel.handleLink("utility:url")
        assertEquals("url", panel.currentPageId)
        panel.handleLink("getting-started.md")
        assertEquals("getting-started", panel.currentPageId)
        allowBrowse = false
        panel.handleLink("https://example.com/docs")
        assertTrue(browsed.isEmpty())
        allowBrowse = true
        panel.handleLink("https://example.com/docs")
        panel.handleLink("file:///etc/passwd")
        panel.handleLink("javascript:alert(1)")
        assertEquals(listOf(URI("https://example.com/docs")), browsed)
    }

    @Test
    fun searchListsHitsAndOpeningOneShowsItsSection() = onEdt {
        val panel = panel()
        panel.show("url")
        panel.search("alphabet")
        val hit = panel.hits.single()
        assertEquals("base64", hit.pageId)
        assertEquals("variant", hit.anchor)
        panel.openHit(hit)
        assertEquals("base64", panel.currentPageId)
        assertEquals("variant", panel.currentAnchor)
        assertEquals("", panel.query)
        assertTrue(panel.hits.isEmpty())
        assertTrue(panel.canGoBack)
    }

    @Test
    fun closeButtonAndEscapeCloseThePanel() = onEdt {
        val panel = panel()
        panel.show("url")
        (find(panel, HelpPanel.CLOSE_NAME) as JButton).doClick()
        assertEquals(1, closed)
        val key = panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(javax.swing.KeyStroke.getKeyStroke("ESCAPE"))
        assertNotNull(key)
        panel.actionMap.get(key).actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, null))
        assertEquals(2, closed)
    }

    @Test
    fun controlsHaveAccessibleNames() = onEdt {
        val panel = panel()
        listOf(HelpPanel.BACK_NAME, HelpPanel.FORWARD_NAME, HelpPanel.CLOSE_NAME, HelpPanel.SEARCH_NAME, HelpPanel.CONTENT_NAME)
            .forEach { name ->
                val component = assertNotNull(find(panel, name), name)
                assertTrue(component.accessibleContext.accessibleName.orEmpty().isNotBlank(), name)
            }
    }

    @Test
    fun anchorRelativeAndBlockedLinksNavigateWithoutActions() = onEdt {
        val panel = panel()
        panel.show("base64")
        panel.handleLink("#variant")
        assertEquals("base64", panel.currentPageId)
        assertEquals("variant", panel.currentAnchor)
        panel.handleLink("../utilities/url.md#what-it-does")
        assertEquals("url", panel.currentPageId)
        assertEquals("what-it-does", panel.currentAnchor)
        panel.handleLink("ftp://example.com/file")
        panel.handleLink("devutils:unknown/thing")
        panel.handleLink("")
        assertEquals("url", panel.currentPageId)
        assertTrue(opened.isEmpty() && examples.isEmpty() && browsed.isEmpty())
    }

    @Test
    fun backAndForwardWalkThroughLinkNavigation() = onEdt {
        val panel = panel()
        panel.show("base64")
        panel.handleLink("devutils:option/variant")
        panel.handleLink("utility:url")
        panel.handleLink("getting-started.md")
        assertEquals("getting-started", panel.currentPageId)
        assertTrue(panel.back())
        assertEquals("url", panel.currentPageId)
        assertTrue(panel.back())
        assertEquals("base64", panel.currentPageId)
        assertEquals("variant", panel.currentAnchor)
        assertTrue(panel.back())
        assertEquals(null, panel.currentAnchor)
        assertTrue(panel.forward())
        assertEquals("variant", panel.currentAnchor)
        assertTrue(panel.forward())
        assertEquals("url", panel.currentPageId)
    }

    @Test
    fun optionLinksOnARealPageScrollToTheHeadingOfEveryOption() = onEdt {
        val operations = OperationRegistry.createDefault()
        val engine = ExecutionEngine(operations, 1)
        try {
            val registry = UtilityCatalogAssembly(operations, engine).assemble()
            val panel = HelpPanel(HelpCatalog(registry))
            val options = registry.find("xml-format")!!.descriptor.options
            assertTrue(options.isNotEmpty())
            panel.show("xml-format")
            options.forEach { option ->
                panel.handleLink(HelpLink.option(option.key))
                val anchor = HelpAnchors.slug(option.label)
                assertEquals("xml-format", panel.currentPageId)
                assertEquals(anchor, panel.currentAnchor, option.key)
                assertTrue(panel.html.contains("name=\"$anchor\"", ignoreCase = true), option.key)
            }
            panel.show("xml-format")
            panel.showOption("xml-format", options.first().key)
            assertEquals(HelpAnchors.slug(options.first().label), panel.currentAnchor)
            assertTrue(panel.canGoBack)
        } finally {
            engine.close()
        }
    }

    @Test
    fun renderingAPageLeavesTheSharedHtmlStyleSheetUntouched() = onEdt {
        val shared = HTMLEditorKit().styleSheet
        val panel = panel()
        panel.show("base64")
        panel.show("url")
        assertSame(shared, HTMLEditorKit().styleSheet)
        assertNull(shared.getRule("body").getAttribute(CSS.Attribute.BACKGROUND_COLOR))
        assertTrue(panel.html.contains("Encodes URLs."))
    }

    @Test
    fun hiddenIdsOpenTheReplacementPage() = onEdt {
        val registry = UtilityRegistry(
            listOf(CatalogFakeUtility("hash-identifier", "Hash Identifier", UtilityCategory.SECURITY), HiddenFakeUtility("crypto.hash-identifier"))
        )
        val panel = HelpPanel(HelpCatalog(registry) { "# Hash Identifier\n\n## What it does\nIdentifies hashes.\n" })
        panel.show("crypto.hash-identifier")
        assertEquals("hash-identifier", panel.currentPageId)
        assertTrue(panel.html.contains("Identifies hashes."))
    }
}
