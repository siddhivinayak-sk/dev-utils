package com.sk.devutils.ui.settings

import com.sk.cryptoutils.mcp.McpTool
import com.sk.devutils.mcp.UtilityMcpToolSchema
import com.sk.devutils.util.spi.UtilityCategory
import java.util.Locale

enum class McpToolWarning(val key: String) {
    DESTRUCTIVE("destructive"),
    NETWORK("network"),
    FILE("file"),
    DEFAULT_DISABLED("defaultDisabled")
}

enum class McpGroupState { ALL, NONE, SOME }

data class McpToolEntry(
    val name: String,
    val title: String,
    val description: String,
    val categoryKey: String,
    val actionGroup: String?,
    val enabled: Boolean,
    val defaultEnabled: Boolean,
    val readOnly: Boolean,
    val destructive: Boolean,
    val network: Boolean,
    val fileAccess: Boolean,
    val schemaChars: Int
) {
    val warnings: List<McpToolWarning>
        get() = buildList {
            if (destructive) add(McpToolWarning.DESTRUCTIVE)
            if (network) add(McpToolWarning.NETWORK)
            if (fileAccess) add(McpToolWarning.FILE)
            if (!defaultEnabled) add(McpToolWarning.DEFAULT_DISABLED)
        }

    val needsEnableWarning: Boolean get() = warnings.isNotEmpty()
}

data class McpActionGroup(val id: String, val entries: List<McpToolEntry>) {
    val state: McpGroupState get() = groupState(entries)
}

data class McpCategoryGroup(
    val key: String,
    val entries: List<McpToolEntry>,
    val actionGroups: List<McpActionGroup>
) {
    val state: McpGroupState get() = groupState(entries)

    val enabledCount: Int get() = entries.count { it.enabled }

    val ungrouped: List<McpToolEntry> get() = entries.filter { it.actionGroup == null }
}

fun groupState(entries: List<McpToolEntry>): McpGroupState {
    val on = entries.count { it.enabled }
    return when {
        entries.isEmpty() || on == 0 -> McpGroupState.NONE
        on == entries.size -> McpGroupState.ALL
        else -> McpGroupState.SOME
    }
}

object McpToolSelectorModel {
    const val CORE_CATEGORY = "CORE"
    const val CHARS_PER_TOKEN = 4
    const val LARGE_RESULT_BYTES = 50L * 1024 * 1024
    const val MIB = 1024L * 1024
    private val ACTION_GROUP_PREFIXES = listOf("http_capture", "notes")

    fun entries(tools: List<McpTool>, categoryOf: (String) -> UtilityCategory?): List<McpToolEntry> =
        tools.map { tool ->
            val properties = tool.inputSchema.get("properties")
            val fileAccess = properties != null &&
                (properties.has(UtilityMcpToolSchema.INPUT_PATH) || properties.has(UtilityMcpToolSchema.OUTPUT_PATH))
            McpToolEntry(
                name = tool.name,
                title = tool.annotations.title.ifBlank { tool.name },
                description = tool.description,
                categoryKey = categoryOf(tool.name)?.name ?: CORE_CATEGORY,
                actionGroup = actionGroupOf(tool.name),
                enabled = tool.enabled,
                defaultEnabled = tool.defaultEnabled,
                readOnly = tool.annotations.readOnlyHint,
                destructive = tool.annotations.destructiveHint,
                network = tool.annotations.openWorldHint,
                fileAccess = fileAccess,
                schemaChars = tool.name.length + tool.description.length + tool.inputSchema.toString().length
            )
        }

    fun actionGroupOf(name: String): String? =
        ACTION_GROUP_PREFIXES.firstOrNull { name == it || name.startsWith(it + "_") }

    fun matches(entry: McpToolEntry, query: String, categoryLabel: String): Boolean {
        val tokens = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val haystack = listOf(entry.name, entry.title, entry.description, categoryLabel)
            .joinToString(" ").lowercase(Locale.ROOT)
        return tokens.all { haystack.contains(it) }
    }

    fun groups(
        entries: List<McpToolEntry>,
        query: String,
        categoryLabel: (String) -> String
    ): List<McpCategoryGroup> =
        entries
            .filter { matches(it, query, categoryLabel(it.categoryKey)) }
            .groupBy { it.categoryKey }
            .map { (key, members) ->
                val sorted = members.sortedBy { it.name }
                val actions = sorted.filter { it.actionGroup != null }
                    .groupBy { it.actionGroup!! }
                    .map { (id, items) -> McpActionGroup(id, items) }
                    .sortedBy { it.id }
                McpCategoryGroup(key, sorted, actions)
            }
            .sortedWith(compareBy({ it.key == CORE_CATEGORY }, { categoryLabel(it.key).lowercase(Locale.ROOT) }))

    fun enabledCount(entries: List<McpToolEntry>): Int = entries.count { it.enabled }

    fun tokenEstimate(entries: List<McpToolEntry>): Int =
        entries.filter { it.enabled }.sumOf { it.schemaChars }.let { (it + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN }

    fun toggleTargets(entries: List<McpToolEntry>, on: Boolean): Map<String, Boolean> =
        entries.filter { it.enabled != on }.associate { it.name to on }

    fun confirmWarnings(entries: List<McpToolEntry>, on: Boolean): List<McpToolWarning> =
        if (!on) emptyList() else entries.filter { !it.enabled }.flatMap { it.warnings }.distinct()

    fun normalizeHost(input: String): String? {
        val value = input.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return null
        if (value.contains("://") || value.contains('/') || value.contains('?') || value.contains('#')) return null
        return value
    }

    fun normalizeDirectory(input: String): String? = input.trim().takeIf { it.isNotEmpty() }

    fun resultBytes(mebibytes: Int): Long = mebibytes.coerceAtLeast(1) * MIB

    fun resultMebibytes(bytes: Long): Int = ((bytes + MIB - 1) / MIB).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()

    fun resultSizeLarge(bytes: Long): Boolean = bytes > LARGE_RESULT_BYTES
}
