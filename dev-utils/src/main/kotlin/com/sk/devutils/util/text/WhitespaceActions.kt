package com.sk.devutils.util.text

object WhitespaceActions {

    private val group = TextActionGroup.BLANK_AND_WHITESPACE

    private val tabSizeParameter =
        TextActionParameter("tabSize", "Tab size", "4", TextParameterKind.INTEGER, min = 1, max = 32)

    private fun leadingLength(line: String): Int = line.indexOfFirst { it != ' ' && it != '\t' }.let { if (it < 0) line.length else it }

    private fun expandTabs(line: String, tabSize: Int): String {
        if (!line.contains('\t')) return line
        val out = StringBuilder()
        var column = 0
        for (c in line) {
            if (c == '\t') {
                val spaces = tabSize - column % tabSize
                out.append(" ".repeat(spaces))
                column += spaces
            } else {
                out.append(c)
                column++
            }
        }
        return out.toString()
    }

    private fun tabsForColumns(columns: Int, tabSize: Int): String = "\t".repeat(columns / tabSize) + " ".repeat(columns % tabSize)

    private fun leadingSpacesToTabs(line: String, tabSize: Int): String {
        val length = leadingLength(line)
        if (length == 0) return line
        val columns = expandTabs(line.substring(0, length), tabSize).length
        return tabsForColumns(columns, tabSize) + line.substring(length)
    }

    private fun allSpacesToTabs(line: String, tabSize: Int): String =
        Regex(" {$tabSize,}").replace(line) { tabsForColumns(it.value.length, tabSize) }

    val actions: List<TextAction> = listOf(
        perLineAction("blank.trim.leading", group, "Trim Leading Whitespace", "Remove spaces and tabs at the start of each line", listOf("ltrim", "strip"), removesContent = true) { line, _ ->
            line.trimStart()
        },
        perLineAction("blank.trim.trailing", group, "Trim Trailing Whitespace", "Remove spaces and tabs at the end of each line", listOf("rtrim", "strip"), removesContent = true) { line, _ ->
            line.trimEnd()
        },
        perLineAction("blank.trim.both", group, "Trim Both", "Remove leading and trailing whitespace of each line", listOf("trim", "strip"), removesContent = true) { line, _ ->
            line.trim()
        },
        perLineAction("blank.collapse.spaces", group, "Collapse Multiple Spaces", "Replace runs of spaces by one space", listOf("squeeze", "shrink"), removesContent = true) { line, _ ->
            Regex(" {2,}").replace(line, " ")
        },
        lineAction("blank.remove.empty", group, "Remove Empty Lines", "Delete lines that contain no characters", listOf("delete", "blank"), removesContent = true) { lines, _ ->
            lines.filter { it.isNotEmpty() }
        },
        lineAction("blank.remove.blank", group, "Remove Blank Lines", "Delete lines that are empty or contain only whitespace", listOf("delete", "whitespace"), removesContent = true) { lines, _ ->
            lines.filter { it.isNotBlank() }
        },
        lineAction("blank.collapse.empty", group, "Collapse Consecutive Empty Lines", "Reduce runs of empty lines to one empty line", listOf("squeeze", "merge"), removesContent = true) { lines, _ ->
            lines.filterIndexed { index, line -> !(line.isEmpty() && index > 0 && lines[index - 1].isEmpty()) }
        },
        lineAction("blank.trim.removeempty", group, "Trim and Remove Empty Lines", "Trim every line and delete the lines that end up empty", listOf("clean", "strip", "delete"), removesContent = true) { lines, _ ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }
        },
        perLineAction("blank.tabs.to.spaces", group, "Tabs to Spaces", "Replace tabs by spaces up to the next tab stop", listOf("expand", "detab"), listOf(tabSizeParameter)) { line, params ->
            expandTabs(line, params.int("tabSize"))
        },
        perLineAction(
            "blank.spaces.to.tabs", group, "Spaces to Tabs", "Replace runs of spaces by tabs", listOf("entab", "indent"),
            listOf(tabSizeParameter, TextActionParameter("scope", "Replace", "leading", TextParameterKind.CHOICE, listOf("leading", "all")))
        ) { line, params ->
            val size = params.int("tabSize")
            if (params.choice("scope") == "leading") leadingSpacesToTabs(line, size) else allSpacesToTabs(line, size)
        },
        action(
            "blank.remove.whitespace", group, "Remove All Whitespace", "Delete every space, tab and other whitespace character",
            listOf("strip", "delete"),
            listOf(TextActionParameter("lineBreaks", "Line breaks", "keep", TextParameterKind.CHOICE, listOf("keep", "remove"))),
            removesContent = true
        ) { context ->
            val keep = context.params.choice("lineBreaks") == "keep"
            context.segment.filter { !it.isWhitespace() || (keep && it == '\n') }
        },
        action("blank.final.newline.add", group, "Add Final Newline", "Ensure that the text ends with a line break", listOf("eof", "end"), wholeOutput = true) { context ->
            if (context.end == context.text.length && context.text.isNotEmpty() && !context.text.endsWith("\n")) context.text + "\n" else context.text
        },
        action("blank.final.newline.remove", group, "Remove Final Newline", "Remove the line breaks at the end of the text", listOf("eof", "end"), removesContent = true, wholeOutput = true) { context ->
            if (context.end == context.text.length) context.text.trimEnd('\n') else context.text
        }
    )
}
