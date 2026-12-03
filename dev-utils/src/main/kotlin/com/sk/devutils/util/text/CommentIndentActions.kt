package com.sk.devutils.util.text

object CommentIndentActions {

    private val group = TextActionGroup.COMMENT_AND_INDENT

    private class Syntax(
        val linePrefix: String,
        val lineSuffix: String,
        val blockOpen: String?,
        val blockClose: String?
    )

    private val SYNTAXES = linkedMapOf(
        "c" to Syntax("// ", "", "/*", "*/"),
        "hash" to Syntax("# ", "", null, null),
        "sql" to Syntax("-- ", "", "/*", "*/"),
        "html" to Syntax("<!-- ", " -->", "<!--", "-->"),
        "python" to Syntax("# ", "", "\"\"\"", "\"\"\""),
        "lua" to Syntax("-- ", "", "--[[", "]]"),
        "batch" to Syntax("REM ", "", null, null)
    )

    private val syntaxParameter = TextActionParameter(
        "syntax", "Comment syntax", "c", TextParameterKind.CHOICE, SYNTAXES.keys.toList()
    )

    private val indentationParameters = listOf(
        TextActionParameter("indentation", "Indent with", "spaces", TextParameterKind.CHOICE, listOf("spaces", "tab")),
        TextActionParameter("size", "Spaces per level", "4", TextParameterKind.INTEGER, min = 1, max = 16)
    )

    private val levelsParameter = TextActionParameter("levels", "Levels", "1", TextParameterKind.INTEGER, min = 1, max = 20)

    private fun syntaxOf(params: ResolvedParams): Syntax = SYNTAXES.getValue(params.choice("syntax"))

    private fun unit(params: ResolvedParams): String =
        if (params.choice("indentation") == "tab") "\t" else " ".repeat(params.int("size"))

    private fun isCommented(line: String, syntax: Syntax): Boolean {
        val body = line.trimStart()
        val suffix = syntax.lineSuffix.trim()
        return body.startsWith(syntax.linePrefix.trim()) && (suffix.isEmpty() || body.trimEnd().endsWith(suffix))
    }

    private fun uncomment(line: String, syntax: Syntax): String {
        val indent = line.takeWhile { it.isWhitespace() }
        var body = line.substring(indent.length).removePrefix(syntax.linePrefix.trim())
        if (body.startsWith(" ")) body = body.substring(1)
        val suffix = syntax.lineSuffix.trim()
        if (suffix.isNotEmpty()) {
            body = body.trimEnd().removeSuffix(suffix)
            if (body.endsWith(" ")) body = body.dropLast(1)
        }
        return indent + body
    }

    private fun comment(line: String, syntax: Syntax): String {
        val indent = line.takeWhile { it.isWhitespace() }
        return indent + syntax.linePrefix + line.substring(indent.length) + syntax.lineSuffix
    }

    private fun countOf(text: String, chars: String): Int = text.count { it in chars }

    private fun autoIndent(lines: List<String>, unit: String): List<String> {
        var depth = 0
        return lines.map { raw ->
            val text = raw.trim()
            if (text.isEmpty()) {
                ""
            } else {
                val leadingClosers = text.takeWhile { it in ")]}" }.length
                val lineDepth = (depth - leadingClosers).coerceAtLeast(0)
                depth = (depth + countOf(text, "([{") - countOf(text, ")]}")).coerceAtLeast(0)
                unit.repeat(lineDepth) + text
            }
        }
    }

    val actions: List<TextAction> = listOf(
        lineAction(
            "comment.toggle", group, "Toggle Line Comment", "Comment the lines, or uncomment them when all are commented",
            listOf("line comment", "uncomment"), listOf(syntaxParameter)
        ) { lines, params ->
            val syntax = syntaxOf(params)
            val content = lines.filter { it.isNotBlank() }
            when {
                content.isEmpty() -> lines
                content.all { isCommented(it, syntax) } -> lines.map { if (it.isBlank()) it else uncomment(it, syntax) }
                else -> lines.map { if (it.isBlank()) it else comment(it, syntax) }
            }
        },
        action(
            "comment.block", group, "Block Comment", "Wrap the text in a block comment",
            listOf("block comment", "wrap"), listOf(syntaxParameter)
        ) { context ->
            val syntax = syntaxOf(context.params)
            val open = syntax.blockOpen
            val close = syntax.blockClose
            if (open == null || close == null) {
                throw TextActionInputException("This syntax has no block comment", parameter = "syntax")
            }
            val text = context.segment
            if (text.isBlank()) text else "$open $text $close"
        },
        action(
            "comment.remove", group, "Remove Comment", "Remove a surrounding block comment or the line comment marker of each line",
            listOf("uncomment", "strip"), listOf(syntaxParameter), span = Span.LINES
        ) { context ->
            val syntax = syntaxOf(context.params)
            val text = context.segment
            val open = syntax.blockOpen
            val close = syntax.blockClose
            val trimmed = text.trim()
            if (open != null && close != null && trimmed.length >= open.length + close.length &&
                trimmed.startsWith(open) && trimmed.endsWith(close)
            ) {
                val inner = trimmed.substring(open.length, trimmed.length - close.length)
                val before = text.substring(0, text.indexOf(trimmed))
                val after = text.substring(before.length + trimmed.length)
                before + inner.removePrefix(" ").removeSuffix(" ") + after
            } else {
                text.split('\n').joinToString("\n") { if (isCommented(it, syntax)) uncomment(it, syntax) else it }
            }
        },
        lineAction(
            "indent.add", group, "Indent", "Add one or more indentation levels to the lines",
            listOf("tab", "shift right"), indentationParameters + levelsParameter
        ) { lines, params ->
            val prefix = unit(params).repeat(params.int("levels"))
            lines.map { if (it.isBlank()) it else prefix + it }
        },
        lineAction(
            "indent.remove", group, "Outdent", "Remove one or more indentation levels from the lines",
            listOf("unindent", "shift left"), indentationParameters + levelsParameter
        ) { lines, params ->
            val size = params.int("size")
            lines.map { line ->
                var result = line
                repeat(params.int("levels")) {
                    result = when {
                        result.startsWith("\t") -> result.substring(1)
                        else -> result.drop(result.take(size).takeWhile { it == ' ' }.length)
                    }
                }
                result
            }
        },
        lineAction(
            "indent.auto", group, "Auto-indent", "Re-indent the lines by the nesting of brackets",
            listOf("format", "reindent", "braces"), indentationParameters
        ) { lines, params ->
            autoIndent(lines, unit(params))
        }
    )
}
