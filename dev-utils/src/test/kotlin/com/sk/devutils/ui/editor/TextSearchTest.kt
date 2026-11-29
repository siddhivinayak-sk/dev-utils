package com.sk.devutils.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TextSearchTest {

    @Test
    fun findsEveryLiteralMatchCaseInsensitiveByDefault() {
        val found = assertIs<FindOutcome.Found>(TextSearch.findAll("Cat cat CAT", SearchQuery("cat")))
        assertEquals(listOf(MatchSpan(0, 3), MatchSpan(4, 7), MatchSpan(8, 11)), found.spans)
        val exact = assertIs<FindOutcome.Found>(TextSearch.findAll("Cat cat CAT", SearchQuery("cat", matchCase = true)))
        assertEquals(listOf(MatchSpan(4, 7)), exact.spans)
    }

    @Test
    fun literalModeTreatsRegexCharactersLiterally() {
        val found = assertIs<FindOutcome.Found>(TextSearch.findAll("a.b axb a.b", SearchQuery("a.b")))
        assertEquals(2, found.spans.size)
    }

    @Test
    fun wholeWordSkipsMatchesInsideWords() {
        val found = assertIs<FindOutcome.Found>(TextSearch.findAll("cat concat cat_x cat.", SearchQuery("cat", wholeWord = true)))
        assertEquals(listOf(MatchSpan(0, 3), MatchSpan(17, 20)), found.spans)
    }

    @Test
    fun regexSearchSkipsEmptyMatchesAndUsesMultiline() {
        val found = assertIs<FindOutcome.Found>(TextSearch.findAll("ab\nab", SearchQuery("^a*", regex = true)))
        assertEquals(listOf(MatchSpan(0, 1), MatchSpan(3, 4)), found.spans)
    }

    @Test
    fun invalidRegexReportsReasonAndPosition() {
        val invalid = assertIs<FindOutcome.Invalid>(TextSearch.findAll("text", SearchQuery("a(b", regex = true)))
        assertTrue(invalid.reason.isNotBlank())
        assertEquals(3, invalid.index)
        assertIs<ReplaceOutcome.InvalidPattern>(TextSearch.replaceAll("text", SearchQuery("[", regex = true), "x"))
    }

    @Test
    fun nextIndexMovesForwardAndBackwardWithWrap() {
        val spans = listOf(MatchSpan(0, 2), MatchSpan(5, 7), MatchSpan(10, 12))
        assertEquals(1, TextSearch.nextIndex(spans, 2, forward = true, wrap = false))
        assertEquals(0, TextSearch.nextIndex(spans, 11, forward = true, wrap = true))
        assertEquals(-1, TextSearch.nextIndex(spans, 11, forward = true, wrap = false))
        assertEquals(0, TextSearch.nextIndex(spans, 5, forward = false, wrap = false))
        assertEquals(2, TextSearch.nextIndex(spans, 0, forward = false, wrap = true))
        assertEquals(1, TextSearch.indexOfSpan(spans, 5, 7))
        assertEquals(-1, TextSearch.indexOfSpan(spans, 5, 6))
    }

    @Test
    fun replaceAllSupportsNumberedAndNamedGroupReferences() {
        val numbered = TextSearch.replaceAll("2024-01-31", SearchQuery("(\\d+)-(\\d+)-(\\d+)", regex = true), "$3/$2/$1")
        assertEquals(ReplaceOutcome.All("31/01/2024", 1), numbered)
        val named = TextSearch.replaceAll(
            "k1=v1, k2=v2",
            SearchQuery("(?<key>\\w+)=(?<value>\\w+)", regex = true),
            "\${value}:\${key}"
        )
        assertEquals(ReplaceOutcome.All("v1:k1, v2:k2", 2), named)
    }

    @Test
    fun literalReplacementDoesNotExpandGroupReferences() {
        assertEquals(ReplaceOutcome.All("\$1 and \$1", 2), TextSearch.replaceAll("x and x", SearchQuery("x"), "\$1"))
    }

    @Test
    fun replaceOneExpandsOnlyTheGivenMatch() {
        val query = SearchQuery("(\\w)(\\d)", regex = true)
        val outcome = TextSearch.replaceOne("a1 b2", query, MatchSpan(3, 5), "$2$1")
        assertEquals(ReplaceOutcome.Single(MatchSpan(3, 5), "2b"), outcome)
        assertEquals(ReplaceOutcome.NoMatch, TextSearch.replaceOne("a1 b2", query, MatchSpan(1, 3), "x"))
    }

    @Test
    fun invalidGroupReferenceIsReportedWithoutChangingText() {
        val outcome = TextSearch.replaceAll("abc", SearchQuery("(b)", regex = true), "$5")
        assertIs<ReplaceOutcome.InvalidReplacement>(outcome)
        assertIs<ReplaceOutcome.InvalidReplacement>(TextSearch.replaceAll("abc", SearchQuery("(b)", regex = true), "\${missing}"))
    }

    @Test
    fun noMatchAndBlankQueriesLeaveTextUnchanged() {
        assertEquals(ReplaceOutcome.NoMatch, TextSearch.replaceAll("abc", SearchQuery("z"), "y"))
        assertEquals(ReplaceOutcome.NoMatch, TextSearch.replaceAll("abc", SearchQuery(""), "y"))
        assertEquals(FindOutcome.Found(emptyList(), false), TextSearch.findAll("abc", SearchQuery("")))
    }

    @Test
    fun catastrophicPatternTimesOut() {
        val text = "a".repeat(40) + "!"
        val outcome = TextSearch.findAll(text, SearchQuery("(.*a){20}$", regex = true), timeoutMillis = 50)
        assertEquals(FindOutcome.TimedOut, outcome)
    }

    @Test
    fun matchLimitTruncatesResults() {
        val found = assertIs<FindOutcome.Found>(TextSearch.findAll("aaaaa", SearchQuery("a"), limit = 3))
        assertEquals(3, found.spans.size)
        assertTrue(found.truncated)
    }
}
