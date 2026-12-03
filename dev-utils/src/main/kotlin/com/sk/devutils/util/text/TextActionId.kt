package com.sk.devutils.util.text

@JvmInline
value class TextActionId(val value: String) : Comparable<TextActionId> {
    init {
        require(PATTERN.matches(value)) {
            "A text action id must be lowercase and dot-separated, such as case.upper: '$value'"
        }
    }

    override fun compareTo(other: TextActionId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    companion object {
        private val PATTERN = Regex("[a-z][a-z0-9]*(\\.[a-z0-9]+)*")

        fun parseOrNull(raw: String): TextActionId? = if (PATTERN.matches(raw)) TextActionId(raw) else null
    }
}
