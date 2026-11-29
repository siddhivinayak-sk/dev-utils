package com.sk.devutils.ui.catalog

import java.util.Locale

enum class NameMatch { PREFIX, CONTAINS }

object NameMatcher {

    fun normalize(query: String): String = query.trim().lowercase(Locale.ROOT)

    fun match(name: String, needle: String): NameMatch? {
        val haystack = name.trim().lowercase(Locale.ROOT)
        return when {
            needle.isEmpty() || haystack.startsWith(needle) -> NameMatch.PREFIX
            haystack.contains(needle) -> NameMatch.CONTAINS
            else -> null
        }
    }

    fun matches(name: String, needle: String): Boolean = match(name, needle) != null
}
