package com.sk.devutils.ui.editor

import com.sk.devutils.util.inspect.RegexGuard
import com.sk.devutils.util.inspect.RegexTimeoutException
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

data class SearchQuery(
    val text: String,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val regex: Boolean = false
)

data class MatchSpan(val start: Int, val end: Int)

sealed interface CompiledQuery {
    data class Ready(val query: SearchQuery, val pattern: Pattern) : CompiledQuery
    data object Blank : CompiledQuery
    data class Invalid(val reason: String, val index: Int) : CompiledQuery
}

sealed interface FindOutcome {
    data class Found(val spans: List<MatchSpan>, val truncated: Boolean) : FindOutcome
    data class Invalid(val reason: String, val index: Int) : FindOutcome
    data object TimedOut : FindOutcome
}

sealed interface ReplaceOutcome {
    data class Single(val span: MatchSpan, val value: String) : ReplaceOutcome
    data class All(val text: String, val count: Int) : ReplaceOutcome
    data class InvalidPattern(val reason: String, val index: Int) : ReplaceOutcome
    data class InvalidReplacement(val reason: String) : ReplaceOutcome
    data object NoMatch : ReplaceOutcome
    data object TimedOut : ReplaceOutcome
}

object TextSearch {
    const val DEFAULT_MATCH_LIMIT: Int = 100_000
    const val DEFAULT_TIMEOUT_MILLIS: Long = 2_000L
    private const val WORD_BEFORE = "(?<![\\p{L}\\p{N}_])"
    private const val WORD_AFTER = "(?![\\p{L}\\p{N}_])"

    fun compile(query: SearchQuery): CompiledQuery {
        if (query.text.isEmpty()) return CompiledQuery.Blank
        val core = if (query.regex) query.text else Pattern.quote(query.text)
        val source = if (query.wholeWord) "$WORD_BEFORE(?:$core)$WORD_AFTER" else core
        var flags = if (query.regex) Pattern.MULTILINE else 0
        if (!query.matchCase) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return try {
            if (query.regex) Pattern.compile(query.text, flags)
            CompiledQuery.Ready(query, Pattern.compile(source, flags))
        } catch (failure: PatternSyntaxException) {
            CompiledQuery.Invalid(failure.description.orEmpty(), failure.index)
        }
    }

    fun findAll(
        text: CharSequence,
        query: SearchQuery,
        limit: Int = DEFAULT_MATCH_LIMIT,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
    ): FindOutcome = when (val compiled = compile(query)) {
        is CompiledQuery.Blank -> FindOutcome.Found(emptyList(), false)
        is CompiledQuery.Invalid -> FindOutcome.Invalid(compiled.reason, compiled.index)
        is CompiledQuery.Ready -> try {
            collect(compiled.pattern.matcher(guarded(text, timeoutMillis)), limit)
        } catch (timeout: RegexTimeoutException) {
            FindOutcome.TimedOut
        }
    }

    fun indexOfSpan(spans: List<MatchSpan>, start: Int, end: Int): Int {
        val position = spans.binarySearch { it.start.compareTo(start) }
        return if (position >= 0 && spans[position].end == end) position else -1
    }

    fun nextIndex(spans: List<MatchSpan>, offset: Int, forward: Boolean, wrap: Boolean): Int {
        if (spans.isEmpty()) return -1
        return if (forward) {
            val index = firstStartAtLeast(spans, offset)
            if (index < spans.size) index else if (wrap) 0 else -1
        } else {
            val index = firstStartAtLeast(spans, offset) - 1
            if (index >= 0) index else if (wrap) spans.lastIndex else -1
        }
    }

    fun replaceOne(
        text: CharSequence,
        query: SearchQuery,
        span: MatchSpan,
        replacement: String,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
    ): ReplaceOutcome = withPattern(query) { pattern ->
        val matcher = pattern.matcher(guarded(text, timeoutMillis))
        if (!matcher.find(span.start) || matcher.start() != span.start || matcher.end() != span.end) {
            ReplaceOutcome.NoMatch
        } else {
            val buffer = StringBuilder()
            matcher.appendReplacement(buffer, template(query, replacement))
            ReplaceOutcome.Single(span, buffer.substring(span.start))
        }
    }

    fun replaceAll(
        text: CharSequence,
        query: SearchQuery,
        replacement: String,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
    ): ReplaceOutcome = withPattern(query) { pattern ->
        val matcher = pattern.matcher(guarded(text, timeoutMillis))
        val template = template(query, replacement)
        val buffer = StringBuilder(text.length)
        var count = 0
        while (matcher.find()) {
            if (matcher.end() == matcher.start()) continue
            matcher.appendReplacement(buffer, template)
            count++
        }
        if (count == 0) {
            ReplaceOutcome.NoMatch
        } else {
            matcher.appendTail(buffer)
            ReplaceOutcome.All(buffer.toString(), count)
        }
    }

    private fun withPattern(query: SearchQuery, block: (Pattern) -> ReplaceOutcome): ReplaceOutcome =
        when (val compiled = compile(query)) {
            is CompiledQuery.Blank -> ReplaceOutcome.NoMatch
            is CompiledQuery.Invalid -> ReplaceOutcome.InvalidPattern(compiled.reason, compiled.index)
            is CompiledQuery.Ready -> try {
                block(compiled.pattern)
            } catch (timeout: RegexTimeoutException) {
                ReplaceOutcome.TimedOut
            } catch (failure: IllegalArgumentException) {
                ReplaceOutcome.InvalidReplacement(failure.message.orEmpty())
            } catch (failure: IndexOutOfBoundsException) {
                ReplaceOutcome.InvalidReplacement(failure.message.orEmpty())
            }
        }

    private fun template(query: SearchQuery, replacement: String): String =
        if (query.regex) replacement else Matcher.quoteReplacement(replacement)

    private fun collect(matcher: Matcher, limit: Int): FindOutcome.Found {
        val spans = ArrayList<MatchSpan>()
        while (matcher.find()) {
            if (matcher.end() == matcher.start()) continue
            if (spans.size >= limit) return FindOutcome.Found(spans, true)
            spans.add(MatchSpan(matcher.start(), matcher.end()))
        }
        return FindOutcome.Found(spans, false)
    }

    private fun firstStartAtLeast(spans: List<MatchSpan>, offset: Int): Int {
        var low = 0
        var high = spans.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (spans[middle].start < offset) low = middle + 1 else high = middle
        }
        return low
    }

    private fun guarded(text: CharSequence, timeoutMillis: Long): CharSequence =
        RegexGuard.guard(text, RegexGuard.deadlineAfter(timeoutMillis))
}
