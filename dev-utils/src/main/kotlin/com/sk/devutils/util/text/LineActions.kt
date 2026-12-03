package com.sk.devutils.util.text

object LineActions {

    private val group = TextActionGroup.LINES

    private fun codePointCount(text: String): Int = text.codePointCount(0, text.length)

    private fun takeCodePoints(text: String, count: Int): String {
        if (count <= 0) return ""
        if (codePointCount(text) <= count) return text
        return text.substring(0, text.offsetByCodePoints(0, count))
    }

    private fun chunk(line: String, width: Int): List<String> {
        val points = line.codePoints().toArray()
        if (points.size <= width) return listOf(line)
        return (points.indices step width).map { String(points, it, minOf(width, points.size - it)) }
    }

    private fun wrap(line: String, width: Int): List<String> {
        if (line.isBlank()) return listOf(line)
        val indent = line.takeWhile { it.isWhitespace() }
        val words = line.trim().split(Regex("\\s+"))
        val out = ArrayList<String>()
        var current = StringBuilder(indent).append(words.first())
        for (word in words.drop(1)) {
            if (current.length + 1 + word.length <= width) {
                current.append(' ').append(word)
            } else {
                out.add(current.toString())
                current = StringBuilder(indent).append(word)
            }
        }
        out.add(current.toString())
        return out
    }

