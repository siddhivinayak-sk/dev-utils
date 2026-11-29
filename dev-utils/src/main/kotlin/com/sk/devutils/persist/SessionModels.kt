package com.sk.devutils.persist

import java.time.Instant
import java.util.UUID

data class SessionState(
    val windowBounds: WindowBounds?,
    val windowMaximized: Boolean,
    val appearance: PersistedAppearance,
    val tabs: List<PersistedTab>,
    val activeTabIndex: Int,
    val favorites: List<String>,
    val recentFiles: List<RecentFile>,
    val dismissedSecurityNotices: List<String>,
    val recipes: List<Recipe> = emptyList(),
    val recentUtilities: List<String> = emptyList()
) {
    init {
        val valid = if (tabs.isEmpty()) activeTabIndex == NO_ACTIVE_TAB else activeTabIndex in tabs.indices
        require(valid) { "Active tab index $activeTabIndex is outside the ${tabs.size} open tabs" }
    }

    val truncatedTabIndices: List<Int>
        get() = tabs.indices.filter { tabs[it].inputContent is TabContent.Truncated }

    companion object {
        const val NO_ACTIVE_TAB: Int = -1
    }
}

data class PersistedTab(
    val utilityId: String,
    val title: String,
    val options: Map<String, String>,
    val inputContent: TabContent,
    val charset: String,
    val lineEnding: LineEnding,
    val presetId: UUID? = null,
    val secondaryText: String? = null,
    val autoRun: Boolean? = null
)

data class SecretFields(val optionKeys: Set<String>, val sensitiveInput: Boolean) {
    val isEmpty: Boolean get() = optionKeys.isEmpty() && !sensitiveInput

    companion object {
        val NONE: SecretFields = SecretFields(emptySet(), false)
    }
}

sealed interface TabContent {
    data class Stored(val text: String) : TabContent
    data class Truncated(val originalBytes: Long) : TabContent
}

enum class LineEnding { LF, CRLF, CR }

data class WindowBounds(val x: Int, val y: Int, val width: Int, val height: Int)

data class RecentFile(val path: String, val charset: String, val lastUsedAt: Instant)

data class PipelineStep(val utilityId: String, val options: Map<String, String>) {
    init {
        require(utilityId.isNotBlank()) { "A pipeline step must name a utility" }
    }
}

data class Recipe(val id: String, val name: String, val steps: List<PipelineStep>) {
    init {
        require(id.isNotBlank()) { "A recipe must have an identifier" }
        require(name.isNotBlank()) { "A recipe must have a name" }
    }
}

data class PersistedAppearance(val entries: Map<String, String>) {

    fun value(key: String): String? = entries[key]

    fun with(key: String, value: String): PersistedAppearance = PersistedAppearance(entries + (key to value))

    companion object {
        val EMPTY: PersistedAppearance = PersistedAppearance(emptyMap())
    }
}
