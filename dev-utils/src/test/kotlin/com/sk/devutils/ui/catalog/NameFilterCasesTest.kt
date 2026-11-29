package com.sk.devutils.ui.catalog

import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.UtilityCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class NameFilterCasesTest {

    private var favorites = listOf<String>()
    private val catalog = CatalogFilterModel(registry())
    private val palette = PaletteSearch(registry(), PaletteActionSource.of(actions())) { favorites }

    @ParameterizedTest(name = "{0}")
    @MethodSource("catalogCases")
    fun catalogFilterMatchesNamesCaseInsensitively(case: FilterCase) {
        val groups = catalog.groups(case.query, emptyList())
        assertEquals(case.expected, groups.flatMap { group -> group.utilities.map { it.descriptor.id } })
        assertEquals(case.expected.size, catalog.matchCount(case.query))
        if (case.query.isNotBlank()) assertTrue(groups.all { it.utilities.isNotEmpty() })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paletteCases")
    fun paletteRanksPrefixMatchesBeforeContainsMatches(case: FilterCase) {
        assertEquals(case.expected, palette.search(case.query).map { it.id })
    }

    @Test
    fun `catalog drops a favorites group whose favorites do not match`() {
        val groups = catalog.groups("base", listOf("aes", "json"))
        assertEquals(listOf(CatalogGroupKey.Category(UtilityCategory.ENCODING)), groups.map { it.key })
        assertEquals(emptyList(), catalog.groups("zzz", listOf("aes")))
    }

    @Test
    fun `favorites lead their tier but never outrank a prefix match`() {
        favorites = listOf("unicode-fr", "missing")
        val expected = listOf(
            "json-export", "base64", "url", "unicode-fr", "aes", "json", "jwt", "settings", "close-tab", "json-yaml", "cyr"
        )
        assertEquals(expected, palette.search("E").map { it.id })
        val flags = palette.search("e").filterIsInstance<PaletteEntry.UtilityEntry>().associate { it.id to it.favorite }
        assertEquals(listOf("unicode-fr"), flags.filterValues { it }.keys.toList())
    }

    @Test
    fun `palette returns only actions when no utility name matches`() {
        val entries = palette.search(" SETT ")
        assertTrue(entries.all { it is PaletteEntry.ActionEntry })
        assertEquals(listOf("settings"), entries.map { it.id })
    }

    data class FilterCase(val label: String, val query: String, val expected: List<String>) {
        override fun toString(): String = label
    }

    companion object {
        private val unicodeFr = CatalogFakeUtility("unicode-fr", "Éncodeur Ünicode", UtilityCategory.ENCODING)
        private val cyrillic = CatalogFakeUtility("cyr", "Кодировщик", UtilityCategory.CONVERSION)

        private fun registry(): UtilityRegistry = UtilityRegistry(
            listOf(
                CatalogSamples.base64, CatalogSamples.url, unicodeFr, CatalogSamples.json,
                CatalogSamples.jsonYaml, cyrillic, CatalogSamples.jwt, CatalogSamples.aes
            )
        )

        private fun actions(): List<PaletteAction> = listOf(
            PaletteAction("settings", "Open Settings") {},
            PaletteAction("json-export", "Export Session as JSON") {},
            PaletteAction("close-tab", "Close Tab") {}
        )

        @JvmStatic
        fun catalogCases(): List<FilterCase> = listOf(
            FilterCase("upper case", "ENCODER", listOf("base64", "url")),
            FilterCase("trailing space", "encoder ", listOf("base64", "url")),
            FilterCase("tab and newline padding", "\tbase64\n", listOf("base64")),
            FilterCase("mixed case", "jSoN", listOf("json", "json-yaml")),
            FilterCase("full name", "Json Formatter", listOf("json")),
            FilterCase("inner words", "to j", listOf("json-yaml", "jwt")),
            FilterCase("partial words", "64 enc", listOf("base64")),
            FilterCase("accented upper case", "ÉNCODEUR", listOf("unicode-fr")),
            FilterCase("umlaut", "ünicode", listOf("unicode-fr")),
            FilterCase("cyrillic upper case", "КОДИР", listOf("cyr")),
            FilterCase("cyrillic suffix", "щик", listOf("cyr")),
            FilterCase("single letter", "e", listOf("base64", "url", "unicode-fr", "json", "json-yaml", "cyr", "jwt", "aes")),
            FilterCase("blank", "   ", listOf("base64", "url", "unicode-fr", "json", "json-yaml", "cyr", "jwt", "aes")),
            FilterCase("no match", "zzz", emptyList()),
            FilterCase("near miss", "encoder!", emptyList())
        )

        @JvmStatic
        fun paletteCases(): List<FilterCase> = listOf(
            FilterCase("action prefix", "OPEN", listOf("settings")),
            FilterCase("padded action name", "  close tab  ", listOf("close-tab")),
            FilterCase("action contains", "session", listOf("json-export")),
            FilterCase("utility prefix first", "json", listOf("json", "json-yaml", "json-export")),
            FilterCase("accented prefix", "éN", listOf("unicode-fr")),
            FilterCase("cyrillic full name", "КОДИРОВЩИК", listOf("cyr")),
            FilterCase(
                "single letter",
                "e",
                listOf("json-export", "base64", "url", "aes", "json", "jwt", "unicode-fr", "settings", "close-tab", "json-yaml", "cyr")
            ),
            FilterCase("no match", "nothing here", emptyList())
        )
    }
}
