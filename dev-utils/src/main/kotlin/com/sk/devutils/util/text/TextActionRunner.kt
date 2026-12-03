package com.sk.devutils.util.text

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexGuard
import com.sk.devutils.util.inspect.RegexTimeoutException
import java.util.regex.PatternSyntaxException

enum class TextScope { SELECTION, WHOLE_TEXT }

sealed interface TextRunOutcome {
    data class Completed(
        val result: TextActionResult,
        val scope: TextScope,
        val lineEnding: LineEnding
    ) : TextRunOutcome {
        val output: String get() = result.output
    }

    data class SizeConfirmationRequired(val inputBytes: Long, val limitBytes: Long) : TextRunOutcome

    data class InvalidRegex(val message: String, val index: Int) : TextRunOutcome

    data class InvalidInput(val message: String, val position: Int?, val parameter: String?) : TextRunOutcome

    data class TimedOut(val timeoutMillis: Long) : TextRunOutcome

    data object Cancelled : TextRunOutcome
}

class TextActionRunner(
    private val sizeLimitBytes: Long = DEFAULT_SIZE_LIMIT_BYTES,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
) {

    fun scopeOf(input: CharSequence, selection: IntRange?): TextScope =
        if (effectiveSelection(input, selection) == null) TextScope.WHOLE_TEXT else TextScope.SELECTION

    fun needsSizeConfirmation(input: CharSequence): Boolean = utf8Length(input) > sizeLimitBytes

    fun requiresWholeTextConfirmation(action: TextAction, input: CharSequence, selection: IntRange?): Boolean =
        action.removesContent && scopeOf(input, selection) == TextScope.WHOLE_TEXT

    fun run(
        action: TextAction,
        input: CharSequence,
        selection: IntRange? = null,
        params: Map<String, String> = emptyMap(),
        sizeConfirmed: Boolean = false,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): TextRunOutcome {
        val bytes = utf8Length(input)
        if (bytes > sizeLimitBytes && !sizeConfirmed) {
            return TextRunOutcome.SizeConfirmationRequired(bytes, sizeLimitBytes)
        }
        val ending = TextLineEndings.detect(input) ?: LineEnding.LF
        val normalized = TextLineEndings.normalize(input)
        val effective = effectiveSelection(input, selection)
        val mapped = effective
            ?.let { TextLineEndings.normalizedIndex(input, it.first)..<TextLineEndings.normalizedIndex(input, it.last + 1) }
            ?.takeUnless { it.isEmpty() }
        val scope = if (mapped == null) TextScope.WHOLE_TEXT else TextScope.SELECTION
        val guarded = RegexGuard.guard(normalized, RegexGuard.deadlineAfter(timeoutMillis), cancellation)
        val raw = try {
            action.apply(guarded, mapped, params)
        } catch (failure: PatternSyntaxException) {
            return TextRunOutcome.InvalidRegex(failure.description ?: "Invalid regular expression", failure.index)
        } catch (failure: TextActionInputException) {
            return TextRunOutcome.InvalidInput(failure.message.orEmpty(), failure.position, failure.parameter)
        } catch (failure: RegexTimeoutException) {
            return TextRunOutcome.TimedOut(timeoutMillis)
        } catch (failure: RegexCancelledException) {
            return TextRunOutcome.Cancelled
        }
        val output = if (action.changesLineEndings) raw.output else TextLineEndings.convert(raw.output, ending)
        return TextRunOutcome.Completed(raw.copy(output = output), scope, ending)
    }

    private fun effectiveSelection(input: CharSequence, selection: IntRange?): IntRange? {
        if (selection == null || selection.isEmpty()) return null
        val start = selection.first.coerceIn(0, input.length)
        val end = (selection.last + 1).coerceIn(0, input.length)
        return if (end > start) start..<end else null
    }

    private fun utf8Length(text: CharSequence): Long {
        if (text.length.toLong() * MAX_BYTES_PER_CHAR <= sizeLimitBytes) return text.length.toLong()
        var bytes = 0L
        var index = 0
        while (index < text.length) {
            val c = text[index]
            bytes += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                Character.isHighSurrogate(c) && index + 1 < text.length && Character.isLowSurrogate(text[index + 1]) -> {
                    index++
                    4
                }
                else -> 3
            }
            index++
        }
        return bytes
    }

    companion object {
        const val DEFAULT_SIZE_LIMIT_BYTES: Long = 5L * 1024 * 1024
        const val DEFAULT_TIMEOUT_MILLIS: Long = 5_000
        private const val MAX_BYTES_PER_CHAR = 3
    }
}
