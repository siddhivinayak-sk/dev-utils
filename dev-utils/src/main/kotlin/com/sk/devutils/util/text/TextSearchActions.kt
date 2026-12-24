package com.sk.devutils.util.text

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.regex.Pattern

object TextSearchActions {

    private val search = TextActionGroup.SEARCH_AND_REPLACE
    private val extraction = TextActionGroup.SELECTION_AND_EXTRACTION
    private val statistics = TextActionGroup.STATISTICS

    private val P = SearchParameters

    private fun matchLabel(count: Int): String = if (count == 1) "1 match" else "$count matches"

    private fun requireSelection(context: SearchContext) {
        if (!context.hasSelection) throw TextActionInputException("Select text before using Find in Selection")
    }

    private fun report(context: SearchContext, label: String, selectionOnly: Boolean): String {
        if (selectionOnly) requireSelection(context)
        val matches = TextSearch.findAll(context.text, context.spec().compile(), context.start, context.end)
        return TextSearch.listing(matches, "$label: ${matchLabel(matches.size)}")
    }

    private fun describe(match: SearchMatch?): String =
        match?.let { "Line ${it.line}, column ${it.column} (offset ${it.start}-${it.end}): ${it.lineText}" } ?: "No match"

    private fun replace(context: SearchContext, firstOnly: Boolean): String {
        val spec = context.spec()
        val pattern = spec.compile()
        val template = spec.template(context.params.text("replacement"), pattern)
        return if (firstOnly) {
            TextSearch.replaceNext(context.text, pattern, template, context.params.int("from"), spec.wrap).output
        } else {
            TextSearch.replaceAll(context.text, pattern, template, context.start, context.end).output
        }
    }

    private val searchActions: List<TextAction> = listOf(
        searchAction(
            "search.find", search, "Find", "Report the first match from the start of the text",
            listOf("search", "locate"), P.search
        ) { context ->
            describe(TextSearch.next(context.text, context.spec().compile(), 0, false))
        },
        searchAction(
            "search.find.next", search, "Find Next", "Report the next match after the start offset",
            listOf("search", "following"), P.search + P.from
        ) { context ->
            describe(TextSearch.next(context.text, context.spec().compile(), context.params.int("from"), context.spec().wrap))
        },
        searchAction(
            "search.find.previous", search, "Find Previous", "Report the previous match before the start offset",
            listOf("search", "preceding"), P.search + P.from
        ) { context ->
            describe(TextSearch.previous(context.text, context.spec().compile(), context.params.int("from"), context.spec().wrap))
        },
        searchAction(
            "search.find.all", search, "Find All", "List every match with line, column and line text",
            listOf("search", "list", "matches"), P.search
        ) { context -> report(context, "Find All", false) },
        searchAction(
            "search.count", search, "Count Matches", "Count matches and list them with line and column",
            listOf("search", "count", "matches"), P.search
        ) { context -> report(context, "Count", false) },
        searchAction(
            "search.find.selection", search, "Find in Selection", "List the matches inside the selected text",
            listOf("search", "selection"), P.search, span = Span.EXACT
        ) { context -> report(context, "Find in Selection", true) },
        searchAction(
            "search.replace", search, "Replace", "Replace the next match after the start offset",
            listOf("substitute"), P.searchWithReplacement + P.from
        ) { context -> replace(context, true) },
        searchAction(
            "search.replace.all", search, "Replace All", "Replace every match in the selection or the whole text",
            listOf("substitute", "all"), P.searchWithReplacement, span = Span.EXACT
        ) { context -> replace(context, false) },
        searchAction(
            "search.goto.line", search, "Go to Line", "Report the offset where a line starts",
            listOf("jump", "line"), listOf(TextActionParameter("line", "Line", "1", TextParameterKind.INTEGER, min = 1))
        ) { context ->
            val index = LineIndex(context.text)
            val line = context.params.int("line")
            if (line > index.count) throw TextActionInputException("The text has only ${index.count} lines", parameter = "line")
            "Line $line starts at offset ${index.start(line - 1)}"
        }
    )

