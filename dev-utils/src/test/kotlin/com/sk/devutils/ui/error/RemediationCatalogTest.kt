package com.sk.devutils.ui.error

import com.sk.cryptoutils.crypto.jose.JweIntegrityFailure
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.crypto.CryptoIntegrityFailure
import com.sk.devutils.util.crypto.CryptoOperationFailure
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityFinding
import java.io.FileNotFoundException
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.MalformedInputException
import java.nio.charset.UnmappableCharacterException
import java.nio.charset.UnsupportedCharsetException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException
import java.security.SignatureException
import java.text.ParseException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import java.util.regex.PatternSyntaxException
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class RemediationCatalogTest {

    private var previousLocale: Locale = Locale.ROOT

    @BeforeEach
    fun useDefaultBundle() {
        previousLocale = Messages.activeLocale
        Messages.activeLocale = Locale.ROOT
    }

    @AfterEach
    fun restoreLocale() {
        Messages.activeLocale = previousLocale
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("exceptionCases")
    fun exceptionMapsToKindMessageAndRemediation(case: ExceptionCase) {
        val notice = RemediationCatalog.noticeFor(UTILITY_ID, case.error, null)
        val messageKey = "error.${case.cause}.message"
        val remediationKey = "error.${case.cause}.remediation"
        assertEquals(case.kind, notice.kind)
        assertEquals(case.kind, RemediationCatalog.kindOf(case.error))
        if (case.cause == "validation.reason") {
            val reason = (case.error as? CryptoOperationFailure)?.reason ?: case.error.message.orEmpty()
            assertEquals(Messages.text(messageKey, reason), notice.message)
        } else if (case.cause == "format.parse" && !case.error.message.isNullOrBlank()) {
            assertEquals(Messages.text("error.format.parse.reason.message", case.error.message!!), notice.message)
        } else {
            assertEquals(Messages.text(messageKey), notice.message)
        }
        assertEquals(Messages.text(remediationKey), notice.remediation)
        assertNotEquals(messageKey, notice.message)
        assertNotEquals(remediationKey, notice.remediation)
        assertNull(notice.position)
    }

    @Test
    fun patternErrorReportsLineAndColumnOfTheFailure() {
        val error = PatternSyntaxException("Unclosed group", "ab\ncd(", 6)
        val notice = RemediationCatalog.noticeFor("regex-tester", error, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(2, 4), notice.position)
        assertEquals("The regular expression is not valid at line 2, column 4: Unclosed group", notice.message)
        assertEquals(
            "Correct the regular expression at line 2, column 4 and run the utility again.",
            notice.remediation
        )
    }

    @Test
    fun compiledPatternErrorCarriesItsPosition() {
        val error = assertFailsWith<PatternSyntaxException> { Regex("a(b") }
        val notice = RemediationCatalog.noticeFor("regex-tester", error, null)
        assertEquals(TextPosition(1, error.index + 1), notice.position)
        assertEquals(FailureKind.FORMAT, notice.kind)
    }

    @Test
    fun patternErrorWithoutIndexOmitsThePosition() {
        val error = PatternSyntaxException("Unknown flag", "x", -1)
        val notice = RemediationCatalog.noticeFor("regex-tester", error, null)
        assertNull(notice.position)
        assertEquals("The regular expression is not valid: Unknown flag", notice.message)
    }

    @Test
    fun dateTimeParseErrorReportsTheParsedPosition() {
        val error = assertFailsWith<DateTimeParseException> { LocalDate.parse("2024-1x-01") }
        val notice = RemediationCatalog.noticeFor("timestamp-converter", error, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(1, error.errorIndex + 1), notice.position)
        val line = notice.position!!.line
        val column = notice.position!!.column
        assertEquals("The date or time text is not valid at line $line, column $column.", notice.message)
    }

    @Test
    fun dateTimeParseErrorWithoutIndexHasNoPosition() {
        val error = DateTimeParseException("bad", "later", -1)
        val notice = RemediationCatalog.noticeFor("timestamp-converter", error, null)
        assertNull(notice.position)
        assertEquals(Messages.text("error.format.datetime.message"), notice.message)
    }

    @Test
    fun positionedFindingTakesPrecedenceOverTheError() {
        val finding = UtilityFinding(null, "Unexpected token", emptyList(), TextPosition(3, 7))
        val notice = RemediationCatalog.noticeFor("json-formatter", AEADBadTagException("tag"), finding)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(TextPosition(3, 7), notice.position)
        assertEquals("The input is not valid at line 3, column 7: Unexpected token", notice.message)
        assertEquals("Correct the input at line 3, column 7 and run the utility again.", notice.remediation)
        assertEquals(notice, RemediationCatalog.noticeFor("json-formatter", finding))
    }

    @Test
    fun choiceFindingListsTheAllowedValues() {
        val finding = UtilityFinding("indent", "must be a supported width", listOf("2", "4", "8"), null)
        val notice = RemediationCatalog.noticeFor("json-formatter", finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertNull(notice.position)
        assertEquals("The option indent is not valid: must be a supported width", notice.message)
        assertEquals("Choose one of the allowed values for indent: 2, 4, 8.", notice.remediation)
    }

    @Test
    fun optionFindingWithoutChoicesNamesTheOption() {
        val finding = UtilityFinding("length", "must be at least 8", emptyList(), null)
        val notice = RemediationCatalog.noticeFor("password-generator", finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertEquals("The option length is not valid: must be at least 8", notice.message)
        assertEquals("Correct the value of the option length and run the utility again.", notice.remediation)
    }

    @Test
    fun inputFindingWithoutOptionOrPositionIsValidation() {
        val finding = UtilityFinding(null, "the input is empty", emptyList(), null)
        val notice = RemediationCatalog.noticeFor("base64", IOException("io"), finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertEquals("The input is not valid: the input is empty", notice.message)
        assertEquals(Messages.text("error.validation.input.remediation"), notice.remediation)
    }

    @Test
    fun causeChainIsWalkedToTheFirstKnownFailure() {
        val error = RuntimeException("outer", ExecutionException(AEADBadTagException("tag mismatch")))
        assertEquals(FailureKind.INTEGRITY, RemediationCatalog.kindOf(error))
        val wrappedIo = UncheckedIOException(NoSuchFileException("C:\\secret\\keys.txt"))
        val notice = RemediationCatalog.noticeFor(UTILITY_ID, wrappedIo, null)
        assertEquals(FailureKind.RESOURCE, notice.kind)
        assertEquals(Messages.text("error.resource.missing.message"), notice.message)
    }

    @Test
    fun causeChainWalkStopsAfterSixteenLevels() {
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(wrapped(IOException("deep"), 15)))
        val tooDeep = RemediationCatalog.noticeFor(UTILITY_ID, wrapped(IOException("deep"), 16), null)
        assertEquals(FailureKind.FORMAT, tooDeep.kind)
        assertEquals(Messages.text("error.format.unrecognized.message"), tooDeep.message)
    }

    @Test
    fun cyclicCauseChainTerminatesAsUnrecognized() {
        val first = RuntimeException("first")
        val second = RuntimeException("second", first)
        first.initCause(second)
        val notice = RemediationCatalog.noticeFor(UTILITY_ID, first, null)
        assertEquals(FailureKind.FORMAT, notice.kind)
        assertEquals(Messages.text("error.format.unrecognized.remediation"), notice.remediation)
    }

    @Test
    fun utilityOverrideReplacesTheDefaultRemediation() {
        Messages.activeLocale = Locale.of("zz")
        val jwt = RemediationCatalog.noticeFor("jwt-inspector", SignatureException("bad"), null)
        assertEquals("Check the token signing key and try again.", jwt.remediation)
        assertEquals(Messages.text("error.integrity.mismatch.message"), jwt.message)
        val jose = RemediationCatalog.noticeFor("jose", SignatureException("bad"), null)
        assertEquals(Messages.text("error.integrity.mismatch.remediation"), jose.remediation)
        val finding = UtilityFinding(null, "Unexpected token", emptyList(), TextPosition(4, 2))
        val json = RemediationCatalog.noticeFor("json-formatter", finding)
        assertEquals("Fix the JSON at line 4, column 2.", json.remediation)
    }

    @Test
    fun failureLogLineCarriesOnlyIdTypeKindAndLocation() {
        val secret = "hunter2-eyJhbGciOiJIUzI1NiJ9"
        val error = JweIntegrityFailure(IllegalStateException("token $secret"))
        val line = RemediationCatalog.failureLogLine("jwt-inspector", error, TextPosition(2, 5))
        assertEquals(
            "utility=jwt-inspector error=${JweIntegrityFailure::class.java.name} kind=INTEGRITY line=2 column=5",
            line
        )
        assertFalse(line.contains(secret))
        val plain = RemediationCatalog.failureLogLine("base64", IOException("C:\\Users\\me\\$secret.txt"), null)
        assertEquals("utility=base64 error=java.io.IOException kind=RESOURCE", plain)
        assertFalse(plain.contains(secret))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("positionCases")
    fun positionAtIsOneBasedLineAndColumn(case: PositionCase) {
        assertEquals(case.expected, RemediationCatalog.positionAt(case.text, case.index))
    }

    private fun wrapped(root: Throwable, levels: Int): Throwable {
        var current = root
        repeat(levels) { current = RuntimeException("wrapper", current) }
        return current
    }

    private class RenderTimeoutException : RuntimeException("render took too long")

    data class ExceptionCase(val error: Throwable, val kind: FailureKind, val cause: String) {
        override fun toString(): String = "${error.javaClass.simpleName} -> $cause"
    }

    data class PositionCase(val label: String, val text: String, val index: Int, val expected: TextPosition) {
        override fun toString(): String = label
    }

    companion object {
        private const val UTILITY_ID = "sample-utility"

        @JvmStatic
        fun exceptionCases(): List<ExceptionCase> = listOf(
            ExceptionCase(JweIntegrityFailure(RuntimeException("tag")), FailureKind.INTEGRITY, "integrity.mismatch"),
            ExceptionCase(AEADBadTagException("tag"), FailureKind.INTEGRITY, "integrity.mismatch"),
            ExceptionCase(SignatureException("sig"), FailureKind.INTEGRITY, "integrity.mismatch"),
            ExceptionCase(CryptoIntegrityFailure("HS256", emptyMap()), FailureKind.INTEGRITY, "integrity.mismatch"),
            ExceptionCase(TimeoutException("slow"), FailureKind.RESOURCE, "resource.timeout"),
            ExceptionCase(RenderTimeoutException(), FailureKind.RESOURCE, "resource.timeout"),
            ExceptionCase(MalformedInputException(1), FailureKind.RESOURCE, "resource.encoding"),
            ExceptionCase(UnmappableCharacterException(2), FailureKind.RESOURCE, "resource.encoding"),
            ExceptionCase(NoSuchFileException("a.txt"), FailureKind.RESOURCE, "resource.missing"),
            ExceptionCase(FileNotFoundException("a.txt"), FailureKind.RESOURCE, "resource.missing"),
            ExceptionCase(AccessDeniedException("a.txt"), FailureKind.RESOURCE, "resource.denied"),
            ExceptionCase(IOException("io"), FailureKind.RESOURCE, "resource.unreadable"),
            ExceptionCase(OutOfMemoryError("heap"), FailureKind.RESOURCE, "resource.memory"),
            ExceptionCase(UnsupportedCharsetException("X-NONE"), FailureKind.RESOURCE, "resource.charset"),
            ExceptionCase(IllegalCharsetNameException("bad name"), FailureKind.RESOURCE, "resource.charset"),
            ExceptionCase(NumberFormatException("NaN"), FailureKind.FORMAT, "format.number"),
            ExceptionCase(ParseException("bad", 0), FailureKind.FORMAT, "format.parse"),
            ExceptionCase(ParseException("", 0), FailureKind.FORMAT, "format.parse"),
            ExceptionCase(IllegalArgumentException("bad"), FailureKind.VALIDATION, "validation.reason"),
            ExceptionCase(IllegalArgumentException(), FailureKind.VALIDATION, "validation.argument"),
            ExceptionCase(CryptoOperationFailure("jwe", "A128KW needs a 16-byte key", null, emptyMap()), FailureKind.VALIDATION, "validation.reason"),
            ExceptionCase(IllegalStateException("odd"), FailureKind.FORMAT, "format.unrecognized")
        )

        @JvmStatic
        fun positionCases(): List<PositionCase> = listOf(
            PositionCase("empty text", "", 0, TextPosition(1, 1)),
            PositionCase("start of text", "abc", 0, TextPosition(1, 1)),
            PositionCase("inside first line", "abc", 2, TextPosition(1, 3)),
            PositionCase("start of second line", "ab\ncd", 3, TextPosition(2, 1)),
            PositionCase("end of second line", "ab\ncd", 5, TextPosition(2, 3)),
            PositionCase("crlf line break", "a\r\nb", 3, TextPosition(2, 1)),
            PositionCase("inside third line", "x\ny\nzz", 5, TextPosition(3, 2)),
            PositionCase("index past end is clamped", "ab", 99, TextPosition(1, 3)),
            PositionCase("negative index is clamped", "ab", -4, TextPosition(1, 1))
        )
    }
}
