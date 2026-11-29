package com.sk.devutils.util.encoding
import java.io.InputStreamReader
import java.util.Properties
internal object HtmlEntityTable {
    const val RESOURCE = "/html/html-entities.properties"
    private const val CODE_POINT_SEPARATOR = ' '
    private val byName: Map<String, IntArray> = load()
    private val byCodePoint: Map<Int, String> = reverse(byName)
    val size: Int
        get() = byName.size
    val names: Set<String>
        get() = byName.keys
    val longestName: Int = byName.keys.maxOf { it.length }
    fun codePointsFor(name: String): IntArray? = byName[name]?.copyOf()
    fun nameFor(codePoint: Int): String? = byCodePoint[codePoint]
    private fun load(): Map<String, IntArray> {
        val stream = HtmlEntityTable::class.java.getResourceAsStream(RESOURCE)
            ?: error("The HTML entity table $RESOURCE is missing from the classpath")
        val properties = Properties()
        InputStreamReader(stream, Charsets.UTF_8).use(properties::load)
        val table = LinkedHashMap<String, IntArray>()
        for (name in properties.stringPropertyNames().sorted()) {
            table[name] = parseCodePoints(name, properties.getProperty(name))
        }
        check(table.isNotEmpty()) { "The HTML entity table $RESOURCE is empty" }
        return table
    }
    private fun parseCodePoints(name: String, value: String): IntArray {
        val codePoints = value.trim().split(CODE_POINT_SEPARATOR).filter { it.isNotEmpty() }.map { it.toInt() }
        check(codePoints.isNotEmpty() && codePoints.all(Character::isValidCodePoint)) {
            "The HTML entity $name has an invalid code point list: $value"
        }
        return codePoints.toIntArray()
    }
    private fun reverse(table: Map<String, IntArray>): Map<Int, String> {
        val reversed = HashMap<Int, String>()
        for ((name, codePoints) in table) {
            if (codePoints.size == 1) reversed.putIfAbsent(codePoints[0], name)
        }
        return reversed
    }
}
