package com.sk.devutils.ui.shell

data class OverflowEntry(val index: Int, val title: String, val detail: String, val active: Boolean) {
    override fun toString(): String = title
}

object TabOverflow {

    fun entries(tabs: List<UtilityTab>, activeIndex: Int): List<OverflowEntry> =
        entries(tabs.map { it.title }, tabs.map { it.utility.descriptor.displayName }, activeIndex)

    fun entries(titles: List<String>, details: List<String>, activeIndex: Int): List<OverflowEntry> {
        require(titles.size == details.size) { "Every tab title needs a matching detail" }
        return titles.indices.map { index -> OverflowEntry(index, titles[index], details[index], index == activeIndex) }
    }

    fun visibleRows(entryCount: Int, maximumRows: Int = MAX_VISIBLE_ROWS): Int =
        entryCount.coerceIn(1, maximumRows.coerceAtLeast(1))

    const val MAX_VISIBLE_ROWS: Int = 16
}

data class TabSpan(val start: Int, val end: Int) {
    init {
        require(end >= start) { "A tab span must not end before it starts" }
    }

    operator fun contains(position: Int): Boolean = position in start until end
}

object TabDrag {
    const val THRESHOLD: Int = 6
    const val NO_TARGET: Int = -1

    fun started(deltaX: Int, deltaY: Int, threshold: Int = THRESHOLD): Boolean =
        deltaX.toLong() * deltaX + deltaY.toLong() * deltaY >= threshold.toLong() * threshold

    fun targetIndex(spans: List<TabSpan>, position: Int, fromIndex: Int): Int {
        if (spans.isEmpty() || fromIndex !in spans.indices) return NO_TARGET
        val hit = spans.indexOfFirst { position in it }
        if (hit >= 0) return hit
        if (position < spans.first().start) return 0
        if (position >= spans.last().end) return spans.lastIndex
        val next = spans.indexOfFirst { it.start > position }
        if (next < 0) return spans.lastIndex
        return if (next <= fromIndex) next else next - 1
    }
}
