package com.sk.devutils.util.text

import java.math.BigDecimal
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale

object SortActions {

    private val group = TextActionGroup.SORT_AND_ORDER

    private val NUMBER = Regex("[-+]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)")
    private val DECIMAL = Regex("[-+]?(?:\\d+(?:[.,]\\d+)?|[.,]\\d+)")
    private val INTEGER = Regex("[-+]?\\d+")
    private val CHUNK = Regex("\\d+|\\D+")
    private val IPV4 = Regex("\\d{1,3}(?:\\.\\d{1,3}){3}")
    private val IPV6_CHARS = Regex("[0-9a-fA-F:.]+")

    private fun codePointLength(line: String): Int = line.codePointCount(0, line.length)

    private fun numberKey(line: String, pattern: Regex): BigDecimal? =
        pattern.find(line)?.value?.replace(',', '.')?.toBigDecimalOrNull()

    private fun numericComparator(pattern: Regex): Comparator<String> = Comparator { a, b ->
        val x = numberKey(a, pattern)
        val y = numberKey(b, pattern)
        when {
            x == null && y == null -> a.compareTo(b)
            x == null -> -1
            y == null -> 1
            else -> x.compareTo(y).let { if (it != 0) it else a.compareTo(b) }
        }
    }

    private fun compareDigits(p: String, q: String): Int {
        val s = p.trimStart('0')
        val t = q.trimStart('0')
        return if (s.length != t.length) s.length.compareTo(t.length) else s.compareTo(t)
    }

    private fun naturalCompare(a: String, b: String): Int {
        val x = CHUNK.findAll(a).map { it.value }.toList()
        val y = CHUNK.findAll(b).map { it.value }.toList()
        for (index in 0 until minOf(x.size, y.size)) {
            val p = x[index]
            val q = y[index]
            val c = if (p[0] in '0'..'9' && q[0] in '0'..'9') compareDigits(p, q) else p.compareTo(q)
            if (c != 0) return c
        }
        val sizes = x.size.compareTo(y.size)
        return if (sizes != 0) sizes else a.compareTo(b)
    }

    private fun ipKey(line: String): ByteArray? {
        val text = line.trim()
        if (IPV4.matches(text)) {
            val parts = text.split('.').map { it.toInt() }
            return if (parts.all { it <= 255 }) ByteArray(4) { parts[it].toByte() } else null
        }
        if (IPV6_CHARS.matches(text) && text.count { it == ':' } >= 2) {
            return try {
                InetAddress.getByName(text).address
            } catch (failure: UnknownHostException) {
                null
            }
        }
        return null
    }

    private fun ipCompare(a: String, b: String): Int {
        val x = ipKey(a)
        val y = ipKey(b)
        if (x == null || y == null) {
            return when {
                x == null && y == null -> a.compareTo(b)
                x == null -> -1
                else -> 1
            }
        }
        if (x.size != y.size) return x.size.compareTo(y.size)
        for (index in x.indices) {
            val c = (x[index].toInt() and 0xFF).compareTo(y[index].toInt() and 0xFF)
            if (c != 0) return c
        }
        return a.compareTo(b)
    }

    private fun fieldOf(line: String, delimiter: String, column: Int): String {
        val fields = if (delimiter.isEmpty()) line.trim().split(Regex("\\s+")) else line.split(delimiter)
        return fields.getOrElse(column - 1) { "" }
    }

    private fun ordered(comparator: Comparator<String>, params: ResolvedParams): Comparator<String> =
        if (params.choice("order") == "desc") comparator.reversed() else comparator

    private fun sorter(
        id: String,
        name: String,
        description: String,
        keywords: List<String>,
        extra: List<TextActionParameter> = emptyList(),
        comparator: (ResolvedParams) -> Comparator<String>
    ): TextAction = lineAction(id, group, name, description, keywords, extra + ORDER_PARAMETER) { lines, params ->
        lines.sortedWith(ordered(comparator(params), params))
    }

    private fun fixedSorter(
        id: String,
        name: String,
        description: String,
        keywords: List<String>,
        comparator: Comparator<String>
    ): TextAction = lineAction(id, group, name, description, keywords) { lines, _ -> lines.sortedWith(comparator) }

