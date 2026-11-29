package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityLimitPolicy
import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RegexToolTest {
    private val tool = RegexTool()

    private fun request(
        text: String,
        options: Map<String, String>,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(text.toByteArray(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun run(text: String, options: Map<String, String>): UtilityResult = tool.run(request(text, options))

    private fun output(result: UtilityResult): String = String(result.output, Charsets.UTF_8)

    private fun cancelAfter(millis: Long): CancellationToken {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
        return object : CancellationToken {
            override val cancelled: Boolean
                get() = System.nanoTime() - deadline > 0
        }
    }

    @Test
    fun descriptorDeclaresTheRegexInspectionTool() {
        val descriptor = tool.descriptor
        assertEquals("regex", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        val keys = descriptor.options.map { it.key }
        assertTrue(keys.containsAll(listOf("pattern", "library", "mode", "replacement", "global", "explain")))
        assertTrue(keys.containsAll(listOf("caseInsensitive", "multiline", "dotAll", "comments", "unicodeCase")))
        assertTrue(keys.containsAll(listOf("unicodeCharacterClass", "literal")))
    }

    @Test
    fun listsMatchesWithOffsetsPositionsAndNumberedAndNamedGroups() {
        val result = run("a 2024-01\nb 2025-1", mapOf(RegexTool.OPTION_PATTERN to "(?<year>\\d{4})-(\\d{2})?"))
        val lines = output(result).lines()
        assertEquals("Match 1 at [2, 9), line 1, column 3: \"2024-01\"", lines[0])
        assertEquals("  Group 1 <year> at [2, 6): \"2024\"", lines[1])
        assertEquals("  Group 2 at [7, 9): \"01\"", lines[2])
        assertEquals("Match 2 at [12, 17), line 2, column 3: \"2025-\"", lines[3])
        assertEquals("  Group 2: did not take part in the match", lines[5])
        assertEquals("2", result.details[RegexTool.DETAIL_MATCH_COUNT])
        assertEquals("false", result.details[RegexTool.DETAIL_TRUNCATED])
        assertEquals("year", result.details[RegexTool.DETAIL_NAMED_GROUPS])
        val preview = assertIs<PreviewModel.GroupedLists>(result.preview)
        assertEquals(2, preview.groups.size)
        assertEquals("Matched text: \"2024-01\"", preview.groups.values.first().first())
    }

    @Test
    fun flagTogglesAndGlobalChangeTheMatches() {
        val base = mapOf(RegexTool.OPTION_PATTERN to "^cat")
        assertEquals("No matches.", output(run("Cat\ncat", base)))
        val flagged = run("Cat\ncat", base + mapOf(RegexTool.OPTION_CASE_INSENSITIVE to "true", RegexTool.OPTION_MULTILINE to "true"))
        assertEquals("2", flagged.details[RegexTool.DETAIL_MATCH_COUNT])
        assertEquals("CASE_INSENSITIVE, MULTILINE", flagged.details[RegexTool.DETAIL_FLAGS])
        val first = run("a a a", mapOf(RegexTool.OPTION_PATTERN to "a", RegexTool.OPTION_GLOBAL to "false"))
        assertEquals("1", first.details[RegexTool.DETAIL_MATCH_COUNT])
        val literal = run("a.b axb", mapOf(RegexTool.OPTION_PATTERN to "a.b", RegexTool.OPTION_LITERAL to "true"))
        assertEquals("1", literal.details[RegexTool.DETAIL_MATCH_COUNT])
    }

    @Test
    fun replaceModeExpandsNumberedAndNamedGroupReferences() {
        val options = mapOf(
            RegexTool.OPTION_PATTERN to "(?<key>\\w+)=(\\w+)",
            RegexTool.OPTION_MODE to RegexTool.MODE_REPLACE,
            RegexTool.OPTION_REPLACEMENT to "\$2:\${key}"
        )
        val result = run("k1=v1, k2=v2", options)
        assertEquals("v1:k1, v2:k2", output(result))
        assertEquals("2", result.details[RegexTool.DETAIL_REPLACEMENT_COUNT])
        val missing = tool.validate(request("x", options + (RegexTool.OPTION_REPLACEMENT to "\${nope} \$3"))).single()
        assertEquals(RegexTool.OPTION_REPLACEMENT, missing.optionKey)
        assertTrue(missing.reason.contains("nope"), missing.reason)
        val none = run("zzz", options)
        assertEquals("zzz", output(none))
        assertEquals(1, none.warnings.size)
    }

    @Test
    fun libraryChoiceSuppliesTheCommonPattern() {
        assertTrue(RegexTool.LIBRARY_CHOICES.containsAll(listOf("EMAIL", "URL", "IPV4", "IPV6", "UUID", "ISO_DATE", "NUMBER")))
        val uuid = run("id 123e4567-e89b-12d3-a456-426614174000 end", mapOf(RegexTool.OPTION_LIBRARY to "UUID"))
        assertEquals("1", uuid.details[RegexTool.DETAIL_MATCH_COUNT])
        val ipv6 = run("at 2001:db8::1:2 now", mapOf(RegexTool.OPTION_LIBRARY to "IPV6"))
        assertTrue(output(ipv6).contains("\"2001:db8::1:2\""), output(ipv6))
    }

    @Test
    fun explanationDescribesEachToken() {
        val options = mapOf(
            RegexTool.OPTION_PATTERN to "^(?<w>[a-z]+)\\d{2,}?\\.(?=x)|\\1\\p{Lu}*+$",
            RegexTool.OPTION_EXPLAIN to "true"
        )
        val text = output(run("ab12.x", options))
        assertTrue(text.contains("Explanation:"), text)
        assertTrue(text.contains("Start of the capture group named \"w\" (group 1)"), text)
        assertTrue(text.contains("Any one character from the set a-z"), text)
        assertTrue(text.contains("Repeat the previous item at least 2 times, as few times as possible"), text)
        assertTrue(text.contains("Start of a lookahead"), text)
        assertTrue(text.contains("The same text that group 1 matched"), text)
        assertTrue(text.contains("as many times as possible without giving any back"), text)
        assertTrue(text.contains("Note: each token is explained on its own."), text)
    }

    @Test
    fun explainerCoversEscapesClassesAndInlineFlags() {
        val pattern = "\\A\\t\\x41\\x{1F600}\\u00e9\\0101\\cA\\pL\\P{IsAlphabetic}\\N{LATIN SMALL LETTER A}" +
            "(?<n>x)\\k<n>\\Q*+\\E[^a&&[b]](?i)(?s:.)(?!y)(?<=z)(?<!w)(?>v)\\b{g}\\R\\z"
        Pattern.compile(pattern)
        val steps = RegexExplainer.explain(pattern, 0, 1)
        val descriptions = steps.map { it.description }
        assertTrue(descriptions.none { it.contains("does not describe") }, descriptions.toString())
        assertTrue("The character \"A\" (U+0041)" in descriptions, descriptions.toString())
        assertTrue("The character U+0001" in descriptions, descriptions.toString())
        assertTrue("The literal text \"*+\"" in descriptions, descriptions.toString())
        assertTrue(descriptions.any { it.startsWith("Any one character matching the combined class") })
        assertEquals("(?i)", steps.first { it.description.startsWith("Turn the inline flags") }.token)
        val commented = RegexExplainer.explain("a b # note\n c+", Pattern.COMMENTS, 0)
        assertEquals(listOf("ab", "c", "+"), commented.map { it.token })
        assertEquals(1, RegexExplainer.explain("a.b", Pattern.LITERAL, 0).size)
    }

    @Test
    fun invalidPatternReportsPositionAndReason() {
        val options = mapOf(RegexTool.OPTION_PATTERN to "ab\nc(d")
        val finding = tool.validate(request("text", options)).single()
        assertEquals(RegexTool.OPTION_PATTERN, finding.optionKey)
        assertEquals(TextPosition(2, 4), finding.position)
        assertTrue(finding.reason.contains("Unclosed group"), finding.reason)
        val failure = assertFailsWith<PatternSyntaxException> { tool.run(request("text", options)) }
        val notice = RemediationCatalog.noticeFor(RegexTool.ID, failure, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(2, 4), notice.position)
        assertEquals(RegexTool.OPTION_PATTERN, tool.validate(request("x", emptyMap())).single().optionKey)
    }

    @Test
    fun catastrophicBacktrackingStopsWhenCancelled() {
        val nested = run("a".repeat(5_000) + "b", mapOf(RegexTool.OPTION_PATTERN to "(a+)+$"))
        assertEquals("0", nested.details[RegexTool.DETAIL_MATCH_COUNT])
        val started = System.nanoTime()
        val catastrophic = request("a".repeat(40) + "!", mapOf(RegexTool.OPTION_PATTERN to "(.*a){20}$"), cancelAfter(100))
        assertFailsWith<RegexCancelledException> { tool.run(catastrophic) }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000)
    }

    @Test
    fun executorTimeoutReportsTimedOutForCatastrophicPattern() {
        val policy = UtilityLimitPolicy().withOverride(RegexTool.ID, UtilityLimits(UtilityLimits.DEFAULT_MAX_INPUT_BYTES, 200))
        UtilityExecutor(policy, 1).use { executor ->
            val execution = executor.submit(tool, request("a".repeat(40) + "!", mapOf(RegexTool.OPTION_PATTERN to "(.*a){20}$")))
            assertIs<UtilityOutcome.TimedOut>(execution.outcome.get(10, TimeUnit.SECONDS))
        }
    }

    @Test
    fun deepRecursionIsReportedAsAResourceFailure() {
        val options = mapOf(RegexTool.OPTION_PATTERN to "(a|b)*c")
        val failure = assertFailsWith<RegexStackExhaustedError> { tool.run(request("ab".repeat(100_000), options)) }
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(failure))
    }

    @Test
    fun guardStopsAtItsDeadline() {
        val guarded = RegexGuard.guard("a".repeat(40) + "!", RegexGuard.deadlineAfter(50))
        assertFailsWith<RegexTimeoutException> { Pattern.compile("(.*a){20}$").matcher(guarded).find() }
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(RegexTimeoutException()))
    }
}
