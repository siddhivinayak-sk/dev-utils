package com.sk.devutils.ui.pipeline

import com.sk.devutils.persist.PipelineStep

class PipelineDraft(initial: List<PipelineStep> = emptyList()) {
    private val items = ArrayList(initial)

    val steps: List<PipelineStep> get() = items.toList()

    val size: Int get() = items.size

    val runnable: Boolean get() = items.size >= MIN_STEPS

    operator fun get(index: Int): PipelineStep = items[index]

    fun add(utilityId: String, options: Map<String, String> = emptyMap()): Int {
        items += PipelineStep(utilityId, options.toMap())
        return items.lastIndex
    }

    fun remove(index: Int): PipelineStep = items.removeAt(index)

    fun move(fromIndex: Int, toIndex: Int): Int {
        if (fromIndex !in items.indices || toIndex !in items.indices) return fromIndex
        if (fromIndex == toIndex) return fromIndex
        items.add(toIndex, items.removeAt(fromIndex))
        return toIndex
    }

    fun updateOptions(index: Int, options: Map<String, String>) {
        items[index] = items[index].copy(options = options.toMap())
    }

    fun replaceAll(steps: List<PipelineStep>) {
        items.clear()
        items.addAll(steps)
    }

    companion object {
        const val MIN_STEPS = 2
    }
}
