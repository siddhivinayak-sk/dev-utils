package com.sk.devutils.ui.catalog

import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSummary
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PaletteSearchTest {

    private val runs = mutableListOf<String>()
    private val actions = listOf(
        PaletteAction("settings", "Open Settings", "Ctrl+Comma") { runs += "settings" },
        PaletteAction("json-export", "Export Session as JSON") { runs += "json-export" },
        PaletteAction("close-tab", "Close Tab", "Ctrl+W") { runs += "close-tab" }
    )
    private var favorites = listOf<String>()
    private val search = PaletteSearch(CatalogSamples.registry(), PaletteActionSource.of(actions)) { favorites }

    private fun ids(query: String) = search.search(query).map { it.id }

    @Test
    fun `filters utilities and actions by case-insensitive name`() {
        assertEquals(listOf("json", "json-yaml", "json-export"), ids("JsOn"))
        assertEquals(listOf("close-tab"), ids("  close TAB "))
        assertEquals(emptyList(), ids("no such entry"))
    }

    @Test
    fun `prefix matches rank above contains matches`() {
        assertEquals(listOf("aes", "json-export", "base64", "json", "json-yaml", "close-tab", "jwt", "url"), ids("a"))
        assertEquals(listOf("close-tab", "aes", "base64", "jwt", "url", "json-yaml"), ids("C"))
    }

    @Test
    fun `favorites come first within the same match tier`() {
        favorites = listOf("aes", "url")
        val all = ids("")
        assertEquals(listOf("url", "aes"), all.take(2))
        assertEquals(listOf("base64", "json", "json-yaml", "jwt"), all.drop(2).take(4))
        assertEquals(listOf("settings", "json-export", "close-tab"), all.takeLast(3))
        assertEquals(listOf("url", "base64"), ids("encoder"))
        favorites = listOf("json-yaml")
        assertEquals(listOf("json", "json-yaml", "json-export"), ids("json"))
        val entry = search.search("yaml").single() as PaletteEntry.UtilityEntry
        assertTrue(entry.favorite)
    }

    @Test
    fun `presets are listed as utility and key and rank after utilities with the same match`() {
        val presets = listOf(
            summary("json", "Pretty"),
            summary("legacy-json", "Old"),
            summary("aes", "JSON payload key", description = "for the gateway"),
            summary("missing", "Orphan")
        )
        val withPresets = PaletteSearch(
            CatalogSamples.registry(),
            PaletteActionSource.of(actions),
            PalettePresets({ presets }) { id -> if (id == "legacy-json") "json" else id }
        ) { favorites }
        val labels = withPresets.search("").filterIsInstance<PaletteEntry.PresetEntry>().map { it.displayName }
        assertEquals(listOf("AES Cipher > JSON payload key", "JSON Formatter > Old", "JSON Formatter > Pretty"), labels)

        val json = withPresets.search("json")
        assertEquals(
            listOf(
                "JSON Formatter",
                "AES Cipher > JSON payload key",
                "JSON Formatter > Old",
                "JSON Formatter > Pretty",
                "YAML to JSON",
                "Export Session as JSON"
            ),
            json.map { it.displayName }
        )
        val pretty = withPresets.search("PRETTY").single() as PaletteEntry.PresetEntry
        assertEquals(CatalogSamples.json, pretty.utility)
        assertEquals("Pretty", pretty.summary.preset.key)
        assertEquals(listOf("AES Cipher > JSON payload key"), withPresets.search("gateway").map { it.displayName })
        val old = withPresets.search("old").single() as PaletteEntry.PresetEntry
        assertEquals(CatalogSamples.json, old.utility)
        assertTrue(withPresets.search("orphan").isEmpty())
    }

    private fun summary(utilityId: String, key: String, description: String? = null): PresetSummary {
        val at = Instant.parse("2026-01-02T03:04:05Z")
        val preset = Preset(
            UUID.randomUUID(), utilityId, key, description, emptyMap(), emptyMap(), null, null, "UTF-8", false, at, at, null
        )
        return PresetSummary(preset, emptySet())
    }

    @Test
    fun `limit truncates results and selected actions run`() {
        assertEquals(2, search.search("", limit = 2).size)
        assertFailsWith<IllegalArgumentException> { search.search("", limit = -1) }
        val entry = search.search("settings").single() as PaletteEntry.ActionEntry
        assertEquals("Ctrl+Comma", entry.action.shortcutText)
        entry.action.run()
        assertEquals(listOf("settings"), runs)
    }
}
