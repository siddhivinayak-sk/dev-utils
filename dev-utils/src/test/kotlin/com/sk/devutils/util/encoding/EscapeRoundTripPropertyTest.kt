package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.stream.Stream
import kotlin.test.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Feature: dev-utils, Property 2: Escape round-trip (Validates: Requirements 15.5)")
class EscapeRoundTripPropertyTest {

    private val tool = EscapeTool()

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("codecCases")
    fun codecUnescapeOfEscapeReproducesText(context: EscapeContext, variant: SettingsVariant, input: EscapeInput) {
        val escaped = context.escape(input.text, variant.settings, CancellationToken.NEVER)
        assertEquals(input.text, context.unescape(escaped, variant.settings, CancellationToken.NEVER))
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("runCases")
    fun runUnescapeOfEscapeReproducesWellFormedText(
        context: EscapeContext,
        variant: SettingsVariant,
        input: EscapeInput
    ) {
        val escaped = runBytes(input.text.toByteArray(Charsets.UTF_8), context, EscapeDirection.ESCAPE, variant)
        assertEquals(context.escape(input.text, variant.settings), String(escaped, Charsets.UTF_8))
        val restored = runBytes(escaped, context, EscapeDirection.UNESCAPE, variant)
        assertEquals(input.text, String(restored, Charsets.UTF_8))
    }

    private fun runBytes(
        bytes: ByteArray,
        context: EscapeContext,
        direction: EscapeDirection,
        variant: SettingsVariant
    ): ByteArray {
        val options = linkedMapOf(
            EscapeTool.OPTION_CONTEXT to context.name,
            EscapeTool.OPTION_DIRECTION to direction.name,
            EscapeTool.OPTION_UNICODE_NON_ASCII_ONLY to variant.settings.unicodeNonAsciiOnly.toString()
        )
        if (context == EscapeContext.CSV) {
            options[EscapeTool.OPTION_CSV_DELIMITER] = variant.settings.csvDelimiter.toString()
            options[EscapeTool.OPTION_CSV_QUOTE] = variant.settings.csvQuote.toString()
        }
        val request = UtilityRequest(
            bytes,
            null,
            options,
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        return tool.run(request).output
    }

    data class SettingsVariant(val label: String, val settings: EscapeSettings) {
        override fun toString(): String = label
    }

    data class EscapeInput(val label: String, val text: String, val wellFormed: Boolean = true) {
        override fun toString(): String = label
    }

    companion object {

        private val inputs = listOf(
            EscapeInput("empty", ""),
            EscapeInput("backslashes", "\\ a\\\\b trailing\\"),
            EscapeInput("escape-like text", "\\u0041 \\uuu00e9 \\x41 \\101 \\n \\t \\\$"),
            EscapeInput("double quotes", "say \"hi\" \"\""),
            EscapeInput("single and backtick quotes", "it's 'quoted' `cmd` ''"),
            EscapeInput("dollar", "\$name \${expr} \$\$ end\$"),
            EscapeInput("CR LF CRLF newlines", "a\rb\nc\r\nd\n\r\n"),
            EscapeInput("tabs and controls", "\t\b\u000C\u0001\u001B\u007F\u0085\u2028"),
            EscapeInput("NUL characters", "\u0000x\u0000\u00000"),
            EscapeInput("regex metacharacters", "^\$.|?*+()[]{}\\-/#"),
            EscapeInput("regex quote markers", "\\Qliteral\\E text \\E \\Q"),
            EscapeInput("shell single quote", "don't '\\'' stop \"\$(x)\" `y`"),
            EscapeInput("CSV delimiters inside", "a,b;c\td,;\t"),
            EscapeInput("CSV quotes inside", "\"x\",'y';\"\"\t''"),
            EscapeInput("markup and entity-like", "&amp; <a href=\"v\">&#38;&#x26; &lt; & ;&nbsp</a>"),
            EscapeInput("Latin-1", "caf\u00e9 \u00f1 \u00ff \u00a9 \u00a0"),
            EscapeInput("CJK", "\u6f22\u5b57\u304b\u306a\u30ab\u30ca\ud55c\uad6d\uc5b4"),
            EscapeInput("emoji", "\uD83D\uDE00 \uD83D\uDC4D\uD83C\uDFFD \uD83C\uDDEE\uD83C\uDDF3"),
            EscapeInput("lone high surrogate", "a\uD800b\uD83D", wellFormed = false),
            EscapeInput("lone low surrogate", "\uDC00z\uDE00\uD83D\uDE00", wellFormed = false)
        )

        private val defaultVariant = SettingsVariant("default", EscapeSettings())

        private fun variantsFor(context: EscapeContext): List<SettingsVariant> = when (context) {
            EscapeContext.CSV -> listOf(',', ';', '\t').flatMap { delimiter ->
                listOf('"', '\'').map { quote ->
                    val name = if (delimiter == '\t') "tab" else delimiter.toString()
                    SettingsVariant("delimiter=$name quote=$quote", EscapeSettings(delimiter, quote))
                }
            }
            EscapeContext.UNICODE -> listOf(true, false).map { nonAsciiOnly ->
                SettingsVariant("nonAsciiOnly=$nonAsciiOnly", EscapeSettings(unicodeNonAsciiOnly = nonAsciiOnly))
            }
            else -> listOf(defaultVariant)
        }

        private fun casesOf(selected: List<EscapeInput>): Stream<Arguments> =
            EscapeContext.entries.flatMap { context ->
                variantsFor(context).flatMap { variant ->
                    selected.map { input -> Arguments.of(context, variant, input) }
                }
            }.stream()

        @JvmStatic
        fun codecCases(): Stream<Arguments> = casesOf(inputs)

        @JvmStatic
        fun runCases(): Stream<Arguments> = casesOf(inputs.filter { it.wellFormed })
    }
}
