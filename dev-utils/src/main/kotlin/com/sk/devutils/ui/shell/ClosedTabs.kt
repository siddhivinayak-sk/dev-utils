package com.sk.devutils.ui.shell

import com.sk.devutils.persist.LineEnding
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityResult
import java.util.UUID

data class TabSnapshot(
    val utility: Utility,
    val title: String,
    val inputText: String,
    val options: Map<String, String>,
    val charset: String,
    val lineEnding: LineEnding,
    val output: UtilityResult?,
    val secondaryText: String? = null,
    val pendingSecrets: List<String> = emptyList(),
    val presetId: UUID? = null,
    val titleRenamed: Boolean = false,
    val autoRun: Boolean = utility.descriptor.autoRunDefault
)

data class ClosedTab(val snapshot: TabSnapshot, val index: Int)

class ClosedTabs(private val capacity: Int = CAPACITY) {

    private val entries = ArrayDeque<ClosedTab>()

    init {
        require(capacity > 0) { "Capacity must be positive" }
    }

    val size: Int get() = entries.size

    fun isEmpty(): Boolean = entries.isEmpty()

    fun entries(): List<ClosedTab> = entries.toList()

    fun push(entry: ClosedTab) {
        entries.addFirst(entry)
        while (entries.size > capacity) entries.removeLast()
    }

    fun pop(): ClosedTab? = entries.removeFirstOrNull()

    fun clear() {
        entries.clear()
    }

    companion object {
        const val CAPACITY = 20
    }
}
