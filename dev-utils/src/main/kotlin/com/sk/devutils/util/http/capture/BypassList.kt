package com.sk.devutils.util.http.capture

import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class BypassList(initial: List<String> = emptyList()) {
    private val patterns = CopyOnWriteArrayList<String>()

    init {
        initial.forEach(::add)
    }

    fun add(pattern: String): Boolean {
        val normalized = normalize(pattern)
        if (normalized.isEmpty() || normalized in patterns) return false
        patterns += normalized
        return true
    }

    fun remove(pattern: String): Boolean = patterns.remove(normalize(pattern))

    fun clear() = patterns.clear()

    fun entries(): List<String> = patterns.toList()

    fun matches(host: String): Boolean {
        val candidate = normalize(host)
        return patterns.any { matchesPattern(it, candidate) }
    }

    companion object {
        private fun normalize(value: String): String =
            value.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]").trimEnd('.')

        private fun matchesPattern(pattern: String, host: String): Boolean {
            if (!pattern.contains('*')) return pattern == host
            val regex = pattern.split('*').joinToString(".*") { Regex.escape(it) }
            return Regex(regex).matches(host)
        }
    }
}
