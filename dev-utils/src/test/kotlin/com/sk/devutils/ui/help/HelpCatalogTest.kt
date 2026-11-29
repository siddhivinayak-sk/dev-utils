package com.sk.devutils.ui.help

import com.sk.devutils.ui.catalog.CatalogFakeUtility
import com.sk.devutils.ui.catalog.CatalogSamples
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class HiddenFakeUtility(id: String) : Utility by CatalogFakeUtility(id, "Hidden", UtilityCategory.ENCODING) {
    override val descriptor = CatalogFakeUtility(id, "Hidden", UtilityCategory.ENCODING).descriptor.copy(listed = false)
}

internal class OptionFakeUtility(id: String) : Utility by CatalogFakeUtility(id, "Optioned", UtilityCategory.ENCODING) {
    override val descriptor = CatalogFakeUtility(id, "Optioned", UtilityCategory.ENCODING).descriptor.copy(
        options = listOf(UtilityOption.Choice("mode", "Output Mode", listOf("A", "B"), "A"))
    )
}

class HelpCatalogTest {

    private val template = listOf(
        "What it does", "When to use it", "How to use it", "Inputs", "Options", "Output",
        "Using the output", "Examples", "Limits and errors", "Related utilities"
    )

    @Test
    fun bundledPagesLoadAndFollowTheTemplateHeadings() {
        val catalog = HelpCatalog(UtilityRegistry(listOf(Base64Tool())))
        val page = catalog.page("base64")
        assertTrue(page.available)
        assertEquals("Base64 Encoder/Decoder", page.title)
        assertEquals(template, page.headings(2))
        assertTrue(catalog.gettingStarted().available)
        assertEquals("Getting Started", catalog.gettingStarted().title)
    }

    @Test
    fun missingPageFallsBackToAPlaceholderAndLoadsOnce() {
        var loads = 0
        val catalog = HelpCatalog(CatalogSamples.registry()) { loads++; null }
        val page = catalog.page("url")
        assertFalse(page.available)
        assertEquals("URL Encoder", page.title)
        assertTrue(page.markdown.contains("No help page is available"))
        catalog.page("url")
        assertEquals(1, loads)
    }

    @Test
    fun hiddenIdsResolveToTheReplacementPage() {
        val registry = UtilityRegistry(
            listOf(CatalogFakeUtility("hash-identifier", "Hash Identifier", UtilityCategory.SECURITY), HiddenFakeUtility("crypto.hash-identifier"))
        )
        val catalog = HelpCatalog(registry) { "# Hash Identifier\n\n## What it does\nIdentifies hashes.\n" }
        assertEquals("hash-identifier", catalog.pageIdFor("crypto.hash-identifier"))
        assertEquals("hash-identifier", catalog.page("crypto.hash-identifier").id)
        assertEquals("unknown", catalog.pageIdFor("unknown"))
    }

    @Test
    fun searchRanksTitleThenHeadingThenBodyAndNeedsEveryWord() {
        val pages = mapOf(
            "docs/utilities/base64.md" to "# Base64\n\n## What it does\nEncodes bytes as text.\n\n## Examples\nA checksum example.\n",
            "docs/utilities/url.md" to "# URL\n\n## Checksum handling\nNothing here.\n",
            "docs/utilities/json.md" to "# Checksum Formatter\n\nFormats.\n",
            "docs/getting-started.md" to "# Getting Started\n\n## Tabs\nEach tab keeps its own checksum settings.\n"
        )
        val catalog = HelpCatalog(CatalogSamples.registry()) { pages[it] }
        val hits = catalog.search("Checksum")
        assertEquals(4, hits.size)
        assertEquals(listOf("json", "url", "getting-started", "base64"), hits.map { it.pageId })
        assertEquals(listOf(100, 50, 10, 10), hits.map { it.score })
        assertEquals("checksum-handling", hits[1].anchor)
        assertNull(hits[0].anchor)
        assertEquals(emptyList(), catalog.search("   "))
        assertEquals(emptyList(), catalog.search("checksum zebra"))
        assertEquals(listOf("base64"), catalog.search("encodes TEXT").map { it.pageId })
    }

    @Test
    fun optionAnchorsFollowTheUiLabel() {
        val catalog = HelpCatalog(UtilityRegistry(listOf(OptionFakeUtility("opt")))) { null }
        assertEquals("Output Mode", catalog.optionLabel("opt", "mode"))
        assertEquals("output-mode", catalog.optionAnchor("opt", "mode"))
        assertEquals("other", catalog.optionAnchor("opt", "other"))
    }
}
