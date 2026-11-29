package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import java.util.Locale

internal object MarkdownMermaidLint {
    private const val KEY_PREFIX = "utility.markdown.reason"
    private const val OPENERS = "([{"
    private const val CLOSERS = ")]}"
    private const val QUOTE = '"'
    private const val FRONT_MATTER = "---"
    private const val COMMENT = "%%"
    private const val ER_DIAGRAM = "erdiagram"
    private val WHITESPACE = Regex("\\s+")
    private val ER_RELATION = Regex("[|}][o|](?:--|\\.\\.)[o|][|{]")
    private val BRACKET_CHECKED = setOf(
        "graph", "flowchart", "flowchart-elk", "classdiagram", "classdiagram-v2",
        "statediagram", "statediagram-v2", ER_DIAGRAM
    )
    private val QUOTE_CHECKED = BRACKET_CHECKED + "pie"
    private val DIAGRAM_TYPES: Set<String> = BRACKET_CHECKED + setOf(
        "sequencediagram", "journey", "gantt", "pie", "quadrantchart", "requirementdiagram", "gitgraph",
        "c4context", "c4container", "c4component", "c4dynamic", "c4deployment", "mindmap", "timeline",
        "zenuml", "sankey", "sankey-beta", "xychart", "xychart-beta", "block", "block-beta", "packet",
        "packet-beta", "kanban", "architecture", "architecture-beta", "radar-beta", "treemap", "treemap-beta"
    )

    fun problem(source: String): String? {
        val lines = bodyLines(source)
        if (lines.isEmpty()) return Messages.text("$KEY_PREFIX.empty")
        val type = lines.first().trim().split(WHITESPACE, 2).first().trimEnd(':')
        val key = type.lowercase(Locale.ROOT)
        if (key !in DIAGRAM_TYPES) return Messages.text("$KEY_PREFIX.unknownType", type)
        val text = lines.joinToString("\n")
        if (key in QUOTE_CHECKED && text.count { it == QUOTE } % 2 != 0) return Messages.text("$KEY_PREFIX.quote")
        if (key !in BRACKET_CHECKED) return null
        return bracketProblem(if (key == ER_DIAGRAM) ER_RELATION.replace(text, " ") else text)
    }

    private fun bodyLines(source: String): List<String> {
        val lines = source.lines().filter { it.isNotBlank() && !it.trimStart().startsWith(COMMENT) }
        if (lines.firstOrNull()?.trim() != FRONT_MATTER) return lines
        val end = lines.drop(1).indexOfFirst { it.trim() == FRONT_MATTER }
        return if (end < 0) lines else lines.drop(end + 2)
    }

    private fun bracketProblem(text: String): String? {
        val stack = ArrayDeque<Char>()
        var quoted = false
        for (ch in text) {
            if (ch == QUOTE) quoted = !quoted
            if (quoted || ch == QUOTE) continue
            if (ch in OPENERS) {
                stack.addLast(ch)
            } else if (ch in CLOSERS && stack.isNotEmpty()) {
                val open = stack.removeLast()
                if (OPENERS.indexOf(open) != CLOSERS.indexOf(ch)) {
                    return Messages.text("$KEY_PREFIX.mismatched", ch.toString(), open.toString())
                }
            }
        }
        return stack.lastOrNull()?.let { Messages.text("$KEY_PREFIX.unclosed", it.toString()) }
    }
}
