package com.sk.devutils.util.generate

import java.io.InputStreamReader

internal object PasswordWordlist {
    const val RESOURCE = "/generate/password-words.txt"
    private val WORD_PATTERN = Regex("[a-z]{3,8}")

    val words: List<String> by lazy { load() }

    private fun load(): List<String> {
        val stream = PasswordWordlist::class.java.getResourceAsStream(RESOURCE)
            ?: error("The passphrase word list $RESOURCE is missing from the classpath")
        val lines = InputStreamReader(stream, Charsets.UTF_8).use { it.readLines() }
        val words = lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        check(words.isNotEmpty()) { "The passphrase word list $RESOURCE is empty" }
        val invalid = words.firstOrNull { !WORD_PATTERN.matches(it) }
        check(invalid == null) { "The passphrase word list $RESOURCE has an invalid entry: $invalid" }
        return words
    }
}
