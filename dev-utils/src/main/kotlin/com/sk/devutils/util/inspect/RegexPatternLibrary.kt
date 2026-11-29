package com.sk.devutils.util.inspect

import java.io.InputStreamReader
import java.util.Properties
import java.util.regex.Pattern

object RegexPatternLibrary {
    const val RESOURCE = "/regex/patterns.properties"

    private val patterns: Map<String, String> = load()

    val names: List<String> = patterns.keys.toList()

    fun patternFor(name: String): String? = patterns[name]

    private fun load(): Map<String, String> {
        val stream = RegexPatternLibrary::class.java.getResourceAsStream(RESOURCE)
            ?: error("The regular expression library $RESOURCE is missing from the classpath")
        val properties = Properties()
        InputStreamReader(stream, Charsets.UTF_8).use(properties::load)
        val table = LinkedHashMap<String, String>()
        for (name in properties.stringPropertyNames().sorted()) {
            val pattern = properties.getProperty(name).trim()
            Pattern.compile(pattern)
            table[name] = pattern
        }
        check(table.isNotEmpty()) { "The regular expression library $RESOURCE is empty" }
        return table
    }
}
