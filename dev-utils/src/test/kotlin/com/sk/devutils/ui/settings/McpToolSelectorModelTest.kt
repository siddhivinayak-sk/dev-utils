package com.sk.devutils.ui.settings

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.mcp.McpTool
import com.sk.cryptoutils.mcp.McpToolAnnotations
import com.sk.devutils.util.spi.UtilityCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.node.JsonNodeFactory

class McpToolSelectorModelTest {

    private fun tool(
        name: String,
        enabled: Boolean = true,
        defaultEnabled: Boolean = true,
        destructive: Boolean = false,
        openWorld: Boolean = false,
        path: Boolean = false
    ): McpTool {
        val schema = JsonNodeFactory.instance.objectNode()
        val properties = schema.putObject("properties")
        if (path) properties.putObject("inputPath")
        return McpTool(
            name, "Description of $name", OperationCategory.HASH, null, schema, enabled,
            McpToolAnnotations(name, !destructive, destructive, true, openWorld), defaultEnabled
        )
    }

    private val categories = mapOf(
        "pdf_a" to UtilityCategory.PDF,
        "pdf_b" to UtilityCategory.PDF,
        "notes_add" to UtilityCategory.TEXT,
        "notes_list" to UtilityCategory.TEXT,
        "http_request" to UtilityCategory.NETWORK
    )

    private val entries = McpToolSelectorModel.entries(
        listOf(
            tool("hash"),
            tool("pdf_a", enabled = false, path = true),
            tool("pdf_b", destructive = true, defaultEnabled = false),
            tool("notes_add"),
            tool("notes_list", enabled = false),
            tool("http_request", openWorld = true, enabled = false)
        )
    ) { categories[it] }

    private fun label(key: String) = key

    @Test
    fun `entries carry category, warnings and file access`() {
        val byName = entries.associateBy { it.name }
        assertEquals(McpToolSelectorModel.CORE_CATEGORY, byName.getValue("hash").categoryKey)
        assertTrue(byName.getValue("pdf_a").fileAccess)
        assertEquals(listOf(McpToolWarning.FILE), byName.getValue("pdf_a").warnings)
        assertEquals(
            listOf(McpToolWarning.DESTRUCTIVE, McpToolWarning.DEFAULT_DISABLED),
            byName.getValue("pdf_b").warnings
        )
        assertEquals(listOf(McpToolWarning.NETWORK), byName.getValue("http_request").warnings)
        assertTrue(byName.getValue("hash").warnings.isEmpty())
    }

    @Test
    fun `groups are sorted with core last and carry action groups`() {
        val groups = McpToolSelectorModel.groups(entries, "", ::label)
        assertEquals(listOf("NETWORK", "PDF", "TEXT", "CORE"), groups.map { it.key })
        val text = groups.first { it.key == "TEXT" }
        assertEquals(listOf("notes"), text.actionGroups.map { it.id })
        assertEquals(McpGroupState.SOME, text.state)
        assertEquals(McpGroupState.SOME, text.actionGroups.single().state)
        assertEquals(McpGroupState.NONE, groups.first { it.key == "NETWORK" }.state)
        assertEquals(McpGroupState.ALL, groups.first { it.key == "CORE" }.state)
    }

    @Test
    fun `search matches name, description and category label`() {
        assertEquals(listOf("pdf_a", "pdf_b"), flat("pdf"))
        assertEquals(listOf("hash"), flat("description of hash"))
        assertEquals(listOf("notes_add", "notes_list"), flat("notes"))
        assertTrue(flat("zzz").isEmpty())
        assertEquals(6, flat("  ").size)
    }

    private fun flat(query: String): List<String> =
        McpToolSelectorModel.groups(entries, query, ::label).flatMap { it.entries }.map { it.name }.sorted()

    @Test
    fun `counts and token estimate cover only enabled tools`() {
        assertEquals(3, McpToolSelectorModel.enabledCount(entries))
        val all = entries.map { it.copy(enabled = true) }
        assertTrue(McpToolSelectorModel.tokenEstimate(all) > McpToolSelectorModel.tokenEstimate(entries))
        assertEquals(0, McpToolSelectorModel.tokenEstimate(entries.map { it.copy(enabled = false) }))
    }

    @Test
    fun `toggle targets skip tools already in the requested state`() {
        assertEquals(
            mapOf("pdf_a" to true, "notes_list" to true, "http_request" to true),
            McpToolSelectorModel.toggleTargets(entries, true).filterKeys { it !in setOf("pdf_b") }
        )
        assertEquals(setOf("hash", "pdf_b", "notes_add"), McpToolSelectorModel.toggleTargets(entries, false).keys)
    }

    @Test
    fun `warnings are collected only when enabling tools that are off`() {
        val warnings = McpToolSelectorModel.confirmWarnings(entries, true)
        assertEquals(
            setOf(McpToolWarning.FILE, McpToolWarning.NETWORK),
            warnings.toSet()
        )
        assertTrue(McpToolSelectorModel.confirmWarnings(entries, false).isEmpty())
    }

    @Test
    fun `host and directory input normalization`() {
        assertEquals("*.example.com", McpToolSelectorModel.normalizeHost(" *.example.com "))
        assertNull(McpToolSelectorModel.normalizeHost("https://example.com"))
        assertNull(McpToolSelectorModel.normalizeHost("example.com/path"))
        assertNull(McpToolSelectorModel.normalizeHost("a b"))
        assertNull(McpToolSelectorModel.normalizeHost(" "))
        assertEquals("C:\\data", McpToolSelectorModel.normalizeDirectory(" C:\\data "))
        assertNull(McpToolSelectorModel.normalizeDirectory(" "))
    }

    @Test
    fun `result size conversion rounds up and flags large values`() {
        assertEquals(1, McpToolSelectorModel.resultMebibytes(1_048_576L))
        assertEquals(2, McpToolSelectorModel.resultMebibytes(1_048_577L))
        assertEquals(1_048_576L, McpToolSelectorModel.resultBytes(1))
        assertFalse(McpToolSelectorModel.resultSizeLarge(10L * 1024 * 1024))
        assertTrue(McpToolSelectorModel.resultSizeLarge(51L * 1024 * 1024))
    }

    @Test
    fun `action groups are recognised by prefix`() {
        assertEquals("http_capture", McpToolSelectorModel.actionGroupOf("http_capture_start"))
        assertEquals("notes", McpToolSelectorModel.actionGroupOf("notes_add"))
        assertNull(McpToolSelectorModel.actionGroupOf("notesy"))
        assertNull(McpToolSelectorModel.actionGroupOf("hash"))
    }
}