    private fun markedLines(context: SearchContext): Pair<LineBlock, Set<Int>> =
        LineBlock.of(context.text.toString()) to TextMarks.parse(context.params.text("marks"))

    private fun markAction(id: String, name: String, description: String, removes: Boolean, keep: (Boolean) -> Boolean, copy: Boolean) =
        searchAction(id, search, name, description, listOf("mark", "bookmark"), listOf(P.marks), removes) { context ->
            val (block, marks) = markedLines(context)
            val kept = block.lines.filterIndexed { index, _ -> keep((index + 1) in marks) }
            if (copy) kept.joinToString("\n") else block.with(kept)
        }

    private val markActions: List<TextAction> = listOf(
        markAction("marks.remove.marked", "Remove Marked Lines", "Delete the marked lines", true, { !it }, false),
        markAction("marks.remove.unmarked", "Remove Unmarked Lines", "Delete the lines that are not marked", true, { it }, false),
        markAction("marks.copy.marked", "Copy Marked Lines", "Produce the marked lines", false, { it }, true)
    )

    private fun lineFilter(id: String, name: String, description: String, keepMatching: Boolean, copy: Boolean) =
        searchAction(
            id, extraction, name, description, listOf("grep", "filter", "lines"), P.search, !copy, Span.LINES
        ) { context ->
            val matcher = context.spec().compile().matcher(context.text)
            val block = LineBlock.of(context.segment)
            var offset = context.start
            val kept = block.lines.filter { line ->
                matcher.region(offset, offset + line.length)
                val hit = matcher.find()
                offset += line.length + 1
                if (copy) hit == keepMatching else hit != keepMatching
            }
            if (copy) kept.joinToString("\n") else context.replaceSegment(block.with(kept))
        }

    private fun regexExtraction(id: String, name: String, description: String, regex: String, keywords: List<String>) =
        searchAction(id, extraction, name, description, keywords, span = Span.EXACT) { context ->
            matchesOf(context, Pattern.compile(regex, Pattern.CASE_INSENSITIVE)).joinToString("\n")
        }

    private fun matchesOf(context: SearchContext, pattern: Pattern): List<String> {
        val matcher = TextSearch.regionMatcher(context.text, pattern, context.start, context.end)
        val out = ArrayList<String>()
        while (matcher.find()) out.add(matcher.group())
        return out
    }

    private val EMAIL = "[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}"
    private val URL = "\\b(?:https?|ftp)://[^\\s<>\"'`]*[^\\s<>\"'`.,;:!?)\\]}]"
    private val NUMBER = "[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?"
    private val WORD = "[\\p{L}\\p{N}_]+"

    private val extractionActions: List<TextAction> = listOf(
        lineFilter("extract.lines.copy.matching", "Copy Matching Lines", "Produce the lines that match", true, true),
        lineFilter("extract.lines.copy.nonmatching", "Copy Non-matching Lines", "Produce the lines that do not match", false, true),
        lineFilter("extract.lines.delete.matching", "Delete Matching Lines", "Delete the lines that match", true, false),
        lineFilter("extract.lines.delete.nonmatching", "Delete Non-matching Lines", "Delete the lines that do not match", false, false),
        searchAction(
            "extract.matches", extraction, "Extract Matches", "List every match, one per line",
            listOf("regex", "matches"), P.search, span = Span.EXACT
        ) { context -> matchesOf(context, context.spec().compile()).joinToString("\n") },
        searchAction(
            "extract.column", extraction, "Extract Column", "Take one delimited column from every line",
            listOf("field", "split", "csv"),
            listOf(
                TextActionParameter("delimiter", "Delimiter", ",", allowEmpty = false),
                TextActionParameter("column", "Column", "1", TextParameterKind.INTEGER, min = 1)
            ),
            span = Span.LINES
        ) { context ->
            val delimiter = context.params.delimiter("delimiter")
            val column = context.params.int("column") - 1
            LineBlock.of(context.segment).lines.joinToString("\n") { it.split(delimiter).getOrElse(column) { "" } }
        },
        searchAction(
            "extract.between", extraction, "Extract Between Delimiters", "List the text between each pair of delimiters",
            listOf("delimiters", "between"),
            listOf(
                TextActionParameter("open", "Start delimiter", "(", allowEmpty = false),
                TextActionParameter("close", "End delimiter", ")", allowEmpty = false)
            ),
            span = Span.EXACT
        ) { context ->
            val open = context.params.delimiter("open")
            val close = context.params.delimiter("close")
            val segment = context.segment
            val found = ArrayList<String>()
            var position = 0
            while (true) {
                val from = segment.indexOf(open, position)
                if (from < 0) break
                val to = segment.indexOf(close, from + open.length)
                if (to < 0) break
                found.add(segment.substring(from + open.length, to))
                position = to + close.length
            }
            found.joinToString("\n")
        },
        regexExtraction("extract.emails", "Extract Emails", "List the email addresses", EMAIL, listOf("mail", "address")),
        regexExtraction("extract.urls", "Extract URLs", "List the http, https and ftp links", URL, listOf("link", "http")),
        regexExtraction("extract.numbers", "Extract Numbers", "List the numbers", NUMBER, listOf("digits", "numeric")),
        regexExtraction("extract.words", "Extract Words", "List the words", WORD, listOf("tokens"))
    )

