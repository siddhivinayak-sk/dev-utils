package com.sk.devutils.util.text

class TextUndoHistory(val maxSteps: Int = DEFAULT_MAX_STEPS) {

    private val steps = ArrayDeque<String>()

    init {
        require(maxSteps >= 1) { "The undo history must hold at least one step" }
    }

    val canUndo: Boolean get() = steps.isNotEmpty()

    val size: Int get() = steps.size

    fun record(previousInput: String) {
        steps.addLast(previousInput)
        while (steps.size > maxSteps) steps.removeFirst()
    }

    fun undo(): String? = steps.removeLastOrNull()

    fun clear() = steps.clear()

    companion object {
        const val DEFAULT_MAX_STEPS: Int = 100
    }
}
