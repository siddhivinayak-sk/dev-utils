package com.sk.devutils.util.notes

class ChecklistItem(val line: Int, val checked: Boolean, val label: String)

object ChecklistModel {

    private val ITEM = Regex("""^(\s*[-*]\s\[)([ xX])(]\s?)(.*)$""")

    fun items(body: String): List<ChecklistItem> =
        body.split('\n').mapIndexedNotNull { index, line ->
            ITEM.matchEntire(line.trimEnd('\r'))?.let { match ->
                ChecklistItem(index, match.groupValues[2] != " ", match.groupValues[4])
            }
        }

    fun toggle(body: String, line: Int): String {
        val lines = body.split('\n').toMutableList()
        if (line !in lines.indices) return body
        val raw = lines[line]
        val carriage = if (raw.endsWith('\r')) "\r" else ""
        val match = ITEM.matchEntire(raw.trimEnd('\r')) ?: return body
        val mark = if (match.groupValues[2] == " ") "x" else " "
        lines[line] = match.groupValues[1] + mark + match.groupValues[3] + match.groupValues[4] + carriage
        return lines.joinToString("\n")
    }
}