    private val stepParameter =
        TextActionParameter("step", "Step", "1", TextParameterKind.INTEGER, min = -1_000_000, max = 1_000_000)

    private fun columnValue(kind: String, start: String, step: Int, width: Int, format: String): (Int) -> String = when (kind) {
        "number" -> {
            val first = start.trim().toLongOrNull()
                ?: throw TextActionInputException("The start value must be a whole number", parameter = "start")
            ({ index -> (first + step.toLong() * index).toString().padStart(width, '0') })
        }
        "date" -> {
            val first = try {
                LocalDate.parse(start.trim())
            } catch (failure: DateTimeParseException) {
                throw TextActionInputException("The start value must be a date such as 2024-01-31", parameter = "start")
            }
            val formatter = try {
                DateTimeFormatter.ofPattern(format, Locale.ROOT)
            } catch (failure: IllegalArgumentException) {
                throw TextActionInputException("The date format is not valid", parameter = "format")
            }
            ({ index -> formatter.format(first.plusDays(step.toLong() * index)) })
        }
        else -> ({ _ -> start })
    }

    private val selectionActions: List<TextAction> = listOf(
        searchAction(
            "select.invert.lines", extraction, "Invert Selection of Lines", "Keep the lines outside the selection",
            listOf("invert", "selection"), removesContent = true, span = Span.LINES
        ) { context ->
            if (!context.hasSelection) {
                ""
            } else {
                val text = context.text
                val parts = ArrayList<String>()
                if (context.start > 0) parts.add(text.subSequence(0, context.start - 1).toString())
                if (context.end < text.length) parts.add(text.subSequence(context.end + 1, text.length).toString())
                parts.joinToString("\n")
            }
        },
        searchAction(
            "select.column.insert", extraction, "Column Insert", "Insert numbers, text or dates at a column on every line",
            listOf("block", "column", "sequence", "number", "date"),
            listOf(
                TextActionParameter("column", "Column", "1", TextParameterKind.INTEGER, min = 1),
                TextActionParameter(
                    "kind", "Insert", "number", TextParameterKind.CHOICE, choices = listOf("number", "text", "date")
                ),
                TextActionParameter("start", "Start value or text", "1"),
                stepParameter,
                TextActionParameter("width", "Zero-pad width", "0", TextParameterKind.INTEGER, min = 0, max = 32),
                TextActionParameter("format", "Date format", "yyyy-MM-dd")
            ),
            span = Span.LINES
        ) { context ->
            val params = context.params
            val value = columnValue(
                params.choice("kind"), params.text("start"), params.int("step"), params.int("width"), params.text("format")
            )
            val position = params.int("column") - 1
            val block = LineBlock.of(context.segment)
            val lines = block.lines.mapIndexed { index, line ->
                val insert = value(index)
                if (line.length >= position) {
                    line.substring(0, position) + insert + line.substring(position)
                } else {
                    line.padEnd(position) + insert
                }
            }
            context.replaceSegment(block.with(lines))
        }
    )