    private fun unwrap(lines: List<String>): List<String> {
        val out = ArrayList<String>()
        val paragraph = ArrayList<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) out.add(paragraph.joinToString(" "))
            paragraph.clear()
        }
        for (line in lines) {
            if (line.isBlank()) {
                flush()
                out.add("")
            } else {
                paragraph.add(line.trim())
            }
        }
        flush()
        return out
    }

    private fun alignColumns(lines: List<String>, delimiter: String): List<String> {
        val rows = lines.map { line -> line.split(delimiter).map { it.trim() } }
        val widths = ArrayList<Int>()
        for (row in rows) {
            row.forEachIndexed { index, cell ->
                if (index >= widths.size) widths.add(codePointCount(cell)) else widths[index] = maxOf(widths[index], codePointCount(cell))
            }
        }
        return rows.map { row ->
            row.mapIndexed { index, cell ->
                if (index == row.lastIndex) cell else cell + " ".repeat(widths[index] - codePointCount(cell))
            }.joinToString("$delimiter ").trimEnd()
        }
    }

    private fun singleChar(params: ResolvedParams, key: String): String {
        val value = params.text(key)
        if (value.isEmpty() || value.codePointCount(0, value.length) != 1) {
            throw TextActionInputException("Padding character must be exactly one character", parameter = key)
        }
        return value
    }

    private fun pad(line: String, width: Int, fill: String, left: Boolean): String {
        val missing = width - codePointCount(line)
        if (missing <= 0) return line
        val padding = fill.repeat(missing)
        return if (left) padding + line else line + padding
    }

    private val widthParameter =
        TextActionParameter("width", "Width", "80", TextParameterKind.INTEGER, min = 1, max = 100_000)

    val actions: List<TextAction> = listOf(
        currentLineAction("lines.duplicate", group, "Duplicate Line", "Repeat the current or selected lines below themselves", listOf("copy", "clone")) { lines, range ->
            lines.subList(0, range.last + 1) + lines.subList(range.first, range.last + 1) + lines.subList(range.last + 1, lines.size)
        },
        currentLineAction("lines.delete", group, "Delete Line", "Remove the current or selected lines", listOf("remove", "cut"), removesContent = true) { lines, range ->
            lines.filterIndexed { index, _ -> index !in range }
        },
        currentLineAction("lines.delete.before", group, "Delete Line Before Current", "Remove the line above the current line", listOf("remove", "previous"), removesContent = true) { lines, range ->
            if (range.first == 0) lines else lines.filterIndexed { index, _ -> index != range.first - 1 }
        },
        currentLineAction("lines.delete.after", group, "Delete Line After Current", "Remove the line below the current line", listOf("remove", "next"), removesContent = true) { lines, range ->
            if (range.last + 1 >= lines.size) lines else lines.filterIndexed { index, _ -> index != range.last + 1 }
        },
        lineAction("lines.join", group, "Join Lines", "Join the lines into one line separated by single spaces", listOf("merge", "concatenate"), removesContent = true) { lines, _ ->
            listOf(lines.joinToString(" "))
        },
        lineAction(
            "lines.join.separator", group, "Join Lines with Separator", "Join the lines into one line with a separator",
            listOf("merge", "concatenate", "comma"),
            listOf(TextActionParameter("separator", "Separator", ", ")), removesContent = true
        ) { lines, params ->
            listOf(lines.joinToString(params.delimiter("separator")))
        },
        lineAction(
            "lines.split.delimiter", group, "Split Lines at Delimiter", "Start a new line at every occurrence of the delimiter",
            listOf("break", "explode"),
            listOf(TextActionParameter("delimiter", "Delimiter", ",", allowEmpty = false))
        ) { lines, params ->
            val delimiter = params.delimiter("delimiter")
            lines.flatMap { it.split(delimiter) }
        },
        lineAction(
            "lines.split.column", group, "Split Lines at Column", "Break each line into pieces of a fixed number of characters",
            listOf("break", "width"), listOf(widthParameter)
        ) { lines, params ->
            lines.flatMap { chunk(it, params.int("width")) }
        },
        currentLineAction("lines.move.up", group, "Move Line Up", "Swap the current or selected lines with the line above", listOf("shift")) { lines, range ->
            if (range.first == 0) lines else lines.toMutableList().also {
                val moved = it.removeAt(range.first - 1)
                it.add(range.last, moved)
            }
        },
        currentLineAction("lines.move.down", group, "Move Line Down", "Swap the current or selected lines with the line below", listOf("shift")) { lines, range ->
            if (range.last + 1 >= lines.size) lines else lines.toMutableList().also {
                val moved = it.removeAt(range.last + 1)
                it.add(range.first, moved)
            }
        },
        currentLineAction("lines.transpose", group, "Transpose Lines", "Swap the current line with the previous line, or with the next line on the first line", listOf("swap", "exchange")) { lines, range ->
            val first = if (range.first > 0) range.first - 1 else 0
            if (first + 1 >= lines.size) lines else lines.toMutableList().also {
                val held = it[first]
                it[first] = it[first + 1]
                it[first + 1] = held
            }
        },
        lineAction("lines.reverse", group, "Reverse Lines", "Reverse the order of the lines", listOf("flip", "invert")) { lines, _ ->
            lines.reversed()
        },
        perLineAction("lines.reverse.chars", group, "Reverse Characters per Line", "Reverse the characters of every line", listOf("mirror", "flip")) { line, _ ->
            StringBuilder(line).reverse().toString()
        },
        currentLineAction("lines.insert.above", group, "Insert Line Above", "Insert an empty line above the current line", listOf("blank", "new")) { lines, range ->
            lines.subList(0, range.first) + "" + lines.subList(range.first, lines.size)
        },
        currentLineAction("lines.insert.below", group, "Insert Line Below", "Insert an empty line below the current line", listOf("blank", "new")) { lines, range ->
            lines.subList(0, range.last + 1) + "" + lines.subList(range.last + 1, lines.size)
        },
        lineAction(
            "lines.number", group, "Number Lines", "Prefix each line with a running number",
            listOf("numbering", "count"),
            listOf(
                TextActionParameter("start", "Start", "1", TextParameterKind.INTEGER),
                TextActionParameter("step", "Step", "1", TextParameterKind.INTEGER),
                TextActionParameter("padding", "Padding (digits, zero filled)", "0", TextParameterKind.INTEGER, min = 0, max = 20),
                TextActionParameter("separator", "Separator", ". ")
            )
        ) { lines, params ->
            val start = params.int("start").toLong()
            val step = params.int("step").toLong()
            val padding = params.int("padding")
            val separator = params.delimiter("separator")
            lines.mapIndexed { index, line -> (start + step * index).toString().padStart(padding, '0') + separator + line }
        },
        perLineAction(
            "lines.number.remove", group, "Remove Line Numbers", "Remove a leading number and separator from each line",
            listOf("numbering", "strip"),
            listOf(TextActionParameter("separator", "Separator", ". "))
        ) { line, params ->
            Regex("^\\s*\\d+" + Regex.escape(params.delimiter("separator"))).replaceFirst(line, "")
        },
        perLineAction(
            "lines.prefix", group, "Prefix Lines", "Add text at the start of each line", listOf("add", "start"),
            listOf(TextActionParameter("text", "Prefix", ""))
        ) { line, params -> params.delimiter("text") + line },
        perLineAction(
            "lines.suffix", group, "Suffix Lines", "Add text at the end of each line", listOf("add", "end", "append"),
            listOf(TextActionParameter("text", "Suffix", ""))
        ) { line, params -> line + params.delimiter("text") },
        lineAction(
            "lines.wrap", group, "Wrap Lines", "Break long lines at spaces so that they fit a width", listOf("fold", "reflow"),
            listOf(widthParameter)
        ) { lines, params ->
            lines.flatMap { wrap(it, params.int("width")) }
        },
        lineAction("lines.unwrap", group, "Unwrap Paragraphs", "Join the lines of each paragraph into one line", listOf("reflow", "merge"), removesContent = true) { lines, _ ->
            unwrap(lines)
        },
        lineAction("lines.shuffle", group, "Shuffle Lines", "Put the lines in random order", listOf("random", "permute"), listOf(SEED_PARAMETER)) { lines, params ->
            lines.shuffled(params.random())
        },
        lineAction(
            "lines.align.columns", group, "Align Columns", "Pad the columns of delimited lines to equal width", listOf("table", "tabular"),
            listOf(TextActionParameter("delimiter", "Delimiter", ",", allowEmpty = false))
        ) { lines, params ->
            alignColumns(lines, params.delimiter("delimiter"))
        },
        perLineAction(
            "lines.pad", group, "Pad Lines", "Fill each line to a width with a character", listOf("fill", "justify"),
            listOf(
                TextActionParameter("width", "Width", "80", TextParameterKind.INTEGER, min = 0, max = 100_000),
                TextActionParameter("char", "Padding character", " "),
                TextActionParameter("side", "Pad side", "right", TextParameterKind.CHOICE, listOf("left", "right"))
            )
        ) { line, params ->
            pad(line, params.int("width"), singleChar(params, "char"), params.choice("side") == "left")
        },
        perLineAction(
            "lines.truncate", group, "Truncate Lines", "Cut each line to a maximum width", listOf("cut", "limit"),
            listOf(TextActionParameter("width", "Width", "80", TextParameterKind.INTEGER, min = 0, max = 100_000))
        ) { line, params ->
            takeCodePoints(line, params.int("width"))
        }
    )
}
