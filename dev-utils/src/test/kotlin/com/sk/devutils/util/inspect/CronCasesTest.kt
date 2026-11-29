package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class CronCasesTest {

    private val tool = CronTool(Clock.fixed(NOW, ZoneOffset.UTC), ZoneId.of(UTC))

    @ParameterizedTest(name = "{0}")
    @MethodSource("validCases")
    fun validExpressionIsDetectedDescribedAndScheduled(case: ValidCase) {
        val auto = request(case.expression, count = "4")
        assertEquals(emptyList(), tool.validate(auto))
        val result = tool.run(auto)
        val details = result.details
        assertEquals(case.expression, details[CronTool.DETAIL_EXPRESSION])
        assertEquals(case.format, details[CronTool.DETAIL_FORMAT])
        assertEquals("true", details[CronTool.DETAIL_FORMAT_DETECTED])
        assertEquals(case.expression.split(" ").size.toString(), details[CronTool.DETAIL_FIELD_COUNT])
        val description = details.getValue(CronTool.DETAIL_DESCRIPTION)
        case.phrases.forEach { assertTrue(it in description, "\"$it\" missing from \"$description\"") }
        val fields = CronTool.fieldsOf(case.format).zip(case.expression.split(" "))
        fields.forEach { (field, token) -> assertEquals(token, details[CronTool.DETAIL_FIELD_PREFIX + field]) }
        assertEquals(case.runs, utcRuns(result))
        assertEquals("4", details[CronTool.DETAIL_RUN_COUNT])
        assertEquals(emptyList(), result.warnings)
        val output = result.output.toString(Charsets.UTF_8).lines()
        assertTrue("Description: $description" in output)
        val explicit = request(case.expression, count = "4", format = case.format)
        assertEquals(emptyList(), tool.validate(explicit))
        val explicitDetails = tool.run(explicit).details
        assertEquals("false", explicitDetails[CronTool.DETAIL_FORMAT_DETECTED])
        assertEquals(details - CronTool.DETAIL_FORMAT_DETECTED, explicitDetails - CronTool.DETAIL_FORMAT_DETECTED)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validCases")
    fun nextRunsAreStrictlyIncreasingAfterTheClockAndExactlyN(case: ValidCase) {
        val result = tool.run(request(case.expression, count = "25"))
        val details = result.details
        assertEquals("25", details[CronTool.DETAIL_RUN_COUNT])
        assertNull(details[CronTool.DETAIL_RUN_PREFIX + 26])
        val instants = utcRuns(result).map(Instant::parse)
        assertEquals(25, instants.size)
        assertTrue(instants.first().isAfter(NOW))
        instants.zipWithNext().forEach { (earlier, later) -> assertTrue(later.isAfter(earlier), "$earlier !< $later") }
        (1..25).forEach { index ->
            val zoned = OffsetDateTime.parse(details.getValue(CronTool.DETAIL_RUN_PREFIX + index))
            assertEquals(ZoneOffset.UTC, zoned.offset)
            assertEquals(instants[index - 1], zoned.toInstant())
        }
        assertEquals(case.runs.first(), instants.first().toString())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("zoneCases")
    fun runsFollowTheSelectedZoneAcrossDaylightSavingChanges(case: ZoneCase) {
        val zoned = CronTool(Clock.fixed(Instant.parse(case.now), ZoneOffset.UTC), ZoneId.of(UTC))
        val result = zoned.run(request(case.expression, count = case.runs.size.toString(), zone = case.zone))
        assertEquals(case.zone, result.details[CronTool.DETAIL_ZONE])
        assertEquals(case.runs, (1..case.runs.size).map { result.details[CronTool.DETAIL_RUN_PREFIX + it] })
        assertEquals(case.utcRuns, utcRuns(result))
        assertEquals(emptyList(), result.warnings)
        val output = result.output.toString(Charsets.UTF_8).lines()
        assertTrue("Next ${case.runs.size} run times in ${case.zone}:" in output)
        assertTrue("1. ${case.runs.first()} (UTC ${case.utcRuns.first()})" in output)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("limitedCases")
    fun expressionsWithFewOrNoFutureRunsWarn(case: LimitedCase) {
        val request = request(case.expression, count = "25")
        assertEquals(emptyList(), tool.validate(request))
        val result = tool.run(request)
        assertEquals(case.runs, utcRuns(result))
        assertEquals(case.runs.size.toString(), result.details[CronTool.DETAIL_RUN_COUNT])
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings.single().startsWith(case.warning), result.warnings.single())
        if (case.runs.isEmpty()) assertTrue("Next run times: none" in result.output.toString(Charsets.UTF_8).lines())
    }

    @Test
    fun maximumCountListsOneHundredConsecutiveMinutes() {
        val result = tool.run(request("* * * * *", count = "100"))
        val instants = utcRuns(result).map(Instant::parse)
        assertEquals(100, instants.size)
        assertEquals(Instant.parse("2024-01-15T10:31:00Z"), instants.first())
        assertEquals(Instant.parse("2024-01-15T12:10:00Z"), instants.last())
        instants.zipWithNext().forEach { (earlier, later) -> assertEquals(60L, later.epochSecond - earlier.epochSecond) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unixInvalidCases")
    fun invalidUnixFieldIsReportedWithColumnAndAllowedValues(case: InvalidCase) {
        assertInvalid(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("quartzInvalidCases")
    fun invalidQuartzFieldIsReportedWithColumnAndAllowedValues(case: InvalidCase) {
        assertInvalid(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("composeCases")
    fun builderComposesTheExpressionAndRunsIt(case: ComposeCase) {
        assertEquals(case.expected, CronTool.compose(case.format, case.fields))
        val request = request("", format = case.format, mode = CronTool.MODE_BUILD, extra = case.fields)
        assertEquals(emptyList(), tool.validate(request))
        val result = tool.run(request)
        assertEquals(case.expected, result.details[CronTool.DETAIL_EXPRESSION])
        assertEquals(CronTool.MODE_BUILD, result.details[CronTool.DETAIL_MODE])
        assertEquals(case.expected.split(" ").size.toString(), result.details[CronTool.DETAIL_FIELD_COUNT])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("builderFindingCases")
    fun invalidBuilderFieldIsReportedAgainstItsControl(case: BuilderFindingCase) {
        val request = request("", format = case.format, mode = CronTool.MODE_BUILD, extra = case.fields)
        val finding = tool.validate(request).single()
        assertEquals(case.field, finding.optionKey)
        assertNull(finding.position)
        assertTrue(case.phrase in finding.reason, finding.reason)
        assertTrue(finding.allowedValues.containsAll(case.allowed), finding.allowedValues.toString())
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request) }
        assertEquals("${case.field}: ${finding.reason}", failure.message)
    }

    private fun assertInvalid(case: InvalidCase) {
        val request = request(case.expression, format = case.format)
        val finding = tool.validate(request).single()
        assertNull(finding.optionKey)
        assertEquals(case.position, finding.position)
        assertTrue(case.phrase in finding.reason, finding.reason)
        assertTrue(finding.allowedValues.containsAll(case.allowed), finding.allowedValues.toString())
        if (case.allowed.isNotEmpty()) assertTrue(case.allowed.first() in finding.reason)
        val failure = assertFailsWith<CronExpressionException> { tool.run(request) }
        assertEquals(case.position, failure.position)
        assertEquals(case.field, failure.field)
        assertEquals(finding.reason, failure.reason)
        assertEquals(finding.allowedValues, failure.allowedValues)
        if (case.position.line == 1) assertEquals(case.position.column - 1, failure.errorOffset)
    }

    private fun utcRuns(result: UtilityResult): List<String> =
        generateSequence(1) { it + 1 }
            .map { result.details[CronTool.DETAIL_RUN_UTC_PREFIX + it] }
            .takeWhile { it != null }
            .filterNotNull()
            .toList()

    private fun request(
        text: String,
        count: String = "3",
        zone: String = UTC,
        format: String = CronTool.FORMAT_AUTO,
        mode: String = CronTool.MODE_PARSE,
        extra: Map<String, String> = emptyMap()
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            CronTool.OPTION_MODE to mode,
            CronTool.OPTION_FORMAT to format,
            CronTool.OPTION_COUNT to count,
            CronTool.OPTION_ZONE to zone
        ) + extra,
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    data class ValidCase(
        val label: String,
        val expression: String,
        val format: String,
        val phrases: List<String>,
        val runs: List<String>
    ) {
        override fun toString(): String = label
    }

    data class ZoneCase(
        val label: String,
        val now: String,
        val expression: String,
        val zone: String,
        val runs: List<String>,
        val utcRuns: List<String>
    ) {
        override fun toString(): String = label
    }

    data class LimitedCase(val label: String, val expression: String, val runs: List<String>, val warning: String) {
        override fun toString(): String = label
    }

    data class InvalidCase(
        val label: String,
        val format: String,
        val expression: String,
        val field: String?,
        val position: TextPosition,
        val phrase: String,
        val allowed: List<String>
    ) {
        override fun toString(): String = label
    }

    data class ComposeCase(val label: String, val format: String, val fields: Map<String, String>, val expected: String) {
        override fun toString(): String = label
    }

    data class BuilderFindingCase(
        val label: String,
        val format: String,
        val fields: Map<String, String>,
        val field: String,
        val phrase: String,
        val allowed: List<String>
    ) {
        override fun toString(): String = label
    }

    companion object {
        private val NOW: Instant = Instant.parse("2024-01-15T10:30:00Z")
        private const val UTC = "UTC"
        private const val KOLKATA = "Asia/Kolkata"
        private const val NEW_YORK = "America/New_York"
        private const val UNIX = CronTool.FORMAT_UNIX
        private const val QUARTZ = CronTool.FORMAT_QUARTZ
        private const val AUTO = CronTool.FORMAT_AUTO
        private const val NO_RUNS = "The expression is valid but never runs after 2024-01-15T10:30:00Z."
        private const val MINUTES = "values 0-59"
        private const val HOURS = "values 0-23"
        private const val DAYS = "values 1-31"
        private const val MONTHS = "values 1-12"
        private const val MONTH_NAMES = "names JAN,FEB,MAR,APR,MAY,JUN,JUL,AUG,SEP,OCT,NOV,DEC"
        private const val UNIX_WEEKDAYS = "values 0-7"
        private const val UNIX_SUNDAY = "0 and 7 both mean Sunday"
        private const val UNIX_DAY_NAMES = "names MON,TUE,WED,THU,FRI,SAT,SUN"
        private const val QUARTZ_WEEKDAYS = "values 1-7"
        private const val QUARTZ_SUNDAY = "1 means Sunday"
        private const val QUARTZ_DAY_NAMES = "names SUN,MON,TUE,WED,THU,FRI,SAT"
        private const val NO_VALUE = "? for no specific value"
        private const val NTH = "# for the nth weekday of the month, such as 6#3"
        private const val YEARS = "values 1970-2099"
        private const val STEPS = "steps such as */10 or 5/15"

        private fun at(column: Int, line: Int = 1): TextPosition = TextPosition(line, column)

        private fun daily(time: String, vararg dates: String): List<String> = dates.map { "${it}T${time}Z" }

        private fun value(label: String, token: String): String = "The $label field value \"$token\" is not valid."

        @JvmStatic
        fun validCases(): List<ValidCase> = listOf(
            ValidCase(
                "unix every 15 minutes", "*/15 * * * *", UNIX, listOf("every 15 minutes"),
                listOf("2024-01-15T10:45:00Z", "2024-01-15T11:00:00Z", "2024-01-15T11:15:00Z", "2024-01-15T11:30:00Z")
            ),
            ValidCase(
                "unix weekday range", "0 9 * * 1-5", UNIX, listOf("09:00", "Monday", "Friday"),
                daily("09:00:00", "2024-01-16", "2024-01-17", "2024-01-18", "2024-01-19")
            ),
            ValidCase(
                "unix yearly January 1", "0 0 1 1 *", UNIX, listOf("00:00", "January"),
                daily("00:00:00", "2025-01-01", "2026-01-01", "2027-01-01", "2028-01-01")
            ),
            ValidCase(
                "unix day list", "30 8 1,15 * *", UNIX, listOf("08:30", "1 and 15"),
                daily("08:30:00", "2024-02-01", "2024-02-15", "2024-03-01", "2024-03-15")
            ),
            ValidCase(
                "unix stepped hour range", "0 9-17/2 * * *", UNIX, listOf("every 2 hours"),
                listOf("2024-01-15T11:00:00Z", "2024-01-15T13:00:00Z", "2024-01-15T15:00:00Z", "2024-01-15T17:00:00Z")
            ),
            ValidCase(
                "unix month and day names", "0 0 * JAN,JUL MON", UNIX, listOf("January", "July", "Monday"),
                daily("00:00:00", "2024-01-22", "2024-01-29", "2024-07-01", "2024-07-08")
            ),
            ValidCase(
                "unix Sunday name", "5 4 * * SUN", UNIX, listOf("04:05", "Sunday"),
                daily("04:05:00", "2024-01-21", "2024-01-28", "2024-02-04", "2024-02-11")
            ),
            ValidCase(
                "unix Sunday as 0 and 7", "0 12 * * 0,7", UNIX, listOf("12:00", "Sunday"),
                daily("12:00:00", "2024-01-21", "2024-01-28", "2024-02-04", "2024-02-11")
            ),
            ValidCase(
                "unix earlier time today skipped", "15 10 * * MON-FRI", UNIX, listOf("10:15", "Monday", "Friday"),
                daily("10:15:00", "2024-01-16", "2024-01-17", "2024-01-18", "2024-01-19")
            ),
            ValidCase(
                "unix daily midnight", "0 0 * * *", UNIX, listOf("00:00"),
                daily("00:00:00", "2024-01-16", "2024-01-17", "2024-01-18", "2024-01-19")
            ),
            ValidCase(
                "quartz weekdays at noon", "0 0 12 ? * MON-FRI", QUARTZ, listOf("12:00", "Monday", "Friday"),
                daily("12:00:00", "2024-01-15", "2024-01-16", "2024-01-17", "2024-01-18")
            ),
            ValidCase(
                "quartz stepped minutes", "0 0/5 14 * * ?", QUARTZ, listOf("every 5 minutes", "14"),
                listOf("2024-01-15T14:00:00Z", "2024-01-15T14:05:00Z", "2024-01-15T14:10:00Z", "2024-01-15T14:15:00Z")
            ),
            ValidCase(
                "quartz last day of month", "0 15 10 L * ?", QUARTZ, listOf("10:15", "last day of month"),
                daily("10:15:00", "2024-01-31", "2024-02-29", "2024-03-31", "2024-04-30")
            ),
            ValidCase(
                "quartz nearest weekday", "0 0 12 15W * ?", QUARTZ, listOf("12:00", "nearest weekday", "15"),
                daily("12:00:00", "2024-01-15", "2024-02-15", "2024-03-15", "2024-04-15")
            ),
            ValidCase(
                "quartz third Friday", "0 0 10 ? * 6#3", QUARTZ, listOf("10:00", "Friday 3"),
                daily("10:00:00", "2024-01-19", "2024-02-16", "2024-03-15", "2024-04-19")
            ),
            ValidCase(
                "quartz last Monday", "0 0 9 ? * 2L", QUARTZ, listOf("09:00", "last Monday"),
                daily("09:00:00", "2024-01-29", "2024-02-26", "2024-03-25", "2024-04-29")
            ),
            ValidCase(
                "quartz seconds and minutes", "30 45 * * * ?", QUARTZ, listOf("minute 45", "second 30"),
                listOf("2024-01-15T10:45:30Z", "2024-01-15T11:45:30Z", "2024-01-15T12:45:30Z", "2024-01-15T13:45:30Z")
            ),
            ValidCase(
                "quartz last weekday", "0 0 8 LW * ?", QUARTZ, listOf("08:00", "last weekday"),
                daily("08:00:00", "2024-01-31", "2024-02-29", "2024-03-29", "2024-04-30")
            ),
            ValidCase(
                "quartz seven fields with year range", "0 0 12 ? * MON-FRI 2024-2099", QUARTZ,
                listOf("12:00", "Monday", "between 2024 and 2099"),
                daily("12:00:00", "2024-01-15", "2024-01-16", "2024-01-17", "2024-01-18")
            )
        )

        @JvmStatic
        fun zoneCases(): List<ZoneCase> = listOf(
            ZoneCase(
                "hourly over spring forward", "2024-03-10T05:30:00Z", "0 * * * *", NEW_YORK,
                listOf("2024-03-10T01:00:00-05:00", "2024-03-10T03:00:00-04:00", "2024-03-10T04:00:00-04:00"),
                listOf("2024-03-10T06:00:00Z", "2024-03-10T07:00:00Z", "2024-03-10T08:00:00Z")
            ),
            ZoneCase(
                "nonexistent local time skipped", "2024-03-10T05:30:00Z", "30 2 * * *", NEW_YORK,
                listOf("2024-03-11T02:30:00-04:00", "2024-03-12T02:30:00-04:00"),
                listOf("2024-03-11T06:30:00Z", "2024-03-12T06:30:00Z")
            ),
            ZoneCase(
                "hourly over fall back", "2024-11-03T04:30:00Z", "0 * * * *", NEW_YORK,
                listOf("2024-11-03T01:00:00-04:00", "2024-11-03T01:00:00-05:00", "2024-11-03T02:00:00-05:00"),
                listOf("2024-11-03T05:00:00Z", "2024-11-03T06:00:00Z", "2024-11-03T07:00:00Z")
            ),
            ZoneCase(
                "repeated local time runs once", "2024-11-03T04:30:00Z", "30 1 * * *", NEW_YORK,
                listOf("2024-11-03T01:30:00-04:00", "2024-11-04T01:30:00-05:00"),
                listOf("2024-11-03T05:30:00Z", "2024-11-04T06:30:00Z")
            ),
            ZoneCase(
                "daily local time keeps wall clock", "2024-03-09T12:00:00Z", "0 9 * * *", NEW_YORK,
                listOf("2024-03-09T09:00:00-05:00", "2024-03-10T09:00:00-04:00", "2024-03-11T09:00:00-04:00"),
                listOf("2024-03-09T14:00:00Z", "2024-03-10T13:00:00Z", "2024-03-11T13:00:00Z")
            ),
            ZoneCase(
                "half hour offset zone", "2024-01-15T10:30:00Z", "0 0 9 ? * MON-FRI", KOLKATA,
                listOf("2024-01-16T09:00:00+05:30", "2024-01-17T09:00:00+05:30"),
                listOf("2024-01-16T03:30:00Z", "2024-01-17T03:30:00Z")
            )
        )

        @JvmStatic
        fun limitedCases(): List<LimitedCase> = listOf(
            LimitedCase("unix February 30", "0 0 30 2 *", emptyList(), NO_RUNS),
            LimitedCase("quartz past year", "0 0 0 1 1 ? 2020", emptyList(), NO_RUNS),
            LimitedCase("quartz current year already passed", "0 0 12 1 1 ? 2024", emptyList(), NO_RUNS),
            LimitedCase(
                "quartz single future year", "0 0 12 1 1 ? 2025", listOf("2025-01-01T12:00:00Z"),
                "Only 1 of the requested 25 run times exist."
            ),
            LimitedCase(
                "quartz bounded year range", "0 0 0 1 JAN ? 2024-2030",
                daily("00:00:00", "2025-01-01", "2026-01-01", "2027-01-01", "2028-01-01", "2029-01-01", "2030-01-01"),
                "Only 6 of the requested 25 run times exist."
            )
        )

        @JvmStatic
        fun unixInvalidCases(): List<InvalidCase> = listOf(
            InvalidCase("minute out of range", UNIX, "60 * * * *", "minute", at(1), value("minute", "60"), listOf(MINUTES)),
            InvalidCase("hour out of range", UNIX, "* 24 * * *", "hour", at(3), value("hour", "24"), listOf(HOURS)),
            InvalidCase("day above range", UNIX, "* * 32 * *", "dayOfMonth", at(5), value("day-of-month", "32"), listOf(DAYS)),
            InvalidCase("day below range", UNIX, "* * 0 * *", "dayOfMonth", at(5), value("day-of-month", "0"), listOf(DAYS)),
            InvalidCase("month out of range", UNIX, "* * * 13 *", "month", at(7), value("month", "13"), listOf(MONTHS, MONTH_NAMES)),
            InvalidCase("bad month name", UNIX, "* * * FOO *", "month", at(7), value("month", "FOO"), listOf(MONTHS, MONTH_NAMES)),
            InvalidCase("bad name in range", UNIX, "* * * JAN-FOO *", "month", at(7), value("month", "JAN-FOO"), listOf(MONTH_NAMES)),
            InvalidCase(
                "weekday out of range", UNIX, "* * * * 8", "dayOfWeek", at(9), value("day-of-week", "8"),
                listOf(UNIX_WEEKDAYS, UNIX_SUNDAY, UNIX_DAY_NAMES)
            ),
            InvalidCase("bad weekday name", UNIX, "* * * * MOX", "dayOfWeek", at(9), value("day-of-week", "MOX"), listOf(UNIX_DAY_NAMES)),
            InvalidCase("zero step", UNIX, "*/0 * * * *", "minute", at(1), value("minute", "*/0"), listOf(MINUTES, STEPS)),
            InvalidCase("bad step base", UNIX, "a/5 * * * *", "minute", at(1), value("minute", "a/5"), listOf(MINUTES, STEPS)),
            InvalidCase("trailing comma minute", UNIX, "1, * * * *", "minute", at(1), value("minute", "1,"), listOf(MINUTES)),
            InvalidCase("trailing comma weekday", UNIX, "* * * * 1,", "dayOfWeek", at(9), value("day-of-week", "1,"), listOf(UNIX_WEEKDAYS)),
            InvalidCase("leading spaces shift column", AUTO, "  0 25 * * *", "hour", at(5), value("hour", "25"), listOf(HOURS)),
            InvalidCase("field on second line", AUTO, "0\n25 * * *", "hour", at(1, 2), value("hour", "25"), listOf(HOURS)),
            InvalidCase("four fields", UNIX, "* * * *", null, at(8), "has 4 fields, but Unix cron needs exactly 5", emptyList()),
            InvalidCase("six fields as unix", UNIX, "* * * * * *", null, at(11), "has 6 fields, but Unix cron needs", emptyList()),
            InvalidCase("four fields detected", AUTO, "* * * *", null, at(8), "has 4 fields. Enter 5 fields", emptyList())
        )

        @JvmStatic
        fun quartzInvalidCases(): List<InvalidCase> = listOf(
            InvalidCase("second out of range", QUARTZ, "60 * * ? * *", "second", at(1), value("second", "60"), listOf(MINUTES)),
            InvalidCase(
                "minute out of range", QUARTZ, "0 60 * ? * *", "minute", at(3), value("minute", "60"), listOf(MINUTES)
            ),
            InvalidCase("hour out of range", AUTO, "0 0 24 ? * *", "hour", at(5), value("hour", "24"), listOf(HOURS)),
            InvalidCase("day out of range", AUTO, "0 0 12 32 * ?", "dayOfMonth", at(8), value("day-of-month", "32"), listOf(DAYS)),
            InvalidCase("bad month name", AUTO, "0 0 12 ? FOO MON", "month", at(10), value("month", "FOO"), listOf(MONTH_NAMES)),
            InvalidCase(
                "weekday out of range", QUARTZ, "0 0 12 ? * 8", "dayOfWeek", at(12), value("day-of-week", "8"),
                listOf(QUARTZ_WEEKDAYS, QUARTZ_SUNDAY, QUARTZ_DAY_NAMES, NO_VALUE, NTH)
            ),
            InvalidCase(
                "bad weekday in range", AUTO, "0 0 12 ? * 2-X", "dayOfWeek", at(12), value("day-of-week", "2-X"),
                listOf(QUARTZ_WEEKDAYS)
            ),
            InvalidCase("year out of range", QUARTZ, "0 0 12 ? * MON 1960", "year", at(16), value("year", "1960"), listOf(YEARS)),
            InvalidCase(
                "both day fields unset", QUARTZ, "0 0 12 ? * ?", "dayOfWeek", at(12),
                "The day-of-week field value \"?\" conflicts with the day-of-month field.", listOf(QUARTZ_WEEKDAYS, NO_VALUE)
            ),
            InvalidCase(
                "neither day field unset", AUTO, "0 0 12 * * MON", "dayOfWeek", at(12),
                "The day-of-week field value \"MON\" conflicts with the day-of-month field.", listOf(NO_VALUE)
            ),
            InvalidCase("five fields as quartz", QUARTZ, "0 0 12 1 1", null, at(11), "has 5 fields, but Quartz needs 6 or 7", emptyList()),
            InvalidCase("eight fields", QUARTZ, "0 0 12 ? * MON 2030 1", null, at(21), "has 8 fields, but Quartz needs", emptyList()),
            InvalidCase("eight fields detected", AUTO, "* * * * * * * *", null, at(15), "has 8 fields. Enter 5 fields", emptyList())
        )

        @JvmStatic
        fun composeCases(): List<ComposeCase> = listOf(
            ComposeCase("auto with only hour", AUTO, mapOf("hour" to "9"), "* 9 * * *"),
            ComposeCase("unix blanks become any", UNIX, mapOf("minute" to " ", "hour" to ""), "* * * * *"),
            ComposeCase("unix weekday", UNIX, mapOf("minute" to "0", "dayOfWeek" to "MON"), "0 * * * MON"),
            ComposeCase("unix ignores second and year", UNIX, mapOf("second" to "5", "minute" to "0", "year" to "2030"), "0 * * * *"),
            ComposeCase(
                "unix all fields trimmed", UNIX,
                mapOf("minute" to " 30 ", "hour" to "8", "dayOfMonth" to "1,15", "month" to "JAN-JUN", "dayOfWeek" to "*"),
                "30 8 1,15 JAN-JUN *"
            ),
            ComposeCase("quartz empty", QUARTZ, emptyMap(), "0 * * * * ?"),
            ComposeCase("quartz blanks", QUARTZ, mapOf("dayOfMonth" to " ", "minute" to "  "), "0 * * * * ?"),
            ComposeCase("quartz weekday sets day of month unset", QUARTZ, mapOf("dayOfWeek" to "MON"), "0 * * ? * MON"),
            ComposeCase("quartz explicit unset weekday", QUARTZ, mapOf("dayOfWeek" to "?"), "0 * * * * ?"),
            ComposeCase("quartz unset day of month", QUARTZ, mapOf("dayOfMonth" to "?"), "0 * * ? * *"),
            ComposeCase("quartz day of month unsets weekday", QUARTZ, mapOf("dayOfMonth" to "15"), "0 * * 15 * ?"),
            ComposeCase("auto year selects quartz", AUTO, mapOf("year" to "2030"), "0 * * * * ? 2030"),
            ComposeCase("auto second selects quartz", AUTO, mapOf("second" to "30", "dayOfWeek" to "MON"), "30 * * ? * MON"),
            ComposeCase(
                "quartz all seven fields", QUARTZ,
                mapOf(
                    "second" to "15", "minute" to "0/5", "hour" to "9-17", "dayOfMonth" to "L",
                    "month" to "*", "dayOfWeek" to "?", "year" to "2025-2030"
                ),
                "15 0/5 9-17 L * ? 2025-2030"
            )
        )

        @JvmStatic
        fun builderFindingCases(): List<BuilderFindingCase> = listOf(
            BuilderFindingCase(
                "space inside value", QUARTZ, mapOf("hour" to "1 2"), "hour",
                "The hour builder value must not contain spaces.", emptyList()
            ),
            BuilderFindingCase("quartz hour out of range", QUARTZ, mapOf("hour" to "25"), "hour", value("hour", "25"), listOf(HOURS)),
            BuilderFindingCase(
                "unix weekday out of range", UNIX, mapOf("dayOfWeek" to "9"), "dayOfWeek",
                value("day-of-week", "9"), listOf(UNIX_WEEKDAYS, UNIX_SUNDAY)
            ),
            BuilderFindingCase(
                "quartz both day fields unset", QUARTZ, mapOf("dayOfMonth" to "?", "dayOfWeek" to "?"), "dayOfWeek",
                "conflicts with the day-of-month field", listOf(NO_VALUE)
            ),
            BuilderFindingCase("quartz year out of range", QUARTZ, mapOf("year" to "1900"), "year", value("year", "1900"), listOf(YEARS)),
            BuilderFindingCase("unix bad month name", UNIX, mapOf("month" to "FOO"), "month", value("month", "FOO"), listOf(MONTH_NAMES))
        )
    }
}
