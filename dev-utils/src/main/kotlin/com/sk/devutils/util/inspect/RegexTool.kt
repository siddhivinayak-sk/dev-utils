package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

class RegexTool : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.regex.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.regex.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.TextField(
                OPTION_PATTERN,
                label(OPTION_PATTERN),
                "",
                false,
                visibleWhen = OptionCondition.Equals(OPTION_LIBRARY, LIBRARY_NONE)
            ),
            UtilityOption.Choice(OPTION_LIBRARY, label(OPTION_LIBRARY), LIBRARY_CHOICES, LIBRARY_NONE),
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, MODE_MATCH),
            UtilityOption.TextField(
                OPTION_REPLACEMENT,
                label(OPTION_REPLACEMENT),
                "",
                false,
                visibleWhen = OptionCondition.Equals(OPTION_MODE, MODE_REPLACE)
            ),
            UtilityOption.Toggle(OPTION_GLOBAL, label(OPTION_GLOBAL), true)
        ) + FLAGS.map { UtilityOption.Toggle(it.option, label(it.option), false) } + listOf(
            UtilityOption.Toggle(OPTION_EXPLAIN, label(OPTION_EXPLAIN), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true
    )

    private class RegexFlag(val option: String, val bit: Int, val name: String)

    private class Settings(
        val source: String,
        val library: String,
        val flags: Int,
        val flagNames: List<String>,
        val mode: String,
        val replacement: String,
        val global: Boolean,
        val explain: Boolean
    )

    private class GroupRecord(val number: Int, val name: String?, val start: Int, val end: Int)

    private class MatchRecord(
        val start: Int,
        val end: Int,
        val position: TextPosition,
        val groups: List<GroupRecord>
    )

    private class Scan(
        val records: List<MatchRecord>,
        val truncated: Boolean,
        val replacementCount: Int,
        val replaced: String?
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        if (settings.source.isEmpty()) {
            return listOf(UtilityFinding(OPTION_PATTERN, Messages.text("option.invalid.required"), emptyList(), null))
        }
        val pattern = try {
            compile(settings)
        } catch (invalid: PatternSyntaxException) {
            return listOf(patternFinding(settings.source, invalid))
        }
        if (settings.mode != MODE_REPLACE) return emptyList()
        val problem = replacementProblem(settings.replacement, pattern) ?: return emptyList()
        return listOf(UtilityFinding(OPTION_REPLACEMENT, problem, emptyList(), null))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val settings = settingsOf(request.options)
        require(settings.source.isNotEmpty()) { Messages.text("option.invalid.required") }
        val pattern = compile(settings)
        if (settings.mode == MODE_REPLACE) {
            replacementProblem(settings.replacement, pattern)?.let { throw IllegalArgumentException(it) }
        }
        checkCancelled(request.cancellation)
        val text = decode(request.input, request.charset)
        val scan = try {
            scan(pattern, text, settings, request.cancellation)
        } catch (overflow: StackOverflowError) {
            throw RegexStackExhaustedError(overflow)
        }
        checkCancelled(request.cancellation)
        val groupCount = pattern.matcher("").groupCount()
        val explanation = if (settings.explain) explanationLines(settings, groupCount) else emptyList()
        val output = scan.replaced ?: matchListing(text, scan, explanation)
        val warnings = mutableListOf<String>()
        if (scan.truncated) warnings += Messages.text("utility.regex.warning.truncated", MATCH_LIMIT.toString())
        if (settings.mode == MODE_REPLACE && scan.replacementCount == 0) {
            warnings += Messages.text("utility.regex.warning.noMatch")
        }
        val details = details(settings, pattern, groupCount, text, scan, explanation)
        val preview = preview(text, scan, explanation)
        return UtilityResult(encode(output, request.charset), SyntaxStyle.NONE, details, warnings, preview)
    }

    override fun supportsStreaming(): Boolean = false

    private fun compile(settings: Settings): Pattern =
        try {
            Pattern.compile(settings.source, settings.flags)
        } catch (overflow: StackOverflowError) {
            throw RegexStackExhaustedError(overflow)
        }

    private fun scan(pattern: Pattern, text: String, settings: Settings, cancellation: CancellationToken): Scan {
        val matcher = pattern.matcher(RegexGuard.guard(text, null, cancellation))
        val names = pattern.namedGroups().entries.associate { (name, number) -> number to name }
        val buffer = if (settings.mode == MODE_REPLACE) StringBuilder(text.length) else null
        val tracker = RegexLineTracker(text)
        val records = ArrayList<MatchRecord>()
        var truncated = false
        var replacements = 0
        while (matcher.find()) {
            if (records.size < MATCH_LIMIT) {
                records += record(matcher, names, tracker)
            } else {
                truncated = true
                if (buffer == null) break
            }
            if (buffer != null) {
                appendReplacement(matcher, buffer, settings.replacement)
                replacements++
            }
            if (!settings.global) break
        }
        buffer?.let { matcher.appendTail(it) }
        return Scan(records, truncated, replacements, buffer?.toString())
    }

    private fun appendReplacement(matcher: Matcher, buffer: StringBuilder, replacement: String) {
        try {
            matcher.appendReplacement(buffer, replacement)
        } catch (missing: IndexOutOfBoundsException) {
            throw IllegalArgumentException(missing.message, missing)
        }
    }

    private fun record(matcher: Matcher, names: Map<Int, String>, tracker: RegexLineTracker): MatchRecord {
        val groups = (1..matcher.groupCount()).map { number ->
            GroupRecord(number, names[number], matcher.start(number), matcher.end(number))
        }
        return MatchRecord(matcher.start(), matcher.end(), tracker.positionOf(matcher.start()), groups)
    }

    private fun matchListing(text: String, scan: Scan, explanation: List<String>): String {
        val lines = ArrayList<String>()
        scan.records.forEachIndexed { index, record ->
            lines += matchLine(index, record, text)
            record.groups.forEach { lines += INDENT + groupLine(it, text) }
        }
        if (scan.records.isEmpty()) lines += Messages.text("utility.regex.output.noMatch")
        if (explanation.isNotEmpty()) {
            lines += ""
            lines += Messages.text("utility.regex.output.explanation")
            explanation.forEach { lines += INDENT + it }
        }
        return lines.joinToString(LINE_FEED)
    }

    private fun matchLine(index: Int, record: MatchRecord, text: String): String = Messages.text(
        "utility.regex.output.match",
        (index + 1).toString(),
        record.start.toString(),
        record.end.toString(),
        record.position.line.toString(),
        record.position.column.toString(),
        display(text.substring(record.start, record.end))
    )

    private fun matchHeading(index: Int, record: MatchRecord): String = Messages.text(
        "utility.regex.preview.match",
        (index + 1).toString(),
        record.start.toString(),
        record.end.toString(),
        record.position.line.toString(),
        record.position.column.toString()
    )

    private fun groupLine(group: GroupRecord, text: String): String {
        val number = group.number.toString()
        if (group.start < 0) {
            return if (group.name == null) {
                Messages.text("utility.regex.output.groupUnmatched", number)
            } else {
                Messages.text("utility.regex.output.namedGroupUnmatched", number, group.name)
            }
        }
        val start = group.start.toString()
        val end = group.end.toString()
        val value = display(text.substring(group.start, group.end))
        return if (group.name == null) {
            Messages.text("utility.regex.output.group", number, start, end, value)
        } else {
            Messages.text("utility.regex.output.namedGroup", number, group.name, start, end, value)
        }
    }

    private fun explanationLines(settings: Settings, groupCount: Int): List<String> {
        val steps = RegexExplainer.explain(settings.source, settings.flags, groupCount)
        return steps.map { Messages.text("utility.regex.output.step", it.token, it.description) } +
            Messages.text("utility.regex.explain.limits")
    }

    private fun preview(text: String, scan: Scan, explanation: List<String>): PreviewModel? {
        val groups = LinkedHashMap<String, List<String>>()
        scan.records.take(PREVIEW_LIMIT).forEachIndexed { index, record ->
            val value = Messages.text("utility.regex.preview.value", display(text.substring(record.start, record.end)))
            groups[matchHeading(index, record)] = listOf(value) + record.groups.map { groupLine(it, text) }
        }
        if (explanation.isNotEmpty()) groups[Messages.text("utility.regex.preview.explanation")] = explanation
        return if (groups.isEmpty()) null else PreviewModel.GroupedLists(groups)
    }

    private fun details(
        settings: Settings,
        pattern: Pattern,
        groupCount: Int,
        text: String,
        scan: Scan,
        explanation: List<String>
    ): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_MODE to settings.mode,
            DETAIL_PATTERN to settings.source,
            DETAIL_LIBRARY to settings.library,
            DETAIL_FLAGS to settings.flagNames.joinToString(FLAG_SEPARATOR),
            DETAIL_GLOBAL to settings.global.toString(),
            DETAIL_GROUP_COUNT to groupCount.toString(),
            DETAIL_NAMED_GROUPS to pattern.namedGroups().entries.sortedBy { it.value }.joinToString(FLAG_SEPARATOR) { it.key },
            DETAIL_MATCH_COUNT to scan.records.size.toString(),
            DETAIL_TRUNCATED to scan.truncated.toString(),
            DETAIL_INPUT_CHARACTERS to text.length.toString()
        )
        if (settings.mode == MODE_REPLACE) details[DETAIL_REPLACEMENT_COUNT] = scan.replacementCount.toString()
        if (settings.explain) details[DETAIL_EXPLANATION_STEPS] = (explanation.size - 1).toString()
        return details
    }

    private fun replacementProblem(replacement: String, pattern: Pattern): String? {
        val groupCount = pattern.matcher("").groupCount()
        val names = pattern.namedGroups().keys
        var index = 0
        while (index < replacement.length) {
            when (replacement[index]) {
                '\\' -> {
                    if (index + 1 >= replacement.length) return replacementReason("escape", index)
                    index += 2
                }
                '$' -> {
                    val next = replacement.getOrNull(index + 1)
                    when {
                        next == '{' -> {
                            val close = replacement.indexOf('}', index + 2)
                            if (close < 0) return replacementReason("brace", index)
                            val name = replacement.substring(index + 2, close)
                            if (name !in names) return Messages.text("utility.regex.invalid.replacement.name", name)
                            index = close + 1
                        }
                        next != null && next in '0'..'9' -> {
                            val number = next - '0'
                            if (number > groupCount) {
                                return Messages.text(
                                    "utility.regex.invalid.replacement.group",
                                    number.toString(),
                                    groupCount.toString()
                                )
                            }
                            index += 2
                        }
                        else -> return replacementReason("reference", index)
                    }
                }
                else -> index++
            }
        }
        return null
    }

    private fun replacementReason(kind: String, offset: Int): String =
        Messages.text("utility.regex.invalid.replacement.$kind", offset.toString())

    private fun patternFinding(source: String, invalid: PatternSyntaxException): UtilityFinding {
        val position = if (invalid.index >= 0) positionAt(source, invalid.index) else null
        val reason = Messages.text("utility.regex.invalid.pattern", invalid.description.orEmpty())
        return UtilityFinding(OPTION_PATTERN, reason, emptyList(), position)
    }

    private fun positionAt(text: String, offset: Int): TextPosition = RegexLineTracker(text).positionOf(offset)

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { optionFinding(it, options[it.key]) }

    private fun optionFinding(option: UtilityOption, value: String?): UtilityFinding? {
        if (value == null) return null
        return when (option) {
            is UtilityOption.Choice ->
                if (value in option.values) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
                }
            is UtilityOption.Toggle ->
                if (value == TRUE_VALUE || value == FALSE_VALUE) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE_VALUE, FALSE_VALUE), null)
                }
            is UtilityOption.IntRange, is UtilityOption.TextField, is UtilityOption.Charset, is UtilityOption.MultiChoice -> null
        }
    }

    private fun settingsOf(options: Map<String, String>): Settings {
        val library = options[OPTION_LIBRARY] ?: LIBRARY_NONE
        val source = if (library == LIBRARY_NONE) {
            options[OPTION_PATTERN].orEmpty()
        } else {
            RegexPatternLibrary.patternFor(library).orEmpty()
        }
        val enabled = FLAGS.filter { options[it.option] == TRUE_VALUE }
        return Settings(
            source = source,
            library = library,
            flags = enabled.fold(0) { bits, flag -> bits or flag.bit },
            flagNames = enabled.map { it.name },
            mode = options[OPTION_MODE] ?: MODE_MATCH,
            replacement = options[OPTION_REPLACEMENT].orEmpty(),
            global = options[OPTION_GLOBAL] != FALSE_VALUE,
            explain = options[OPTION_EXPLAIN] == TRUE_VALUE
        )
    }

    private fun display(value: String): String =
        QUOTE + value.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + QUOTE

    private fun decode(bytes: ByteArray, charset: Charset): String {
        val text = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        return text.removePrefix(BYTE_ORDER_MARK)
    }

    private fun encode(text: String, charset: Charset): ByteArray {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw RegexCancelledException()
    }

    companion object {
        const val ID = "regex"
        const val OPTION_PATTERN = "pattern"
        const val OPTION_LIBRARY = "library"
        const val OPTION_MODE = "mode"
        const val OPTION_REPLACEMENT = "replacement"
        const val OPTION_GLOBAL = "global"
        const val OPTION_CASE_INSENSITIVE = "caseInsensitive"
        const val OPTION_MULTILINE = "multiline"
        const val OPTION_DOTALL = "dotAll"
        const val OPTION_COMMENTS = "comments"
        const val OPTION_UNICODE_CASE = "unicodeCase"
        const val OPTION_UNICODE_CHARACTER_CLASS = "unicodeCharacterClass"
        const val OPTION_LITERAL = "literal"
        const val OPTION_EXPLAIN = "explain"
        const val MODE_MATCH = "MATCH"
        const val MODE_REPLACE = "REPLACE"
        const val LIBRARY_NONE = "NONE"
        const val MATCH_LIMIT = 100_000
        const val PREVIEW_LIMIT = 1_000
        const val DETAIL_MODE = "mode"
        const val DETAIL_PATTERN = "pattern"
        const val DETAIL_LIBRARY = "library"
        const val DETAIL_FLAGS = "flags"
        const val DETAIL_GLOBAL = "global"
        const val DETAIL_GROUP_COUNT = "groupCount"
        const val DETAIL_NAMED_GROUPS = "namedGroups"
        const val DETAIL_MATCH_COUNT = "matchCount"
        const val DETAIL_TRUNCATED = "truncated"
        const val DETAIL_INPUT_CHARACTERS = "inputCharacters"
        const val DETAIL_REPLACEMENT_COUNT = "replacementCount"
        const val DETAIL_EXPLANATION_STEPS = "explanationSteps"
        val MODES: List<String> = listOf(MODE_MATCH, MODE_REPLACE)
        val LIBRARY_CHOICES: List<String> = listOf(LIBRARY_NONE) + RegexPatternLibrary.names
        private const val TRUE_VALUE = "true"
        private const val FALSE_VALUE = "false"
        private const val LINE_FEED = "\n"
        private const val INDENT = "  "
        private const val QUOTE = "\""
        private const val FLAG_SEPARATOR = ", "
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private val FLAGS: List<RegexFlag> = listOf(
            RegexFlag(OPTION_CASE_INSENSITIVE, Pattern.CASE_INSENSITIVE, "CASE_INSENSITIVE"),
            RegexFlag(OPTION_MULTILINE, Pattern.MULTILINE, "MULTILINE"),
            RegexFlag(OPTION_DOTALL, Pattern.DOTALL, "DOTALL"),
            RegexFlag(OPTION_COMMENTS, Pattern.COMMENTS, "COMMENTS"),
            RegexFlag(OPTION_UNICODE_CASE, Pattern.UNICODE_CASE, "UNICODE_CASE"),
            RegexFlag(OPTION_UNICODE_CHARACTER_CLASS, Pattern.UNICODE_CHARACTER_CLASS, "UNICODE_CHARACTER_CLASS"),
            RegexFlag(OPTION_LITERAL, Pattern.LITERAL, "LITERAL")
        )
        private fun label(optionKey: String): String = Messages.text("utility.regex.option.$optionKey")
    }
}

private class RegexLineTracker(private val text: String) {
    private var offset = 0
    private var line = 1
    private var lineStart = 0

    fun positionOf(target: Int): TextPosition {
        val end = target.coerceIn(0, text.length)
        while (offset < end) {
            if (text[offset] == '\n') {
                line++
                lineStart = offset + 1
            }
            offset++
        }
        return TextPosition(line, end - lineStart + 1)
    }
}