    private fun linesOf(context: SearchContext): List<String> =
        context.segment.let { if (it.isEmpty()) emptyList() else LineBlock.of(it).lines }

    private val wordPattern = Pattern.compile("[\\p{L}\\p{N}_]+(?:['\u2019-][\\p{L}\\p{N}_]+)*")
    private val topWords = TextActionParameter("top", "Show top", "20", TextParameterKind.INTEGER, min = 1, max = 1000)

    private fun words(context: SearchContext): List<String> {
        val matcher = TextSearch.regionMatcher(context.text, wordPattern, context.start, context.end)
        val out = ArrayList<String>()
        while (matcher.find()) out.add(matcher.group())
        return out
    }

    private val statisticsActions: List<TextAction> = listOf(
        searchAction("stats.characters", statistics, "Character Count", "Count characters", listOf("length", "count"), span = Span.EXACT) { context ->
            val segment = context.segment
            "Characters: ${segment.codePointCount(0, segment.length)}\n" +
                "Characters without whitespace: ${segment.codePoints().filter { !Character.isWhitespace(it) }.count()}"
        },
        searchAction("stats.words", statistics, "Word Count", "Count words", listOf("count"), span = Span.EXACT) { context ->
            "Words: ${words(context).size}"
        },
        searchAction("stats.lines", statistics, "Line Count", "Count lines", listOf("count"), span = Span.EXACT) { context ->
            "Lines: ${linesOf(context).size}"
        },
        searchAction(
            "stats.bytes", statistics, "Byte Count", "Count the bytes in a charset", listOf("size", "charset"),
            listOf(CHARSET_PARAMETER), span = Span.EXACT
        ) { context ->
            val charset = context.params.charset()
            "Bytes in ${charset.name()}: ${TextCodecs.encodeStrict(context.segment, charset).size}"
        },
        searchAction("stats.line.average", statistics, "Average Line Length", "Average characters per line", listOf("mean"), span = Span.EXACT) { context ->
            val lines = linesOf(context)
            val average = if (lines.isEmpty()) 0.0 else lines.sumOf { it.length }.toDouble() / lines.size
            "Average line length: ${String.format(Locale.ROOT, "%.2f", average)}"
        },
        searchAction("stats.line.longest", statistics, "Longest Line", "Find the longest line", listOf("maximum"), span = Span.EXACT) { context ->
            val lines = linesOf(context)
            val longest = lines.withIndex().maxByOrNull { it.value.length }
            if (longest == null) "No lines" else "Line ${longest.index + 1} (${longest.value.length} characters): ${longest.value}"
        },
        searchAction(
            "stats.word.frequency", statistics, "Word Frequency", "Count how often each word occurs", listOf("histogram", "top"),
            listOf(topWords),
            span = Span.EXACT
        ) { context ->
            words(context).groupingBy { it.lowercase() }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(context.params.int("top"))
                .joinToString("\n") { "${it.value}\t${it.key}" }
        }
    )

    private val allStatistics = searchAction(
        "stats.all", statistics, "All Statistics", "Compute all text statistics together",
        listOf("count", "characters", "words", "lines", "bytes", "frequency"),
        listOf(CHARSET_PARAMETER, topWords), span = Span.EXACT
    ) { context ->
        val parameters = mapOf("charset" to context.params.charset().name(), "top" to context.params.int("top").toString())
        val input = context.segment
        statisticsActions.joinToString("\n\n") { action ->
            "${action.name}\n${action.apply(input, null, parameters).output}"
        }
    }

    val all: List<TextAction> = searchActions + markActions + extractionActions + selectionActions + listOf(allStatistics) + statisticsActions

    fun catalog(): TextActionCatalog = TextActionCatalog(all)
}
