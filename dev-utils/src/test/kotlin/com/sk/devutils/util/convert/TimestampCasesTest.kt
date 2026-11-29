package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class TimestampCasesTest {

    private val tool = TimestampTool(Clock.fixed(NOW, ZoneOffset.UTC), ZoneId.of("UTC"))

    @ParameterizedTest(name = "{0}")
    @MethodSource("unitCases")
    fun timestampConvertsInEachUnitWithAutoDetection(case: UnitCase) {
        val request = request(case.input, TimestampTool.DIRECTION_TO_DATE_TIME, case.unit)
        assertEquals(emptyList(), tool.validate(request))
        val details = tool.run(request).details
        assertEquals(TimestampTool.SOURCE_TIMESTAMP, details[TimestampTool.DETAIL_SOURCE])
        assertEquals(case.scale, details[TimestampTool.DETAIL_UNIT])
        assertEquals((case.unit == TimestampTool.UNIT_AUTO).toString(), details[TimestampTool.DETAIL_UNIT_DETECTED])
        assertEquals(case.isoUtc, details[TimestampTool.DETAIL_ISO_UTC])
        assertEquals(case.timestamp, details[TimestampTool.DETAIL_TIMESTAMP])
        assertEquals(case.scale, tool.run(request(case.input, unit = case.unit)).details[TimestampTool.DETAIL_UNIT])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("zoneCases")
    fun timestampIsShownInTheSelectedZoneAndInUtc(case: ZoneCase) {
        val result = tool.run(request(case.input, unit = case.unit, zone = case.zone))
        assertEquals(case.zone, result.details[TimestampTool.DETAIL_ZONE])
        assertEquals(case.zoned, result.details[TimestampTool.DETAIL_ZONED])
        assertEquals(case.utc, result.details[TimestampTool.DETAIL_UTC])
        val lines = result.output.toString(Charsets.UTF_8).lines()
        assertTrue("Time zone ${case.zone}: ${case.zoned}" in lines)
        assertTrue("UTC: ${case.utc}" in lines)
        assertEquals(emptyList(), result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("isoCases")
    fun isoOutputMatchesTheExactIso8601Strings(case: IsoCase) {
        val result = tool.run(request(case.input, unit = case.unit, zone = case.zone))
        assertEquals(case.iso, result.details[TimestampTool.DETAIL_ISO])
        assertEquals(case.isoUtc, result.details[TimestampTool.DETAIL_ISO_UTC])
        val lines = result.output.toString(Charsets.UTF_8).lines()
        assertTrue("ISO 8601: ${case.iso}" in lines)
        assertTrue("ISO 8601 (UTC): ${case.isoUtc}" in lines)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("reverseZoneCases")
    fun dateTimeInSelectedZoneConvertsWithTransitionWarnings(case: ReverseCase) {
        val result = tool.run(request(case.input, TimestampTool.DIRECTION_TO_TIMESTAMP, zone = case.zone))
        assertEquals(TimestampTool.SOURCE_DATE_TIME, result.details[TimestampTool.DETAIL_SOURCE])
        assertEquals(case.timestamp, result.details[TimestampTool.DETAIL_TIMESTAMP])
        assertEquals(case.warnings, result.warnings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("formatCases")
    fun eachAcceptedDateTimeFormatConvertsToTimestamp(case: FormatCase) {
        val auto = request(case.input, unit = case.unit, zone = case.zone)
        assertEquals(emptyList(), tool.validate(auto))
        val details = tool.run(auto).details
        assertEquals(TimestampTool.SOURCE_DATE_TIME, details[TimestampTool.DETAIL_SOURCE])
        assertEquals(case.timestamp, details[TimestampTool.DETAIL_TIMESTAMP])
        val explicit = request(case.input, TimestampTool.DIRECTION_TO_TIMESTAMP, case.unit, case.zone)
        assertEquals(details, tool.run(explicit).details)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("relativeCases")
    fun relativeDescriptionIsMeasuredFromTheFixedClock(case: RelativeCase) {
        val result = tool.run(request(case.input))
        assertEquals(case.relative, result.details[TimestampTool.DETAIL_RELATIVE])
        assertEquals("Relative: ${case.relative}", result.output.toString(Charsets.UTF_8).lines().last())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTimestampCases")
    fun invalidTimestampReportsTheReasonAtItsPosition(case: InvalidCase) {
        val request = request(case.input, TimestampTool.DIRECTION_TO_DATE_TIME)
        val finding = tool.validate(request).single()
        assertNull(finding.optionKey)
        assertEquals(case.position, finding.position)
        assertEquals(case.reason, finding.reason)
        val failure = assertFailsWith<TimestampValueException> { tool.run(request) }
        assertEquals(case.position, failure.position)
        assertEquals(case.reason, failure.reason)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDateTimeCases")
    fun invalidDateTimeReportsTheReasonAtItsPosition(case: InvalidCase) {
        val request = request(case.input)
        val finding = tool.validate(request).single()
        assertNull(finding.optionKey)
        assertEquals(case.position, finding.position)
        assertEquals(case.reason, finding.reason)
        val failure = assertFailsWith<DateTimeParseException> { tool.run(request) }
        assertEquals(case.position.column - 1, failure.errorIndex)
        assertFailsWith<DateTimeParseException> {
            tool.run(request(case.input, TimestampTool.DIRECTION_TO_TIMESTAMP))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rangeCases")
    fun valuesBeyondTheSupportedRangeAreRejected(case: RangeCase) {
        val request = request(case.input, unit = case.unit)
        val finding = tool.validate(request).single()
        assertNull(finding.optionKey)
        assertNull(finding.position)
        assertEquals(RANGE_REASON, finding.reason)
        val failure = assertFailsWith<TimestampRangeException> { tool.run(request) }
        assertEquals(RANGE_REASON, failure.reason)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unknownZoneCases")
    fun unknownZoneIsReportedWithSuggestions(case: ZoneFailureCase) {
        val request = request("1700000000", zone = case.zone)
        val reason = "the time zone \"${case.zone.trim()}\" is not a known IANA time zone ID"
        val finding = tool.validate(request).single()
        assertEquals(TimestampTool.OPTION_ZONE, finding.optionKey)
        assertEquals(reason, finding.reason)
        assertEquals(case.suggestions, finding.allowedValues)
        assertNull(finding.position)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request) }
        assertEquals("zone: $reason", failure.message)
    }

    @Test
    fun broadZoneMatchSuggestsAtMostEightSortedZones() {
        val suggestions = tool.validate(request("0", zone = "america/")).single().allowedValues
        assertEquals(8, suggestions.size)
        assertTrue(suggestions.all { it.startsWith("America/") })
        assertEquals(suggestions.sorted(), suggestions)
    }

    private fun request(
        text: String,
        direction: String = TimestampTool.DIRECTION_AUTO,
        unit: String = TimestampTool.UNIT_AUTO,
        zone: String = UTC
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            TimestampTool.OPTION_DIRECTION to direction,
            TimestampTool.OPTION_UNIT to unit,
            TimestampTool.OPTION_ZONE to zone
        ),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    data class UnitCase(
        val label: String,
        val input: String,
        val unit: String,
        val scale: String,
        val isoUtc: String,
        val timestamp: String
    ) {
        override fun toString(): String = label
    }

    data class ZoneCase(
        val label: String,
        val input: String,
        val unit: String,
        val zone: String,
        val zoned: String,
        val utc: String
    ) {
        override fun toString(): String = label
    }

    data class IsoCase(
        val label: String,
        val input: String,
        val unit: String,
        val zone: String,
        val iso: String,
        val isoUtc: String
    ) {
        override fun toString(): String = label
    }

    data class ReverseCase(
        val label: String,
        val input: String,
        val zone: String,
        val timestamp: String,
        val warnings: List<String>
    ) {
        override fun toString(): String = label
    }

    data class FormatCase(
        val label: String,
        val input: String,
        val zone: String,
        val unit: String,
        val timestamp: String
    ) {
        override fun toString(): String = label
    }

    data class RelativeCase(val label: String, val input: String, val relative: String) {
        override fun toString(): String = label
    }

    data class InvalidCase(val label: String, val input: String, val position: TextPosition, val reason: String) {
        override fun toString(): String = label
    }

    data class RangeCase(val label: String, val input: String, val unit: String) {
        override fun toString(): String = label
    }

    data class ZoneFailureCase(val label: String, val zone: String, val suggestions: List<String>) {
        override fun toString(): String = label
    }

    companion object {
        private val NOW: Instant = Instant.parse("2023-11-15T01:13:20Z")
        private const val UTC = "UTC"
        private const val NEW_YORK = "America/New_York"
        private const val KOLKATA = "Asia/Kolkata"
        private const val KATHMANDU = "Asia/Kathmandu"
        private const val CHATHAM = "Pacific/Chatham"
        private const val LORD_HOWE = "Australia/Lord_Howe"
        private const val AUTO = TimestampTool.UNIT_AUTO
        private const val S = TimestampTool.UNIT_SECONDS
        private const val MS = TimestampTool.UNIT_MILLISECONDS
        private const val US = TimestampTool.UNIT_MICROSECONDS
        private const val NS = TimestampTool.UNIT_NANOSECONDS
        private const val INCOMPLETE = "the timestamp is incomplete and a digit is expected here"
        private const val UNRECOGNIZED = "the text is not a recognized date and time"
        private const val RANGE_REASON =
            "the value is outside the supported range -999999999-01-01T18:00:00Z to +999999999-12-31T05:59:59.999999999Z"
        private val MAX_SECONDS: Long = TimestampTool.MAX_INSTANT.epochSecond
        private val MIN_SECONDS: Long = TimestampTool.MIN_INSTANT.epochSecond
        private val MAX_NANOS: BigInteger = BigInteger.valueOf(MAX_SECONDS).multiply(BigInteger.valueOf(1_000_000_000L))
            .add(BigInteger.valueOf(TimestampTool.MAX_INSTANT.nano.toLong()))

        private fun character(value: String): String =
            "\"$value\" cannot appear in a Unix timestamp, which contains only an optional sign, digits, " +
                "and an optional decimal fraction"

        private fun invalidDate(detail: String): String = "the text is not a valid date and time: $detail"

        private fun gap(local: String, zone: String, shifted: String): String =
            "$local does not exist in $zone because of a daylight saving transition, so the time was moved forward to $shifted."

        private fun overlap(local: String, zone: String, chosen: String): String =
            "$local occurs twice in $zone because of a daylight saving transition, so the earlier offset was used: $chosen."

        private fun at(column: Int, line: Int = 1): TextPosition = TextPosition(line, column)

        @JvmStatic
        fun unitCases(): List<UnitCase> = listOf(
            UnitCase("zero", "0", AUTO, S, "1970-01-01T00:00:00Z", "0"),
            UnitCase("negative zero", "-0", AUTO, S, "1970-01-01T00:00:00Z", "0"),
            UnitCase("negative one second", "-1", S, S, "1969-12-31T23:59:59Z", "-1"),
            UnitCase("negative day detected", "-86400", AUTO, S, "1969-12-31T00:00:00Z", "-86400"),
            UnitCase("explicit plus sign", "+1700000000", AUTO, S, "2023-11-14T22:13:20Z", "1700000000"),
            UnitCase("leading zeros ignored", "000000000000000000001700000000", AUTO, S, "2023-11-14T22:13:20Z", "1700000000"),
            UnitCase("seconds fraction", "1700000000.25", S, S, "2023-11-14T22:13:20.250Z", "1700000000.25"),
            UnitCase("sub-nanosecond floors", "1.0000000005", S, S, "1970-01-01T00:00:01Z", "1"),
            UnitCase("negative sub-nanosecond floors", "-1.0000000005", S, S, "1969-12-31T23:59:58.999999999Z", "-1.000000001"),
            UnitCase("negative microsecond fraction", "-0.000001", S, S, "1969-12-31T23:59:59.999999Z", "-0.000001"),
            UnitCase("milliseconds fraction", "1.5", MS, MS, "1970-01-01T00:00:00.001500Z", "1.5"),
            UnitCase("eleven digits are seconds", "10000000000", AUTO, S, "2286-11-20T17:46:40Z", "10000000000"),
            UnitCase("twelve digits are milliseconds", "100000000000", AUTO, MS, "1973-03-03T09:46:40Z", "100000000000"),
            UnitCase("negative twelve digits", "-100000000000", AUTO, MS, "1966-10-31T14:13:20Z", "-100000000000"),
            UnitCase("fourteen digits are milliseconds", "99999999999999", AUTO, MS, "5138-11-16T09:46:39.999Z", "99999999999999"),
            UnitCase("fifteen digits are microseconds", "100000000000000", AUTO, US, "1973-03-03T09:46:40Z", "100000000000000"),
            UnitCase(
                "seventeen digits are microseconds",
                "99999999999999999",
                AUTO,
                US,
                "5138-11-16T09:46:39.999999Z",
                "99999999999999999"
            ),
            UnitCase("eighteen digits are nanoseconds", "100000000000000000", AUTO, NS, "1973-03-03T09:46:40Z", "100000000000000000"),
            UnitCase("explicit microseconds", "1700000000123", US, US, "1970-01-20T16:13:20.000123Z", "1700000000123"),
            UnitCase(
                "nineteen digits are nanoseconds",
                "1700000000123456789",
                AUTO,
                NS,
                "2023-11-14T22:13:20.123456789Z",
                "1700000000123456789"
            )
        )

        @JvmStatic
        fun zoneCases(): List<ZoneCase> = listOf(
            ZoneCase("UTC epoch", "0", AUTO, UTC, "1970-01-01 00:00:00 +00:00", "1970-01-01 00:00:00 +00:00"),
            ZoneCase("Kolkata", "1700000000", AUTO, KOLKATA, "2023-11-15 03:43:20 +05:30", "2023-11-14 22:13:20 +00:00"),
            ZoneCase("Kolkata fraction", "1700000000.5", S, KOLKATA, "2023-11-15 03:43:20.5 +05:30", "2023-11-14 22:13:20.5 +00:00"),
            ZoneCase(
                "Kathmandu milliseconds",
                "1700000000123",
                AUTO,
                KATHMANDU,
                "2023-11-15 03:58:20.123 +05:45",
                "2023-11-14 22:13:20.123 +00:00"
            ),
            ZoneCase("Chatham daylight", "1700000000", AUTO, CHATHAM, "2023-11-15 11:58:20 +13:45", "2023-11-14 22:13:20 +00:00"),
            ZoneCase("Chatham standard", "1720000000", AUTO, CHATHAM, "2024-07-03 22:31:40 +12:45", "2024-07-03 09:46:40 +00:00"),
            ZoneCase("Lord Howe daylight", "1700000000", AUTO, LORD_HOWE, "2023-11-15 09:13:20 +11:00", "2023-11-14 22:13:20 +00:00"),
            ZoneCase("Lord Howe standard", "1720000000", AUTO, LORD_HOWE, "2024-07-03 20:16:40 +10:30", "2024-07-03 09:46:40 +00:00"),
            ZoneCase(
                "Lord Howe before half-hour shift",
                "1728142199",
                AUTO,
                LORD_HOWE,
                "2024-10-06 01:59:59 +10:30",
                "2024-10-05 15:29:59 +00:00"
            ),
            ZoneCase(
                "Lord Howe after half-hour shift",
                "1728142200",
                AUTO,
                LORD_HOWE,
                "2024-10-06 02:30:00 +11:00",
                "2024-10-05 15:30:00 +00:00"
            ),
            ZoneCase("New York before DST start", "1710053999", AUTO, NEW_YORK, "2024-03-10 01:59:59 -05:00", "2024-03-10 06:59:59 +00:00"),
            ZoneCase("New York at DST start", "1710054000", AUTO, NEW_YORK, "2024-03-10 03:00:00 -04:00", "2024-03-10 07:00:00 +00:00"),
            ZoneCase("New York before DST end", "1730613599", AUTO, NEW_YORK, "2024-11-03 01:59:59 -04:00", "2024-11-03 05:59:59 +00:00"),
            ZoneCase("New York at DST end", "1730613600", AUTO, NEW_YORK, "2024-11-03 01:00:00 -05:00", "2024-11-03 06:00:00 +00:00"),
            ZoneCase(
                "Monrovia seconds offset",
                "0",
                AUTO,
                "Africa/Monrovia",
                "1969-12-31 23:15:30 -00:44:30",
                "1970-01-01 00:00:00 +00:00"
            )
        )

        @JvmStatic
        fun isoCases(): List<IsoCase> = listOf(
            IsoCase("UTC whole seconds", "1700000000", AUTO, UTC, "2023-11-14T22:13:20Z", "2023-11-14T22:13:20Z"),
            IsoCase("Kolkata whole seconds", "1700000000", AUTO, KOLKATA, "2023-11-15T03:43:20+05:30", "2023-11-14T22:13:20Z"),
            IsoCase("tenth of a second", "1700000000.1", S, KOLKATA, "2023-11-15T03:43:20.1+05:30", "2023-11-14T22:13:20.100Z"),
            IsoCase(
                "Kathmandu microseconds",
                "1700000000123456",
                AUTO,
                KATHMANDU,
                "2023-11-15T03:58:20.123456+05:45",
                "2023-11-14T22:13:20.123456Z"
            ),
            IsoCase(
                "New York single nanosecond",
                "1700000000000000001",
                AUTO,
                NEW_YORK,
                "2023-11-14T17:13:20.000000001-05:00",
                "2023-11-14T22:13:20.000000001Z"
            ),
            IsoCase("negative millisecond", "-1", MS, UTC, "1969-12-31T23:59:59.999Z", "1969-12-31T23:59:59.999Z"),
            IsoCase("Chatham standard", "1720000000", AUTO, CHATHAM, "2024-07-03T22:31:40+12:45", "2024-07-03T09:46:40Z"),
            IsoCase("Monrovia seconds offset", "0", AUTO, "Africa/Monrovia", "1969-12-31T23:15:30-00:44:30", "1970-01-01T00:00:00Z"),
            IsoCase(
                "date-time in overlap",
                "2024-11-03 01:30:00",
                AUTO,
                NEW_YORK,
                "2024-11-03T01:30:00-04:00",
                "2024-11-03T05:30:00Z"
            ),
            IsoCase("maximum seconds", MAX_SECONDS.toString(), S, UTC, "+999999999-12-31T05:59:59Z", "+999999999-12-31T05:59:59Z"),
            IsoCase(
                "maximum seconds in Kolkata",
                MAX_SECONDS.toString(),
                S,
                KOLKATA,
                "+999999999-12-31T11:29:59+05:30",
                "+999999999-12-31T05:59:59Z"
            ),
            IsoCase(
                "maximum nanoseconds",
                MAX_NANOS.toString(),
                NS,
                UTC,
                "+999999999-12-31T05:59:59.999999999Z",
                "+999999999-12-31T05:59:59.999999999Z"
            ),
            IsoCase("minimum seconds", MIN_SECONDS.toString(), S, UTC, "-999999999-01-01T18:00:00Z", "-999999999-01-01T18:00:00Z"),
            IsoCase(
                "maximum date-time at +18:00",
                "+999999999-12-31T23:59:59.999999999+18:00",
                AUTO,
                UTC,
                "+999999999-12-31T05:59:59.999999999Z",
                "+999999999-12-31T05:59:59.999999999Z"
            ),
            IsoCase(
                "minimum date-time at -18:00",
                "-999999999-01-01T00:00:00-18:00",
                AUTO,
                UTC,
                "-999999999-01-01T18:00:00Z",
                "-999999999-01-01T18:00:00Z"
            )
        )

        @JvmStatic
        fun reverseZoneCases(): List<ReverseCase> = listOf(
            ReverseCase("UTC", "2023-11-14 22:13:20", UTC, "1700000000", emptyList()),
            ReverseCase("Kolkata", "2023-11-15 03:43:20", KOLKATA, "1700000000", emptyList()),
            ReverseCase("Kathmandu", "2023-11-15 03:58:20", KATHMANDU, "1700000000", emptyList()),
            ReverseCase("Chatham daylight", "2023-11-15 11:58:20", CHATHAM, "1700000000", emptyList()),
            ReverseCase("Chatham standard", "2024-07-03 22:31:40", CHATHAM, "1720000000", emptyList()),
            ReverseCase("Lord Howe daylight", "2023-11-15 09:13:20", LORD_HOWE, "1700000000", emptyList()),
            ReverseCase("Lord Howe standard", "2024-07-03 20:16:40", LORD_HOWE, "1720000000", emptyList()),
            ReverseCase(
                "Lord Howe half-hour gap",
                "2024-10-06 02:15:00",
                LORD_HOWE,
                "1728143100",
                listOf(gap("2024-10-06T02:15", LORD_HOWE, "2024-10-06 02:45:00 +11:00"))
            ),
            ReverseCase(
                "Lord Howe half-hour overlap",
                "2024-04-07 01:45:00",
                LORD_HOWE,
                "1712414700",
                listOf(overlap("2024-04-07T01:45", LORD_HOWE, "2024-04-07 01:45:00 +11:00"))
            ),
            ReverseCase("New York before gap", "2024-03-10 01:59:59", NEW_YORK, "1710053999", emptyList()),
            ReverseCase(
                "New York gap",
                "2024-03-10 02:30:00",
                NEW_YORK,
                "1710055800",
                listOf(gap("2024-03-10T02:30", NEW_YORK, "2024-03-10 03:30:00 -04:00"))
            ),
            ReverseCase(
                "region in brackets gap",
                "2024-03-10T02:30[America/New_York]",
                UTC,
                "1710055800",
                listOf(gap("2024-03-10T02:30", NEW_YORK, "2024-03-10 03:30:00 -04:00"))
            ),
            ReverseCase("New York after gap", "2024-03-10 03:00:00", NEW_YORK, "1710054000", emptyList()),
            ReverseCase(
                "New York overlap",
                "2024-11-03 01:30:00",
                NEW_YORK,
                "1730611800",
                listOf(overlap("2024-11-03T01:30", NEW_YORK, "2024-11-03 01:30:00 -04:00"))
            ),
            ReverseCase("New York overlap with offset", "2024-11-03T01:30:00-05:00", NEW_YORK, "1730615400", emptyList()),
            ReverseCase("New York after overlap", "2024-11-03 02:00:00", NEW_YORK, "1730617200", emptyList())
        )

        @JvmStatic
        fun formatCases(): List<FormatCase> = listOf(
            FormatCase("ISO T with Z", "2023-11-14T22:13:20Z", KOLKATA, AUTO, "1700000000"),
            FormatCase("ISO space with Z", "2023-11-14 22:13:20Z", KOLKATA, AUTO, "1700000000"),
            FormatCase("ISO lower case", "2023-11-14t22:13:20z", KOLKATA, AUTO, "1700000000"),
            FormatCase("ISO colon offset", "2023-11-15T03:43:20+05:30", UTC, AUTO, "1700000000"),
            FormatCase("ISO compact offset", "2023-11-15T03:43:20+0530", UTC, AUTO, "1700000000"),
            FormatCase("ISO space with offset", "2023-11-15 03:43:20+05:30", UTC, AUTO, "1700000000"),
            FormatCase("ISO offset and region", "2023-11-14T17:13:20-05:00[America/New_York]", UTC, AUTO, "1700000000"),
            FormatCase("ISO region only", "2023-11-15T03:43:20[Asia/Kolkata]", UTC, AUTO, "1700000000"),
            FormatCase("ISO local in selected zone", "2023-11-15 03:43:20", KOLKATA, AUTO, "1700000000"),
            FormatCase("ISO without seconds", "2023-11-14T22:13", UTC, AUTO, "1699999980"),
            FormatCase("ISO fraction", "2023-11-14T22:13:20.5Z", UTC, AUTO, "1700000000.5"),
            FormatCase("ISO nanoseconds unit", "2023-11-14T22:13:20.123456789Z", UTC, NS, "1700000000123456789"),
            FormatCase("ISO microseconds unit", "2023-11-14T22:13:20.123456789Z", UTC, US, "1700000000123456.789"),
            FormatCase("ISO milliseconds unit", "2023-11-14T22:13:20.123456789Z", UTC, MS, "1700000000123.456789"),
            FormatCase("date only in UTC", "2023-11-15", UTC, AUTO, "1700006400"),
            FormatCase("date only in Kolkata", "2023-11-15", KOLKATA, AUTO, "1699986600"),
            FormatCase("RFC 1123 GMT", "Tue, 14 Nov 2023 22:13:20 GMT", KOLKATA, AUTO, "1700000000"),
            FormatCase("RFC 1123 offset", "Wed, 15 Nov 2023 03:43:20 +0530", UTC, AUTO, "1700000000"),
            FormatCase("RFC 1123 without weekday", "14 Nov 2023 22:13:20 +0530", UTC, AUTO, "1699980200")
        )

        @JvmStatic
        fun relativeCases(): List<RelativeCase> = listOf(
            RelativeCase("same instant", "1700010800", "now"),
            RelativeCase("half a second ahead", "1700010800.5", "now"),
            RelativeCase("one second ahead", "1700010801", "in 1 second"),
            RelativeCase("one second behind", "1700010799", "1 second ago"),
            RelativeCase("one minute behind", "1700010740", "1 minute ago"),
            RelativeCase("two minutes behind", "1700010680", "2 minutes ago"),
            RelativeCase("three hours behind", "1700000000", "3 hours ago"),
            RelativeCase("one hour ahead", "1700014400", "in 1 hour"),
            RelativeCase("one day ahead", "1700097200", "in 1 day"),
            RelativeCase("three days behind", "1699751600", "3 days ago"),
            RelativeCase("one month ahead", "2023-12-15T01:13:20Z", "in 1 month"),
            RelativeCase("one month behind", "2023-10-15T01:13:20Z", "1 month ago"),
            RelativeCase("eleven months ahead", "2024-11-15T01:13:19Z", "in 11 months"),
            RelativeCase("one year ahead", "2024-11-15T01:13:20Z", "in 1 year"),
            RelativeCase("two years behind", "2021-11-15T01:13:20Z", "2 years ago"),
            RelativeCase("epoch", "0", "53 years ago")
        )

        @JvmStatic
        fun invalidTimestampCases(): List<InvalidCase> = listOf(
            InvalidCase("bad digit", "17000x0000", at(6), character("x")),
            InvalidCase("trailing junk", "1700000000abc", at(11), character("a")),
            InvalidCase("inner space", "  12 34", at(5), character(" ")),
            InvalidCase("sign only plus", "+", at(2), INCOMPLETE),
            InvalidCase("sign only minus", "-", at(2), INCOMPLETE),
            InvalidCase("leading point", ".5", at(1), character(".")),
            InvalidCase("signed leading point", "-.5", at(2), character(".")),
            InvalidCase("second point", "1.2.3", at(4), character(".")),
            InvalidCase("double sign", "--5", at(2), character("-")),
            InvalidCase("exponent", "1e10", at(2), character("e")),
            InvalidCase("hex prefix", "0x1F", at(2), character("x")),
            InvalidCase("grouping comma", "1,000", at(2), character(",")),
            InvalidCase("non-ASCII digits", "١٢٣", at(1), character("١")),
            InvalidCase("emoji", "12😀", at(3), character("😀")),
            InvalidCase("second line", "\t\n 42x", at(4, 2), character("x")),
            InvalidCase("missing fraction digits", "7.\n", at(3), INCOMPLETE)
        )

        @JvmStatic
        fun invalidDateTimeCases(): List<InvalidCase> = listOf(
            InvalidCase("February 30", "2024-02-30", at(1), invalidDate("Invalid date 'FEBRUARY 30'")),
            InvalidCase("February 30 with time", "2024-02-30T10:00:00Z", at(1), invalidDate("Invalid date 'FEBRUARY 30'")),
            InvalidCase(
                "February 29 in a common year",
                "2023-02-29",
                at(1),
                invalidDate("Invalid date 'February 29' as '2023' is not a leap year")
            ),
            InvalidCase("month 13", "2024-13-01", at(1), invalidDate("Invalid value for MonthOfYear (valid values 1 - 12): 13")),
            InvalidCase("hour 25", "2024-01-15T25:00", at(1), invalidDate("Invalid value for HourOfDay (valid values 0 - 23): 25")),
            InvalidCase("bad minute digit", "2024-01-15T10:3x", at(15), UNRECOGNIZED),
            InvalidCase("bad separator", "2024-01-15X10:30", at(11), UNRECOGNIZED),
            InvalidCase("bad separator after spaces", "  2024-01-15X10:30", at(13), UNRECOGNIZED),
            InvalidCase("unknown region", "2024-01-15T10:30:00[Mars/Olympus]", at(20), UNRECOGNIZED),
            InvalidCase("RFC 1123 unknown zone", "Tue, 14 Nov 2023 22:13:20 XYZ", at(27), UNRECOGNIZED),
            InvalidCase(
                "RFC 1123 wrong weekday",
                "Mon, 14 Nov 2023 22:13:20 GMT",
                at(1),
                invalidDate("Conflict found: Field DayOfWeek 2 differs from DayOfWeek 1 derived from 2023-11-14")
            ),
            InvalidCase("word", "yesterday", at(1), UNRECOGNIZED)
        )

        @JvmStatic
        fun rangeCases(): List<RangeCase> = listOf(
            RangeCase("one second past maximum", (MAX_SECONDS + 1).toString(), S),
            RangeCase("one second before minimum", (MIN_SECONDS - 1).toString(), S),
            RangeCase("one nanosecond past maximum", MAX_NANOS.add(BigInteger.ONE).toString(), NS),
            RangeCase("eighteen digit seconds", "100000000000000000", S),
            RangeCase("negative eighteen digit seconds", "-100000000000000000", S),
            RangeCase("fraction far past maximum", "99999999999999999999.5", S),
            RangeCase("forty digits detected", "1" + "0".repeat(39), AUTO),
            RangeCase("forty-one digits", "1" + "0".repeat(40), AUTO),
            RangeCase("date-time past maximum", "+999999999-12-31T23:59:59Z", AUTO),
            RangeCase("local date-time past maximum", "+999999999-12-31T23:59:59", AUTO),
            RangeCase("date-time before minimum", "-999999999-01-01T00:00:00Z", AUTO)
        )

        @JvmStatic
        fun unknownZoneCases(): List<ZoneFailureCase> = listOf(
            ZoneFailureCase("no match", "Mars/Olympus", listOf("UTC")),
            ZoneFailureCase("city in lower case", "paris", listOf("Europe/Paris")),
            ZoneFailureCase("city only", "Kolkata", listOf("Asia/Kolkata")),
            ZoneFailureCase("underscore city", "new_york", listOf("America/New_York")),
            ZoneFailureCase("mixed case city", "Lord_howe", listOf("Australia/Lord_Howe")),
            ZoneFailureCase("lower case UTC", "utc", listOf("Etc/UTC", "UTC")),
            ZoneFailureCase("blank", "   ", listOf("UTC")),
            ZoneFailureCase("offset", "+05:30", listOf("UTC"))
        )
    }
}
