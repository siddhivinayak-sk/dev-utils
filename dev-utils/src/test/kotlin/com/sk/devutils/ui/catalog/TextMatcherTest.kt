package com.sk.devutils.ui.catalog

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.format.XmlFormatterTool
import com.sk.devutils.util.spi.UtilityOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextMatcherTest {

    private fun descriptor(
        name: String,
        summary: String = "",
        keywords: List<String> = emptyList(),
        category: UtilityCategory = UtilityCategory.INSPECTION
    ) = UtilityDescriptor(
        id = "sample",
        displayName = name,
        category = category,
        summary = summary,
        inputKind = InputKind.TEXT,
        options = emptyList(),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        keywords = keywords
    )

    private fun score(descriptor: UtilityDescriptor, query: String): Int = assertNotNull(TextMatcher.score(descriptor, query))

    @Test
    fun `tokenizes on whitespace and ignores case`() {
        assertEquals(listOf("decode", "token"), TextMatcher.tokens("  DeCode \t Token\n"))
        assertTrue(TextMatcher.tokens("   ").isEmpty())
    }

    @Test
    fun `an empty query matches everything with the same score`() {
        assertEquals(TextMatcher.EMPTY_QUERY_SCORE, TextMatcher.score(descriptor("Anything"), "  "))
    }

    @Test
    fun `name hits outrank keyword hits then category hits then summary hits`() {
        val byName = descriptor("Digest Tool")
        val byKeyword = descriptor("Other", keywords = listOf("digest"))
        val byCategory = descriptor("Another", category = UtilityCategory.SECURITY)
        val bySummary = descriptor("Plain", summary = "Computes a security digest")
        assertTrue(score(byName, "digest") > score(byKeyword, "digest"))
        assertTrue(score(byKeyword, "digest") > score(byCategory, "security"))
        assertTrue(score(byCategory, "security") > score(bySummary, "digest"))
        assertTrue(score(bySummary, "digest") > 0)
    }

    @Test
    fun `prefix and word starts outrank substrings within the same field`() {
        val prefix = descriptor("Hash Generator")
        val wordStart = descriptor("Fast Hash Tool")
        val substring = descriptor("Unhashed")
        assertTrue(score(prefix, "hash") > score(wordStart, "hash"))
        assertTrue(score(wordStart, "hash") > score(substring, "hash"))
    }

    @Test
    fun `every token must match somewhere`() {
        val tool = descriptor("JWT Builder", summary = "Build tokens", keywords = listOf("decode token"))
        assertNotNull(TextMatcher.score(tool, "decode token"))
        assertNotNull(TextMatcher.score(tool, "token jwt"))
        assertNull(TextMatcher.score(tool, "decode xml"))
        assertNull(TextMatcher.score(tool, "zzz"))
    }

    @Test
    fun `a phrase inside the name keeps its name rank across several tokens`() {
        val tool = descriptor("Base64 Encoder")
        assertTrue(score(tool, "base64 enc") > score(descriptor("Other", keywords = listOf("base64", "enc")), "base64 enc"))
        assertNotNull(TextMatcher.score(tool, "4 enc"))
    }

    @Test
    fun `ranking sorts by score and then by name and leaves an empty query untouched`() {
        val utilities = listOf(
            CatalogFakeUtility("c", "Zeta Hash", UtilityCategory.INSPECTION),
            CatalogFakeUtility("b", "Hash Beta", UtilityCategory.INSPECTION),
            CatalogFakeUtility("a", "Hash Alpha", UtilityCategory.INSPECTION),
            CatalogFakeUtility("d", "Unrelated", UtilityCategory.INSPECTION)
        )
        assertEquals(listOf("a", "b", "c"), TextMatcher.rank(utilities, "hash").map { it.descriptor.id })
        assertEquals(utilities, TextMatcher.rank(utilities, " "))
    }

    @Test
    fun `ranking preserves phrase matching and whitespace semantics`() {
        val utilities = listOf(
            CatalogFakeUtility("reverse", "Compare Text", UtilityCategory.INSPECTION),
            CatalogFakeUtility("phrase", "Text Compare", UtilityCategory.INSPECTION)
        )
        assertEquals(listOf("phrase", "reverse"), TextMatcher.rank(utilities, " Text Compare ").map { it.descriptor.id })
        assertEquals(listOf("reverse", "phrase"), TextMatcher.rank(utilities, " Text  Compare ").map { it.descriptor.id })
    }

    @Test
    fun `name scores and summary scores follow the same tiers`() {
        assertTrue(TextMatcher.nameScore("Open Settings", "open")!! > TextMatcher.nameScore("Reopen", "open")!!)
        assertTrue(TextMatcher.nameScore("Open", "open")!! > TextMatcher.summaryScore("Open", "open")!!)
        assertNull(TextMatcher.summaryScore("Open", "close"))
    }

    @Test
    fun `searches option labels and localized action names without indexing input defaults`() {
        val xml = XmlFormatterTool().descriptor
        assertNotNull(TextMatcher.score(xml, "xpath"))
        assertNotNull(TextMatcher.score(xml, "generate xsd"))
        val tool = descriptor("Example").copy(options = listOf(
            UtilityOption.TextField("field", "Input label", "private-default-value", false)
        ))
        assertNotNull(TextMatcher.score(tool, "input label"))
        assertNull(TextMatcher.score(tool, "private-default-value"))
        assertTrue(score(descriptor("XPath"), "xpath") > score(xml, "xpath"))
    }
}