    private fun counts(lines: List<String>): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (line in lines) out[line] = (out[line] ?: 0) + 1
        return out
    }

    private val byLengthAsc: Comparator<String> = compareBy<String> { codePointLength(it) }.thenBy { it }

    val actions: List<TextAction> = listOf(
        fixedSorter("lines.sort.asc", "Sort Lines Ascending", "Sort the lines from A to Z by character code", listOf("alphabetical", "order"), naturalOrder()),
        fixedSorter("lines.sort.desc", "Sort Lines Descending", "Sort the lines from Z to A by character code", listOf("alphabetical", "order"), reverseOrder()),
        sorter("lines.sort.ci", "Sort Lines Case-insensitive", "Sort the lines ignoring letter case", listOf("alphabetical", "ignore case")) {
            compareBy<String> { it.lowercase(Locale.ROOT) }.thenBy { it }
        },
        sorter("lines.sort.numeric", "Sort Lines Numerically", "Sort by the first number in each line, lines without a number first", listOf("number", "numeric")) {
            numericComparator(NUMBER)
        },
        sorter("lines.sort.length", "Sort Lines by Length", "Sort the lines by their number of characters", listOf("size", "shortest", "longest")) {
            byLengthAsc
        },
        fixedSorter("lines.sort.length.asc", "Sort Lines by Length Ascending", "Put the shortest lines first", listOf("size", "shortest"), byLengthAsc),
        fixedSorter("lines.sort.length.desc", "Sort Lines by Length Descending", "Put the longest lines first", listOf("size", "longest"), byLengthAsc.reversed()),
        sorter(
            "lines.sort.column", "Sort Lines by Column or Field", "Sort by one field of each line",
            listOf("field", "key", "csv"),
            listOf(
                TextActionParameter("delimiter", "Delimiter (empty splits at whitespace)", ""),
                TextActionParameter("column", "Column", "1", TextParameterKind.INTEGER, min = 1, max = 10_000),
                TextActionParameter("mode", "Compare as", "text", TextParameterKind.CHOICE, listOf("text", "numeric"))
            )
        ) { params ->
            val delimiter = params.delimiter("delimiter")
            val column = params.int("column")
            val numeric = numericComparator(NUMBER)
            val text = Comparator<String> { a, b -> a.compareTo(b) }
            val keyComparator = if (params.choice("mode") == "numeric") numeric else text
            Comparator { a, b ->
                val c = keyComparator.compare(fieldOf(a, delimiter, column), fieldOf(b, delimiter, column))
                if (c != 0) c else a.compareTo(b)
            }
        },
        sorter("lines.sort.natural", "Natural Sort", "Sort so that 'file2' comes before 'file10'", listOf("human", "alphanumeric")) {
            Comparator { a, b -> naturalCompare(a, b) }
        },
        sorter("lines.sort.ip", "Sort IPs", "Sort IPv4 and IPv6 addresses by numeric value", listOf("address", "network")) {
            Comparator { a, b -> ipCompare(a, b) }
        },
        sorter("lines.sort.reverse", "Sort by Reverse", "Sort by the text of each line read from its end", listOf("suffix", "backwards")) {
            compareBy<String> { StringBuilder(it).reverse().toString() }.thenBy { it }
        },
        sorter("lines.sort.integer", "Sort Lines as Integers", "Sort by the first whole number in each line", listOf("number", "integer")) {
            numericComparator(INTEGER)
        },
        sorter("lines.sort.decimal", "Sort Lines as Decimals", "Sort by the first decimal number, with dot or comma as separator", listOf("number", "decimal", "float")) {
            numericComparator(DECIMAL)
        },
        lineAction("lines.sort.random", group, "Sort Randomly", "Put the lines in random order", listOf("shuffle", "random"), listOf(SEED_PARAMETER)) { lines, params ->
            lines.shuffled(params.random())
        },
        action(
            "lines.sample", group, "Pick Random Lines", "Pick line occurrences without replacement",
            listOf("randomizer", "sample", "picker"),
            listOf(TextActionParameter("count", "Number of lines", "1", TextParameterKind.INTEGER, min = 1, max = 10_000), SEED_PARAMETER),
            removesContent = true, span = Span.LINES
        ) { context ->
            val block = LineBlock.of(context.segment)
            val count = context.params.int("count")
            if (context.text.isEmpty() || count > block.lines.size) {
                throw TextActionInputException("Number of lines exceeds the available input lines", parameter = "count")
            }
            block.with(block.lines.shuffled(context.params.random()).take(count))
        },
        lineAction("lines.unique", group, "Unique Lines", "Keep the first occurrence of each line", listOf("dedupe", "distinct", "duplicates"), removesContent = true) { lines, _ ->
            lines.distinct()
        },
        lineAction("lines.duplicates.remove", group, "Remove Duplicate Lines", "Delete every line that occurs more than once, including all its copies", listOf("dedupe", "duplicates"), removesContent = true) { lines, _ ->
            val seen = counts(lines)
            lines.filter { seen.getValue(it) == 1 }
        },
        lineAction("lines.duplicates.keep", group, "Keep Only Duplicate Lines", "Keep every line that occurs more than once and delete the others", listOf("duplicates", "repeated"), removesContent = true) { lines, _ ->
            val seen = counts(lines)
            lines.filter { seen.getValue(it) > 1 }
        },
        lineAction("lines.duplicates.consecutive", group, "Remove Duplicate Consecutive Lines", "Collapse runs of identical neighbouring lines to one line", listOf("dedupe", "uniq", "adjacent"), removesContent = true) { lines, _ ->
            lines.filterIndexed { index, line -> index == 0 || lines[index - 1] != line }
        },
        lineAction(
            "lines.count", group, "Count Occurrences per Line", "List each distinct line with the number of times it occurs", listOf("frequency", "uniq -c", "histogram"),
            listOf(TextActionParameter("separator", "Separator", "\\t"))
        ) { lines, params ->
            val separator = params.delimiter("separator")
            counts(lines).map { (line, count) -> "$count$separator$line" }
        },
        lineAction(
            "lines.permute", group, "Permute Lines", "Reorder the lines by rotating, reversing or shuffling them", listOf("rotate", "reverse", "shuffle"),
            listOf(
                TextActionParameter("mode", "Mode", "rotate", TextParameterKind.CHOICE, listOf("rotate", "reverse", "shuffle")),
                TextActionParameter("shift", "Rotate by", "1", TextParameterKind.INTEGER, min = -1_000_000, max = 1_000_000),
                SEED_PARAMETER
            )
        ) { lines, params ->
            when (params.choice("mode")) {
                "reverse" -> lines.reversed()
                "shuffle" -> lines.shuffled(params.random())
                else -> if (lines.isEmpty()) lines else {
                    val shift = Math.floorMod(params.int("shift"), lines.size)
                    lines.drop(shift) + lines.take(shift)
                }
            }
        }
    )
}
