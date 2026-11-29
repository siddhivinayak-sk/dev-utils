package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class RegexCasesTest {
    private val tool = RegexTool()

    private fun request(text: String, options: Map<String, String>): UtilityRequest =
        UtilityRequest(text.toByteArray(), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(text: String, options: Map<String, String>): UtilityResult = tool.run(request(text, options))

    private fun output(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun spans(result: UtilityResult): List<Span> = output(result).lines().mapNotNull { line ->
        MATCH_LINE.matcher(line).takeIf { it.lookingAt() }?.let { matcher ->
            Span(matcher.group(1).toInt(), matcher.group(2).toInt(), matcher.group(3).toInt(), matcher.group(4).toInt())
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("matchCases")
    fun matchesReportHalfOpenOffsetsAndLineColumns(case: MatchCase) {
        val result = run(case.input, mapOf(RegexTool.OPTION_PATTERN to case.pattern) + case.options)
        assertEquals(case.expected, spans(result))
        assertEquals(case.expected.size.toString(), result.details[RegexTool.DETAIL_MATCH_COUNT])
        assertEquals("false", result.details[RegexTool.DETAIL_TRUNCATED])
        assertEquals(case.input.length.toString(), result.details[RegexTool.DETAIL_INPUT_CHARACTERS])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("groupCases")
    fun firstMatchListsEveryNumberedAndNamedGroup(case: GroupCase) {
        val result = run(case.input, mapOf(RegexTool.OPTION_PATTERN to case.pattern))
        val groups = output(result).lines().drop(1).takeWhile { it.startsWith("  Group") }.map { it.trim() }
        assertEquals(case.groups, groups)
        assertEquals(case.groups.size.toString(), result.details[RegexTool.DETAIL_GROUP_COUNT])
        assertEquals(case.named, result.details[RegexTool.DETAIL_NAMED_GROUPS])
        val declared = Pattern.compile(case.pattern).namedGroups().entries.sortedBy { it.value }.map { it.key }
        assertEquals(case.named, declared.joinToString(", "))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("flagCases")
    fun eachFlagToggleChangesTheMatches(case: FlagCase) {
        val options = mapOf(RegexTool.OPTION_PATTERN to case.pattern) + case.base
        val before = run(case.input, options)
        val after = run(case.input, options + (case.option to "true"))
        assertEquals(case.before.toString(), before.details[RegexTool.DETAIL_MATCH_COUNT])
        assertEquals(case.after.toString(), after.details[RegexTool.DETAIL_MATCH_COUNT])
        assertEquals(case.flags, after.details[RegexTool.DETAIL_FLAGS])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("replaceCases")
    fun replaceModeExpandsReferencesAndCountsReplacements(case: ReplaceCase) {
        val options = mapOf(
            RegexTool.OPTION_PATTERN to case.pattern,
            RegexTool.OPTION_MODE to RegexTool.MODE_REPLACE,
            RegexTool.OPTION_REPLACEMENT to case.replacement,
            RegexTool.OPTION_GLOBAL to case.global.toString()
        )
        assertEquals(emptyList(), tool.validate(request(case.input, options)))
        val result = run(case.input, options)
        assertEquals(case.expected, output(result))
        assertEquals(case.count.toString(), result.details[RegexTool.DETAIL_REPLACEMENT_COUNT])
        assertEquals(case.count == 0, result.warnings.contains(NO_MATCH_WARNING), result.warnings.toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidReplacementCases")
    fun invalidReplacementIsReportedByValidateAndRun(case: InvalidReplacementCase) {
        val options = mapOf(
            RegexTool.OPTION_PATTERN to case.pattern,
            RegexTool.OPTION_MODE to RegexTool.MODE_REPLACE,
            RegexTool.OPTION_REPLACEMENT to case.replacement
        )
        val finding = tool.validate(request("a", options)).single()
        assertEquals(RegexTool.OPTION_REPLACEMENT, finding.optionKey)
        assertEquals(case.reason, finding.reason)
        assertNull(finding.position)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request("a", options)) }
        assertEquals(case.reason, failure.message)
        assertEquals(emptyList(), tool.validate(request("a", options + (RegexTool.OPTION_MODE to RegexTool.MODE_MATCH))))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPatternCases")
    fun invalidPatternReportsExactReasonAndPosition(case: InvalidPatternCase) {
        val options = mapOf(RegexTool.OPTION_PATTERN to case.pattern)
        val finding = tool.validate(request("text", options)).single()
        assertEquals(RegexTool.OPTION_PATTERN, finding.optionKey)
        assertEquals("the regular expression is not valid: ${case.description}", finding.reason)
        assertEquals(case.position, finding.position)
        assertEquals(emptyList(), finding.allowedValues)
        val failure = assertFailsWith<PatternSyntaxException> { tool.run(request("text", options)) }
        assertEquals(case.description, failure.description)
    }

    @Test
    fun unclosedQuoteIsALiteralToTheEndOfThePattern() {
        val options = mapOf(RegexTool.OPTION_PATTERN to "\\Qa.b(")
        assertEquals(emptyList(), tool.validate(request("x", options)))
        val result = run("axb( a.b(", options)
        assertEquals(listOf(Span(5, 9, 1, 6)), spans(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("libraryCases")
    fun libraryPatternMatchesPositiveAndRejectsNegative(case: LibraryCase) {
        val source = RegexPatternLibrary.patternFor(case.name)
        Pattern.compile(source.orEmpty())
        val options = mapOf(RegexTool.OPTION_LIBRARY to case.name)
        assertEquals(emptyList(), tool.validate(request(case.positive, options)))
        val positive = run(case.positive, options)
        assertEquals(source, positive.details[RegexTool.DETAIL_PATTERN])
        assertEquals("1", positive.details[RegexTool.DETAIL_MATCH_COUNT], output(positive))
        assertEquals(listOf(Span(0, case.positive.length, 1, 1)), spans(positive))
        val negative = run(case.negative, options)
        assertEquals("0", negative.details[RegexTool.DETAIL_MATCH_COUNT], output(negative))
        assertEquals("No matches.", output(negative))
    }

    @Test
    fun libraryCasesCoverEveryLibraryPattern() {
        assertEquals(RegexPatternLibrary.names.toSet(), libraryCases().map { it.name }.toSet())
        assertEquals(listOf(RegexTool.LIBRARY_NONE) + RegexPatternLibrary.names, RegexTool.LIBRARY_CHOICES)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("explainCases")
    fun explainerDescribesRepresentativeTokens(case: ExplainCase) {
        val groupCount = Pattern.compile(case.pattern, case.flags).matcher("").groupCount()
        val steps = RegexExplainer.explain(case.pattern, case.flags, groupCount)
        case.expected.forEach { (token, description) ->
            assertTrue(RegexExplanationStep(token, description) in steps, steps.toString())
        }
        assertTrue(steps.none { it.description.contains("does not describe") }, steps.toString())
    }

    data class Span(val start: Int, val end: Int, val line: Int, val column: Int)

    data class MatchCase(
        val label: String,
        val pattern: String,
        val input: String,
        val expected: List<Span>,
        val options: Map<String, String> = emptyMap()
    ) {
        override fun toString(): String = label
    }

    data class GroupCase(val label: String, val pattern: String, val input: String, val groups: List<String>, val named: String = "") {
        override fun toString(): String = label
    }

    data class FlagCase(
        val label: String,
        val option: String,
        val pattern: String,
        val input: String,
        val before: Int,
        val after: Int,
        val flags: String,
        val base: Map<String, String> = emptyMap()
    ) {
        override fun toString(): String = label
    }

    data class ReplaceCase(
        val label: String,
        val pattern: String,
        val input: String,
        val replacement: String,
        val expected: String,
        val count: Int,
        val global: Boolean = true
    ) {
        override fun toString(): String = label
    }

    data class InvalidReplacementCase(val label: String, val pattern: String, val replacement: String, val reason: String) {
        override fun toString(): String = label
    }

    data class InvalidPatternCase(val label: String, val pattern: String, val description: String, val position: TextPosition) {
        override fun toString(): String = label
    }

    data class LibraryCase(val name: String, val positive: String, val negative: String) {
        override fun toString(): String = name
    }

    data class ExplainCase(val label: String, val pattern: String, val expected: List<Pair<String, String>>, val flags: Int = 0) {
        override fun toString(): String = label
    }

    companion object {
        private val MATCH_LINE: Pattern = Pattern.compile("Match \\d+ at \\[(\\d+), (\\d+)\\), line (\\d+), column (\\d+): ")
        private const val NO_MATCH_WARNING = "The pattern did not match the input, so the text is unchanged."
        private const val EMOJI = "\uD83D\uDE00"
        private const val MULTILINE = RegexTool.OPTION_MULTILINE

        private fun group(number: Int, start: Int, end: Int, value: String): String = "Group $number at [$start, $end): \"$value\""

        private fun named(number: Int, name: String, start: Int, end: Int, value: String): String =
            "Group $number <$name> at [$start, $end): \"$value\""

        private fun unmatched(number: Int): String = "Group $number: did not take part in the match"

        private fun repeat(text: String): String = "Repeat the previous item $text"

        @JvmStatic
        fun matchCases(): List<MatchCase> = listOf(
            MatchCase(
                "digits on three LF lines",
                "\\d+",
                "a1\nbb22\nccc333",
                listOf(Span(1, 2, 1, 2), Span(5, 7, 2, 3), Span(11, 14, 3, 4))
            ),
            MatchCase(
                "CRLF counts CR as a column, LF starts the line",
                "x",
                "x\r\nx\r\n x",
                listOf(Span(0, 1, 1, 1), Span(3, 4, 2, 1), Span(7, 8, 3, 2))
            ),
            MatchCase(
                "multiline dollar stops before CRLF",
                "b$",
                "ab\r\ncb",
                listOf(Span(1, 2, 1, 2), Span(5, 6, 2, 2)),
                mapOf(MULTILINE to "true")
            ),
            MatchCase(
                "emoji before match shifts offsets by two UTF-16 units",
                "x",
                "${EMOJI}x${EMOJI}x",
                listOf(Span(2, 3, 1, 3), Span(5, 6, 1, 6))
            ),
            MatchCase("dot matches a whole surrogate pair", ".", "a$EMOJI", listOf(Span(0, 1, 1, 1), Span(1, 3, 1, 2))),
            MatchCase("emoji on second line", "x", "$EMOJI\n${EMOJI}x", listOf(Span(5, 6, 2, 3))),
            MatchCase("caret is one empty match", "^", "ab", listOf(Span(0, 0, 1, 1))),
            MatchCase(
                "multiline caret skips the end after a final LF",
                "^",
                "a\nb\n",
                listOf(Span(0, 0, 1, 1), Span(2, 2, 2, 1)),
                mapOf(MULTILINE to "true")
            ),
            MatchCase("dollar before final LF and at end", "$", "ab\n", listOf(Span(2, 2, 1, 3), Span(3, 3, 2, 1))),
            MatchCase(
                "word boundaries are empty matches",
                "\\b",
                "ab cd",
                listOf(Span(0, 0, 1, 1), Span(2, 2, 1, 3), Span(3, 3, 1, 4), Span(5, 5, 1, 6))
            ),
            MatchCase(
                "star yields empty matches around a run",
                "a*",
                "baa",
                listOf(Span(0, 0, 1, 1), Span(1, 3, 1, 2), Span(3, 3, 1, 4))
            ),
            MatchCase("overlapping attempts do not overlap", "aa", "aaaa", listOf(Span(0, 2, 1, 1), Span(2, 4, 1, 3))),
            MatchCase(
                "lookahead finds overlapping positions",
                "(?=aa)",
                "aaaa",
                listOf(Span(0, 0, 1, 1), Span(1, 1, 1, 2), Span(2, 2, 1, 3))
            ),
            MatchCase("lazy quantifier stops early", "<.+?>", "<a><b>", listOf(Span(0, 3, 1, 1), Span(3, 6, 1, 4))),
            MatchCase("no match lists nothing", "z", "abc", emptyList())
        )

        @JvmStatic
        fun groupCases(): List<GroupCase> = listOf(
            GroupCase("numbered", "(\\w+)@(\\w+)", "me@host", listOf(group(1, 0, 2, "me"), group(2, 3, 7, "host"))),
            GroupCase("optional unmatched", "a(b)?c", "ac", listOf(unmatched(1))),
            GroupCase(
                "nested numbered",
                "((a)(b(c)))",
                "abc",
                listOf(group(1, 0, 3, "abc"), group(2, 0, 1, "a"), group(3, 1, 3, "bc"), group(4, 2, 3, "c"))
            ),
            GroupCase(
                "named",
                "(?<user>\\w+)@(?<host>\\w+)",
                "me@host",
                listOf(named(1, "user", 0, 2, "me"), named(2, "host", 3, 7, "host")),
                "user, host"
            ),
            GroupCase("named optional unmatched", "x(?<tail>y)?", "x", listOf("Group 1 <tail>: did not take part in the match"), "tail"),
            GroupCase(
                "nested named and numbered",
                "(?<outer>a(b)(?<inner>c))",
                "abc",
                listOf(named(1, "outer", 0, 3, "abc"), group(2, 1, 2, "b"), named(3, "inner", 2, 3, "c")),
                "outer, inner"
            ),
            GroupCase("non-capturing group is not counted", "(?:a)(b)", "ab", listOf(group(1, 1, 2, "b"))),
            GroupCase("alternation leaves one side unmatched", "(a)|(b)", "b", listOf(unmatched(1), group(2, 0, 1, "b"))),
            GroupCase("empty group", "a()b", "ab", listOf(group(1, 1, 1, ""))),
            GroupCase("repeated group keeps last iteration", "(\\d)+", "123", listOf(group(1, 2, 3, "3"))),
            GroupCase("group inside lookahead", "a(?=(b))", "ab", listOf(group(1, 1, 2, "b"))),
            GroupCase("emoji group spans two units", "($EMOJI)(x)", "a${EMOJI}x", listOf(group(1, 1, 3, EMOJI), group(2, 3, 4, "x")))
        )

        @JvmStatic
        fun flagCases(): List<FlagCase> = listOf(
            FlagCase("case-insensitive", RegexTool.OPTION_CASE_INSENSITIVE, "abc", "ABC abc", 1, 2, "CASE_INSENSITIVE"),
            FlagCase("multiline", MULTILINE, "^x", "x\nx", 1, 2, "MULTILINE"),
            FlagCase("dot-all", RegexTool.OPTION_DOTALL, "a.b", "a\nb", 0, 1, "DOTALL"),
            FlagCase("comments", RegexTool.OPTION_COMMENTS, "a b # note", "ab", 0, 1, "COMMENTS"),
            FlagCase(
                "unicode case with case-insensitive",
                RegexTool.OPTION_UNICODE_CASE,
                "\u00e9",
                "\u00c9",
                0,
                1,
                "CASE_INSENSITIVE, UNICODE_CASE",
                mapOf(RegexTool.OPTION_CASE_INSENSITIVE to "true")
            ),
            FlagCase(
                "unicode character class",
                RegexTool.OPTION_UNICODE_CHARACTER_CLASS,
                "^\\w+$",
                "caf\u00e9",
                0,
                1,
                "UNICODE_CHARACTER_CLASS"
            ),
            FlagCase("literal", RegexTool.OPTION_LITERAL, "a.b", "a.b axb", 2, 1, "LITERAL")
        )

        @JvmStatic
        fun replaceCases(): List<ReplaceCase> = listOf(
            ReplaceCase("numbered references", "(\\w+)@(\\w+)", "a@b c@d", "\$2@\$1", "b@a d@c", 2),
            ReplaceCase("named references", "(?<k>\\w+)=(?<v>\\w+)", "x=1;y=2", "\${v}=\${k}", "1=x;2=y", 2),
            ReplaceCase("whole match reference", "\\d+", "a1b22", "[\$0]", "a[1]b[22]", 2),
            ReplaceCase("escaped dollar is literal", "\\d", "a1b2", "\\\$", "a\$b\$", 2),
            ReplaceCase("escaped backslash is literal", "-", "a-b", "\\\\", "a\\b", 1),
            ReplaceCase("global off replaces first only", "\\d", "1 2 3", "#", "# 2 3", 1, false),
            ReplaceCase("global on replaces every match", "\\d", "1 2 3", "#", "# # #", 3),
            ReplaceCase("no match leaves text unchanged", "z", "abc", "q", "abc", 0),
            ReplaceCase("empty matches are replaced", "\\b", "ab cd", "|", "|ab| |cd|", 4),
            ReplaceCase("surrogate pair group", "($EMOJI)", "a${EMOJI}b", "<\$1>", "a<$EMOJI>b", 1),
            ReplaceCase("empty replacement deletes", "\\s+", "a  b\tc", "", "abc", 2),
            ReplaceCase("extra digit after the last group is literal", "(a)", "a", "\$12", "a2", 1),
            ReplaceCase("mixed named and numbered", "(?<d>\\d)(x)", "1x", "\$2\${d}\$0", "x11x", 1)
        )

        @JvmStatic
        fun invalidReplacementCases(): List<InvalidReplacementCase> = listOf(
            InvalidReplacementCase(
                "group above the count",
                "(a)",
                "\$9",
                "the replacement refers to group 9, but the pattern has 1 groups"
            ),
            InvalidReplacementCase(
                "group with no groups",
                "a",
                "x\$1",
                "the replacement refers to group 1, but the pattern has 0 groups"
            ),
            InvalidReplacementCase(
                "missing named group",
                "(?<x>a)",
                "\${missing}",
                "the replacement refers to the group named \"missing\", which the pattern does not define"
            ),
            InvalidReplacementCase(
                "trailing backslash",
                "a",
                "x\\",
                "the backslash at offset 1 of the replacement must be followed by the character to insert"
            ),
            InvalidReplacementCase(
                "bare trailing dollar",
                "a",
                "x\$",
                "the \$ at offset 1 of the replacement must be followed by a group number or by {name}"
            ),
            InvalidReplacementCase(
                "dollar before a letter",
                "a",
                "\$x",
                "the \$ at offset 0 of the replacement must be followed by a group number or by {name}"
            ),
            InvalidReplacementCase(
                "unclosed named reference",
                "(?<x>a)",
                "-\${x",
                "the named group reference at offset 1 of the replacement must end with a closing brace"
            )
        )

        @JvmStatic
        fun invalidPatternCases(): List<InvalidPatternCase> = listOf(
            InvalidPatternCase("unclosed group", "(ab", "Unclosed group", TextPosition(1, 4)),
            InvalidPatternCase("unclosed group on line two", "a\n(b", "Unclosed group", TextPosition(2, 3)),
            InvalidPatternCase("unclosed class", "[ab", "Unclosed character class", TextPosition(1, 3)),
            InvalidPatternCase("dangling star", "*a", "Dangling meta character '*'", TextPosition(1, 1)),
            InvalidPatternCase("dangling plus", "+", "Dangling meta character '+'", TextPosition(1, 1)),
            InvalidPatternCase("reversed repetition range", "a{2,1}", "Illegal repetition range", TextPosition(1, 6)),
            InvalidPatternCase("unclosed repetition", "a{", "Illegal repetition", TextPosition(1, 3)),
            InvalidPatternCase(
                "k escape without angle bracket",
                "\\kx",
                "\\k is not followed by '<' for named capturing group",
                TextPosition(1, 3)
            ),
            InvalidPatternCase("unknown named group", "\\k<x>", "named capturing group <x> does not exist", TextPosition(1, 5)),
            InvalidPatternCase("unsupported escape", "\\y", "Illegal/unsupported escape sequence", TextPosition(1, 2)),
            InvalidPatternCase("unmatched closing parenthesis", "a)", "Unmatched closing ')'", TextPosition(1, 1)),
            InvalidPatternCase("reversed character range", "[z-a]", "Illegal character range", TextPosition(1, 4)),
            InvalidPatternCase(
                "duplicate group name",
                "(?<n>a)(?<n>b)",
                "Named capturing group <n> is already defined",
                TextPosition(1, 12)
            ),
            InvalidPatternCase(
                "group name starting with a digit",
                "(?<1a>x)",
                "capturing group name does not start with a Latin letter",
                TextPosition(1, 4)
            ),
            InvalidPatternCase("unknown property", "\\p{Foo}", "Unknown character property name {Foo}", TextPosition(1, 7)),
            InvalidPatternCase("trailing backslash", "x\\", "Unescaped trailing backslash", TextPosition(1, 3)),
            InvalidPatternCase("unknown inline modifier", "(?", "Unknown inline modifier", TextPosition(1, 3)),
            InvalidPatternCase("code point too big", "\\x{110000}", "Hexadecimal codepoint is too big", TextPosition(1, 9))
        )

        @JvmStatic
        fun libraryCases(): List<LibraryCase> = listOf(
            LibraryCase("EMAIL", "dev.team+qa@example.co.uk", "user@localhost"),
            LibraryCase("URL", "https://example.com:8080/path?q=1#top", "ftp://example.com"),
            LibraryCase("IPV4", "192.168.0.255", "1.2.3"),
            LibraryCase("IPV6", "2001:db8:85a3:0:0:8a2e:370:7334", "no colons here"),
            LibraryCase("UUID", "123e4567-e89b-12d3-a456-426614174000", "123e4567-e89b-12d3-a456-42661417400"),
            LibraryCase("ISO_DATE", "2024-02-29", "2024-13-01"),
            LibraryCase("ISO_DATE_TIME", "2024-02-29T23:59:58.123+05:30", "2024-02-29 23:59"),
            LibraryCase("NUMBER", "-12.5e+3", "abc"),
            LibraryCase("INTEGER", "+42", "forty-two"),
            LibraryCase("HEX_COLOR", "#1a2B3c", "#12345"),
            LibraryCase("MAC_ADDRESS", "00:1A:2b:3C:4d:5E", "00:1A:2b:3C:4d"),
            LibraryCase("HOSTNAME", "api.example.com", "localhost"),
            LibraryCase("SEMVER", "1.2.3-rc.1+build.5", "1.2")
        )

        @JvmStatic
        fun explainCases(): List<ExplainCase> = listOf(
            ExplainCase(
                "input anchors",
                "^a$",
                listOf(
                    "^" to "Start of the input",
                    "a" to "The literal text \"a\"",
                    "$" to "End of the input, or just before a final line break"
                )
            ),
            ExplainCase("line anchors", "^$", listOf("^" to "Start of a line", "$" to "End of a line"), Pattern.MULTILINE),
            ExplainCase(
                "boundary escapes",
                "\\A\\G\\bx\\B\\Z\\z",
                listOf(
                    "\\A" to "Start of the input",
                    "\\G" to "The end of the previous match",
                    "\\b" to "A word boundary",
                    "\\B" to "A position that is not a word boundary",
                    "\\Z" to "End of the input, or just before a final line break",
                    "\\z" to "End of the input"
                )
            ),
            ExplainCase(
                "character classes",
                "[a-z][^0-9]\\d\\W",
                listOf(
                    "[a-z]" to "Any one character from the set a-z",
                    "[^0-9]" to "Any one character not in the set 0-9",
                    "\\d" to "A digit",
                    "\\W" to "Any character that is not a word character"
                )
            ),
            ExplainCase("dot", ".", listOf("." to "Any character except a line break")),
            ExplainCase("dot-all dot", ".", listOf("." to "Any character, including line breaks"), Pattern.DOTALL),
            ExplainCase(
                "greedy quantifiers",
                "a*b+c?",
                listOf(
                    "a" to "The literal text \"a\"",
                    "*" to repeat("zero or more times, as many times as possible"),
                    "+" to repeat("one or more times, as many times as possible"),
                    "?" to repeat("zero or one time, as many times as possible")
                )
            ),
            ExplainCase(
                "lazy quantifiers",
                "a*?b{2}?c{1,3}?",
                listOf(
                    "*?" to repeat("zero or more times, as few times as possible"),
                    "{2}?" to repeat("exactly 2 times, as few times as possible"),
                    "{1,3}?" to repeat("between 1 and 3 times, as few times as possible")
                )
            ),
            ExplainCase(
                "possessive quantifiers",
                "a++b?+c{2,}+",
                listOf(
                    "++" to repeat("one or more times, as many times as possible without giving any back"),
                    "?+" to repeat("zero or one time, as many times as possible without giving any back"),
                    "{2,}+" to repeat("at least 2 times, as many times as possible without giving any back")
                )
            ),
            ExplainCase(
                "lookarounds",
                "(?=a)(?!b)(?<=c)(?<!d)",
                listOf(
                    "(?=" to "Start of a lookahead: the following must match here, without consuming text",
                    "(?!" to "Start of a negative lookahead: the following must not match here",
                    "(?<=" to "Start of a lookbehind: the following must match just before this point",
                    "(?<!" to "Start of a negative lookbehind: the following must not match just before this point",
                    ")" to "End of the group"
                )
            ),
            ExplainCase(
                "numbered backreferences",
                "(a)(b)\\2\\1",
                listOf(
                    "(" to "Start of capture group 2",
                    "\\2" to "The same text that group 2 matched",
                    "\\1" to "The same text that group 1 matched"
                )
            ),
            ExplainCase(
                "backreference stops at the group count",
                "(a)\\10",
                listOf("\\1" to "The same text that group 1 matched", "0" to "The literal text \"0\"")
            ),
            ExplainCase(
                "named backreference",
                "(?<w>a)\\k<w>",
                listOf(
                    "(?<w>" to "Start of the capture group named \"w\" (group 1)",
                    "\\k<w>" to "The same text that the group named \"w\" matched"
                )
            ),
            ExplainCase(
                "inline flags",
                "(?i)a(?-s:b)",
                listOf(
                    "(?i)" to "Turn the inline flags \"i\" on or off for the rest of the enclosing group",
                    "(?-s:" to "Start of a non-capturing group with the inline flags \"-s\""
                )
            ),
            ExplainCase(
                "non-capturing, alternation and atomic",
                "(?:a|b)(?>c)",
                listOf(
                    "(?:" to "Start of a non-capturing group",
                    "|" to "Or: match the expression before or the expression after",
                    "(?>" to "Start of an atomic group: once it matches, it is not backtracked into"
                )
            ),
            ExplainCase(
                "character escapes",
                "\\t\\n\\x41\\u00e9",
                listOf(
                    "\\t" to "A tab character",
                    "\\n" to "A line feed character",
                    "\\x41" to "The character \"A\" (U+0041)",
                    "\\u00e9" to "The character \"\u00e9\" (U+00E9)"
                )
            ),
            ExplainCase("escaped metacharacter joins the literal", "a\\.b", listOf("a\\.b" to "The literal text \"a.b\"")),
            ExplainCase(
                "properties",
                "\\p{Lu}\\P{N}",
                listOf(
                    "\\p{Lu}" to "A character with the property or class Lu",
                    "\\P{N}" to "A character without the property or class N"
                )
            ),
            ExplainCase(
                "literal flag",
                "a.b",
                listOf("a.b" to "The whole pattern is matched as the literal text \"a.b\""),
                Pattern.LITERAL
            )
        )
    }
}
