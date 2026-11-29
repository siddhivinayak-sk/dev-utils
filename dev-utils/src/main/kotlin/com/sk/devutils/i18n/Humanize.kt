package com.sk.devutils.i18n

import java.util.Locale

object Humanize {
    private val UPPER_SNAKE = Regex("[A-Z]+(_[A-Z]+)*")
    private val LOWER_WORDS = Regex("[a-z]+([_-][a-z]+)*")
    private val LOWER_CAMEL = Regex("[a-z]+([A-Z][a-z]+)+")
    private val SEPARATORS = Regex("[_-]")
    private val CAMEL_BOUNDARY = Regex("(?<=[a-z])(?=[A-Z])")

    fun isWordValue(value: String): Boolean =
        UPPER_SNAKE.matches(value) || LOWER_WORDS.matches(value) || LOWER_CAMEL.matches(value)

    fun enumValue(value: String): String {
        if (!isWordValue(value)) return value
        val words = value.split(SEPARATORS)
            .flatMap { it.split(CAMEL_BOUNDARY) }
            .map { it.lowercase(Locale.ROOT) }
        return words.joinToString(" ").replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
}
