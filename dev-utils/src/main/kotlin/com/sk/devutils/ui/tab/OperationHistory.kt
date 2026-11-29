package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.UtilityResult
import java.time.Clock
import java.time.Instant
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList

class HistoryEntry(
    val sequence: Long,
    val recordedAt: Instant,
    val input: RunInput,
    val result: UtilityResult,
    val elapsedMillis: Long
)

class OperationHistory(
    capacity: Int = DEFAULT_CAPACITY,
    private val clock: Clock = Clock.systemUTC()
) {
    private val entries = ArrayDeque<HistoryEntry>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var nextSequence = 1L

    init {
        require(capacity >= 1) { "The operation history must keep at least 1 entry" }
    }

    var capacity: Int = capacity
        set(value) {
            require(value >= 1) { "The operation history must keep at least 1 entry" }
            field = value
            if (trim()) notifyChanged()
        }

    val size: Int
        get() = entries.size

    fun record(input: RunInput, result: UtilityResult, elapsedMillis: Long): HistoryEntry {
        val entry = HistoryEntry(nextSequence++, clock.instant(), input, result, elapsedMillis)
        entries.addFirst(entry)
        trim()
        notifyChanged()
        return entry
    }

    fun entries(): List<HistoryEntry> = entries.toList()

    fun find(sequence: Long): HistoryEntry? = entries.firstOrNull { it.sequence == sequence }

    fun clear() {
        if (entries.isEmpty()) return
        entries.clear()
        notifyChanged()
    }

    fun addChangeListener(listener: () -> Unit): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    private fun trim(): Boolean {
        var removed = false
        while (entries.size > capacity) {
            entries.removeLast()
            removed = true
        }
        return removed
    }

    private fun notifyChanged() {
        listeners.forEach { it() }
    }

    companion object {
        const val DEFAULT_CAPACITY = 20
    }
}
