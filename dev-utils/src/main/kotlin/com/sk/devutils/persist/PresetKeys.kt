package com.sk.devutils.persist

import java.util.Locale

object PresetKeys {
    const val MAX_LENGTH: Int = 64

    sealed interface Check {
        data class Valid(val key: String, val folded: String) : Check
        data class Invalid(val problem: PresetKeyProblem) : Check
    }

    fun check(raw: String): Check {
        val key = raw.trim()
        if (key.isEmpty()) return Check.Invalid(PresetKeyProblem.BLANK)
        if (codePoints(key) > MAX_LENGTH) return Check.Invalid(PresetKeyProblem.TOO_LONG)
        return Check.Valid(key, fold(key))
    }

    fun fold(key: String): String = key.trim().lowercase(Locale.ROOT)

    fun unique(base: String, taken: Collection<String>): String {
        val trimmed = base.trim()
        require(trimmed.isNotEmpty()) { "A preset key must not be blank" }
        val folded = taken.mapTo(HashSet()) { fold(it) }
        val first = truncate(trimmed, MAX_LENGTH)
        if (fold(first) !in folded) return first
        var counter = 2
        while (true) {
            val suffix = " ($counter)"
            val candidate = truncate(trimmed, MAX_LENGTH - suffix.length).trimEnd() + suffix
            if (fold(candidate) !in folded) return candidate
            counter++
        }
    }

    private fun codePoints(text: String): Int = text.codePointCount(0, text.length)

    private fun truncate(text: String, limit: Int): String =
        if (codePoints(text) <= limit) text else text.substring(0, text.offsetByCodePoints(0, limit))
}
