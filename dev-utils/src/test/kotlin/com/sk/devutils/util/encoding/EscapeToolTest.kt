package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EscapeToolTest {
    private val tool = EscapeTool()

    private fun request(
        text: String,
        options: Map<String, String>,
        charset: Charset = Charsets.UTF_8,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest = UtilityRequest(text.toByteArray(charset), null, options, charset, cancellation, ProgressSink.IGNORED)

    private fun options(context: EscapeContext, direction: EscapeDirection, extra: Map<String, String> = emptyMap()) =
        mapOf(EscapeTool.OPTION_CONTEXT to context.name, EscapeTool.OPTION_DIRECTION to direction.name) + extra

    private fun runText(text: String, context: EscapeContext, direction: EscapeDirection, extra: Map<String, String> = emptyMap()): String =
        String(tool.run(request(text, options(context, direction, extra))).output, Charsets.UTF_8)

    private fun invalidAt(context: EscapeContext, text: String, settings: EscapeSettings = EscapeSettings()): EscapeSyntaxException =
        assertFailsWith<EscapeSyntaxException> { context.unescape(text, settings) }

    @Test
    fun descriptorDeclaresTheEscapeUtilityOptions() {
        val descriptor = tool.descriptor
        assertEquals("escape", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(
            listOf("context", "direction", "csvDelimiter", "csvQuote", "unicodeNonAsciiOnly"),
            descriptor.options.map { it.key }
        )
        assertTrue(tool.descriptor.displayName.isNotBlank())
        assertEquals(false, tool.supportsStreaming())
    }

    @Test
    fun javaEscapesControlsQuotesAndLoneSurrogates() {
        val text = "a\"b\\c\n\t\r\b\u000C\u0001'é\uD83D\uDE00\uD800"
        val escaped = EscapeContext.JAVA.escape(text)
        assertEquals("a\\\"b\\\\c\\n\\t\\r\\b\\f\\u0001'é\uD83D\uDE00\\uD800", escaped)
        assertEquals(text, EscapeContext.JAVA.unescape(escaped))
    }

    @Test
    fun javaUnescapesOctalSpaceAndRepeatedUnicodeMarkers() {
        assertEquals("A\u0000\u00FF ?\u0041'", EscapeContext.JAVA.unescape("\\101\\0\\377\\s\\77\\uuu0041\\'"))
        assertEquals("\u001F9", EscapeContext.JAVA.unescape("\\379"))
    }

    @Test
    fun kotlinEscapesDollarAndFormFeed() {
        val text = "price \$5 \u000C\"x\""
        val escaped = EscapeContext.KOTLIN.escape(text)
        assertEquals("price \\\$5 \\u000C\\\"x\\\"", escaped)
        assertEquals(text, EscapeContext.KOTLIN.unescape(escaped))
        assertEquals("'", EscapeContext.KOTLIN.unescape("\\'"))
        invalidAt(EscapeContext.KOTLIN, "\\f")
    }

    @Test
    fun jsonEscapesAndAcceptsSolidusAndSurrogatePairs() {
        val text = "\"q\"/\u0007\uDE00"
        val escaped = EscapeContext.JSON.escape(text)
        assertEquals("\\\"q\\\"/\\u0007\\uDE00", escaped)
        assertEquals(text, EscapeContext.JSON.unescape(escaped))
        assertEquals("/\uD83D\uDE00", EscapeContext.JSON.unescape("\\/\\ud83d\\uDE00"))
    }

    @Test
    fun unicodeEscapesNonAsciiOnlyOrEverything() {
        val text = "a\\é\uD83D\uDE00"
        val nonAscii = EscapeContext.UNICODE.escape(text)
        assertEquals("a\\u005C\\u00E9\\uD83D\\uDE00", nonAscii)
        val everything = EscapeContext.UNICODE.escape("aé", EscapeSettings(unicodeNonAsciiOnly = false))
        assertEquals("\\u0061\\u00E9", everything)
        assertEquals(text, EscapeContext.UNICODE.unescape(nonAscii))
        assertEquals("C:\\path\\", EscapeContext.UNICODE.unescape("C:\\path\\"))
    }

    @Test
    fun csvQuotesOnlyWhenNeededWithConfigurableCharacters() {
        assertEquals("plain", EscapeContext.CSV.escape("plain"))
        assertEquals("\"a,b\"", EscapeContext.CSV.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", EscapeContext.CSV.escape("say \"hi\""))
        assertEquals("\"line\nbreak\"", EscapeContext.CSV.escape("line\nbreak"))
        val semicolon = EscapeSettings(csvDelimiter = ';', csvQuote = '\'')
        assertEquals("a,b", EscapeContext.CSV.escape("a,b", semicolon))
        assertEquals("'a;''b'", EscapeContext.CSV.escape("a;'b", semicolon))
        assertEquals("a;'b", EscapeContext.CSV.unescape("'a;''b'", semicolon))
        assertEquals("say \"hi\"", EscapeContext.CSV.unescape("\"say \"\"hi\"\"\""))
        assertEquals("", EscapeContext.CSV.unescape("\"\""))
        assertEquals("plain", EscapeContext.CSV.unescape("plain"))
    }

    @Test
    fun csvReportsMisplacedAndUnclosedQuotes() {
        assertEquals(TextPosition(1, 3), invalidAt(EscapeContext.CSV, "ab\"c").position)
        assertEquals(TextPosition(1, 3), invalidAt(EscapeContext.CSV, "\"a\"b\"").position)
        assertEquals(TextPosition(1, 1), invalidAt(EscapeContext.CSV, "\"abc").position)
    }

    @Test
    fun xmlEscapesPredefinedEntitiesAndDecodesReferences() {
        val text = "<a href=\"x\">&'\u0001</a>"
        val escaped = EscapeContext.XML.escape(text)
        assertEquals("&lt;a href=&quot;x&quot;&gt;&amp;&apos;&#x1;&lt;/a&gt;", escaped)
        assertEquals(text, EscapeContext.XML.unescape(escaped))
        assertEquals("A\uD83D\uDE00", EscapeContext.XML.unescape("&#65;&#x1F600;"))
    }

    @Test
    fun xmlRejectsBareAmpersandsUnknownEntitiesAndBadCodePoints() {
        assertEquals(TextPosition(1, 3), invalidAt(EscapeContext.XML, "a & b").position)
        assertEquals(TextPosition(2, 1), invalidAt(EscapeContext.XML, "x\n&nbsp;").position)
        invalidAt(EscapeContext.XML, "&#x110000;")
        invalidAt(EscapeContext.XML, "&#xZZ;")
        invalidAt(EscapeContext.XML, "&#;")
        invalidAt(EscapeContext.XML, "&#123456789;")
    }

    @Test
    fun htmlUsesNumericApostropheAndToleratesBareAmpersands() {
        val text = "Tom's <b>&</b>"
        val escaped = EscapeContext.HTML.escape(text)
        assertEquals("Tom&#39;s &lt;b&gt;&amp;&lt;/b&gt;", escaped)
        assertEquals(text, EscapeContext.HTML.unescape(escaped))
        assertEquals("a & b\u00A0\u00A9 &amp", EscapeContext.HTML.unescape("a & b&nbsp;&copy; &amp"))
        assertEquals(TextPosition(1, 1), invalidAt(EscapeContext.HTML, "&bogus;").position)
    }

    @Test
    fun sqlDoublesSingleQuotes() {
        assertEquals("O''Brien", EscapeContext.SQL.escape("O'Brien"))
        assertEquals("O'Brien", EscapeContext.SQL.unescape("O''Brien"))
        assertEquals(TextPosition(1, 2), invalidAt(EscapeContext.SQL, "O'Brien").position)
        invalidAt(EscapeContext.SQL, "end'")
    }

    @Test
    fun shellUsesSingleQuoteStyleAndParsesQuoting() {
        assertEquals("'it'\\''s \$HOME'", EscapeContext.SHELL.escape("it's \$HOME"))
        assertEquals("''", EscapeContext.SHELL.escape(""))
        assertEquals("it's \$HOME", EscapeContext.SHELL.unescape("'it'\\''s \$HOME'"))
        assertEquals("a b\$x\"\\q`yz", EscapeContext.SHELL.unescape("a\\ b\"\\\$x\\\"\\q\\`\\\ny\"z"))
        assertEquals("ab", EscapeContext.SHELL.unescape("a\\\nb"))
        assertEquals(TextPosition(1, 3), invalidAt(EscapeContext.SHELL, "ab'cd").position)
        assertEquals(TextPosition(1, 1), invalidAt(EscapeContext.SHELL, "\"abc\\").position)
        invalidAt(EscapeContext.SHELL, "abc\\")
    }

    @Test
    fun regexEscapesMetacharactersAndDecodesLiterals() {
        val text = "a.b*c?(d)[e]{f}|^\$\\+"
        val escaped = EscapeContext.REGEX.escape(text)
        assertEquals("a\\.b\\*c\\?\\(d\\)\\[e\\]\\{f\\}\\|\\^\\\$\\\\\\+", escaped)
        assertEquals(text, EscapeContext.REGEX.unescape(escaped))
        assertEquals("\t\n\r\u000C\u0007\u001BAB-", EscapeContext.REGEX.unescape("\\t\\n\\r\\f\\a\\e\\x41\\u0042\\-"))
        assertEquals("x.*y", EscapeContext.REGEX.unescape("\\Qx.*\\Ey"))
        assertEquals("x.*", EscapeContext.REGEX.unescape("\\Qx.*"))
        assertEquals(TextPosition(1, 2), invalidAt(EscapeContext.REGEX, "a\\d").position)
        invalidAt(EscapeContext.REGEX, "\\xG1")
        invalidAt(EscapeContext.REGEX, "a\\")
    }

    @Test
    fun backslashContextsReportInvalidSequencePositions() {
        val unknown = invalidAt(EscapeContext.JAVA, "line1\nab\\qc")
        assertEquals(TextPosition(2, 3), unknown.position)
        assertEquals(8, unknown.errorOffset)
        assertTrue(unknown.reason.contains("\\q"))
        assertEquals(TextPosition(1, 3), invalidAt(EscapeContext.JSON, "ab\\u12G4").position)
        assertEquals(TextPosition(1, 2), invalidAt(EscapeContext.JSON, "a\\").position)
        assertEquals(TextPosition(1, 1), invalidAt(EscapeContext.UNICODE, "\\u00").position)
        assertTrue(invalidAt(EscapeContext.JSON, "\\\uD83D\uDE00").reason.contains("\uD83D\uDE00"))
    }

    @Test
    fun runEscapesAndUnescapesThroughTheRequest() {
        val result = tool.run(request("a\"b", options(EscapeContext.JSON, EscapeDirection.ESCAPE)))
        assertEquals("a\\\"b", String(result.output, Charsets.UTF_8))
        assertEquals("JSON", result.details[EscapeTool.DETAIL_CONTEXT])
        assertEquals("ESCAPE", result.details[EscapeTool.DETAIL_DIRECTION])
        assertEquals("3", result.details[EscapeTool.DETAIL_INPUT_LENGTH])
        assertEquals("4", result.details[EscapeTool.DETAIL_OUTPUT_LENGTH])
        assertEquals("a\"b", runText("a\\\"b", EscapeContext.JSON, EscapeDirection.UNESCAPE))
        val csv = mapOf(EscapeTool.OPTION_CSV_DELIMITER to "\\t", EscapeTool.OPTION_CSV_QUOTE to "'")
        assertEquals("'a\tb'", runText("a\tb", EscapeContext.CSV, EscapeDirection.ESCAPE, csv))
        val all = mapOf(EscapeTool.OPTION_UNICODE_NON_ASCII_ONLY to "false")
        assertEquals("\\u0041", runText("A", EscapeContext.UNICODE, EscapeDirection.ESCAPE, all))
    }

    @Test
    fun missingOptionsFallBackToDefaults() {
        assertEquals("\\n", String(tool.run(request("\n", emptyMap())).output, Charsets.UTF_8))
        assertEquals(emptyList(), tool.validate(request("x", mapOf(EscapeTool.OPTION_CONTEXT to "csv"))))
    }

    @Test
    fun validateReportsInvalidEscapeWithPositionAndRemediation() {
        val findings = tool.validate(request("ok\n  \\x", options(EscapeContext.JAVA, EscapeDirection.UNESCAPE)))
        val finding = findings.single()
        assertNull(finding.optionKey)
        assertEquals(TextPosition(2, 3), finding.position)
        val notice = RemediationCatalog.noticeFor(EscapeTool.ID, finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.message.contains("line 2, column 3"))
        assertTrue(notice.remediation.contains("context"))
        assertEquals(emptyList(), tool.validate(request("\\x", options(EscapeContext.JAVA, EscapeDirection.ESCAPE))))
    }

    @Test
    fun runThrowsAParseExceptionTheCatalogClassifies() {
        val failure = assertFailsWith<EscapeSyntaxException> {
            tool.run(request("a'b", options(EscapeContext.SQL, EscapeDirection.UNESCAPE)))
        }
        assertEquals(TextPosition(1, 2), failure.position)
        val notice = RemediationCatalog.noticeFor(EscapeTool.ID, failure, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertTrue(notice.remediation.contains("context"))
    }

    @Test
    fun validateRejectsInvalidOptionValues() {
        val badChoice = tool.validate(request("x", mapOf(EscapeTool.OPTION_CONTEXT to "COBOL")))
        assertEquals(EscapeTool.OPTION_CONTEXT, badChoice.single().optionKey)
        assertTrue("JAVA" in badChoice.single().allowedValues)
        val badDirection = tool.validate(request("x", mapOf(EscapeTool.OPTION_DIRECTION to "sideways")))
        assertEquals(EscapeTool.OPTION_DIRECTION, badDirection.single().optionKey)
        val badToggle = tool.validate(request("x", mapOf(EscapeTool.OPTION_UNICODE_NON_ASCII_ONLY to "maybe")))
        assertEquals(listOf("true", "false"), badToggle.single().allowedValues)
        val csvTooLong = options(EscapeContext.CSV, EscapeDirection.ESCAPE, mapOf(EscapeTool.OPTION_CSV_DELIMITER to ";;"))
        assertEquals(EscapeTool.OPTION_CSV_DELIMITER, tool.validate(request("x", csvTooLong)).single().optionKey)
        val csvNewline = options(EscapeContext.CSV, EscapeDirection.ESCAPE, mapOf(EscapeTool.OPTION_CSV_QUOTE to "\n"))
        assertEquals(EscapeTool.OPTION_CSV_QUOTE, tool.validate(request("x", csvNewline)).single().optionKey)
        val csvSame = options(EscapeContext.CSV, EscapeDirection.ESCAPE, mapOf(EscapeTool.OPTION_CSV_QUOTE to ","))
        assertEquals(EscapeTool.OPTION_CSV_QUOTE, tool.validate(request("x", csvSame)).single().optionKey)
        val javaIgnoresCsv = options(EscapeContext.JAVA, EscapeDirection.ESCAPE, mapOf(EscapeTool.OPTION_CSV_DELIMITER to ";;"))
        assertEquals(emptyList(), tool.validate(request("x", javaIgnoresCsv)))
        assertFailsWith<IllegalArgumentException> { tool.run(request("x", csvSame)) }
    }

    @Test
    fun undecodableInputIsLeftToRunAndUnencodableOutputFails() {
        val malformed = UtilityRequest(
            byteArrayOf(0xC3.toByte()),
            null,
            options(EscapeContext.JAVA, EscapeDirection.UNESCAPE),
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        assertEquals(emptyList(), tool.validate(malformed))
        assertFailsWith<CharacterCodingException> { tool.run(malformed) }
        val ascii = request("\\u00E9", options(EscapeContext.JAVA, EscapeDirection.UNESCAPE), Charsets.US_ASCII)
        assertFailsWith<CharacterCodingException> { tool.run(ascii) }
    }

    @Test
    fun cancellationStopsLargeInputs() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        val large = "x".repeat(10_000)
        for (context in EscapeContext.entries) {
            assertFailsWith<CancellationException> { context.escape("\"$large", EscapeSettings(), cancelled) }
        }
        assertFailsWith<CancellationException> {
            tool.run(request(large, options(EscapeContext.XML, EscapeDirection.UNESCAPE), cancellation = cancelled))
        }
        assertNotNull(EscapeContext.JAVA.escape(large))
    }
}
