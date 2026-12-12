package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.text.ParseException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimestampToolTest {
    private val now: Instant = Instant.parse("2023-11-15T01:13:20Z")
    private val tool = TimestampTool(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("UTC"))

    private fun request(
        text: String,
        direction: String = TimestampTool.DIRECTION_AUTO,
        unit: String = TimestampTool.UNIT_AUTO,
        zone: String = "Asia/Kolkata",
        additionalZones: String = ""
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(
            TimestampTool.OPTION_DIRECTION to direction,
            TimestampTool.OPTION_UNIT to unit,
            TimestampTool.OPTION_ZONE to zone,
            TimestampTool.OPTION_ADDITIONAL_ZONES to additionalZones
        ),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    @Test
    fun descriptorDeclaresConversionToolWithDirectionUnitAndZoneOptions() {
        val descriptor = tool.descriptor
        assertEquals("timestamp", descriptor.id)
        assertEquals(UtilityCategory.CONVERSION, descriptor.category)
        assertEquals(listOf("direction", "unit", "zone", "additionalZones"), descriptor.options.map { it.key })
        val zone = descriptor.options[2] as UtilityOption.Choice
        assertEquals("UTC", zone.default)
        assertTrue("Asia/Kolkata" in zone.values)
        assertEquals(zone.values.sorted(), zone.values)
        assertFalse(tool.supportsStreaming())
        assertEquals("UTC", TimestampTool(Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.ofHours(3)).defaultZoneId)
    }

    @Test
    fun secondsShowZoneUtcIsoEpochUnitsAndRelativeDescription() {
        val result = tool.run(request("  1700000000\n"))
        val expected = listOf(
            "Timestamp (seconds, detected from the digit count): 1700000000",
            "Time zone Asia/Kolkata: 2023-11-15 03:43:20 +05:30",
            "UTC: 2023-11-14 22:13:20 +00:00",
            "ISO 8601: 2023-11-15T03:43:20+05:30",
            "ISO 8601 (UTC): 2023-11-14T22:13:20Z",
            "Unix seconds: 1700000000",
            "Unix milliseconds: 1700000000000",
            "Unix microseconds: 1700000000000000",
            "Unix nanoseconds: 1700000000000000000",
            "Relative: 3 hours ago"
        )
        assertEquals(expected, result.output.toString(Charsets.UTF_8).lines())
        assertEquals("seconds", result.details[TimestampTool.DETAIL_UNIT])
        assertEquals("true", result.details[TimestampTool.DETAIL_UNIT_DETECTED])
        val rows = (result.preview as PreviewModel.KeyValueTable).rows
        assertEquals("Input" to "Unix timestamp", rows[0])
        assertEquals(11, rows.size)
        assertTrue(tool.validate(request("1700000000")).isEmpty())
    }

    @Test
    fun detectsAndAcceptsMillisecondsMicrosecondsAndFractions() {
        val millis = tool.run(request("1700000000123"))
        assertEquals("milliseconds", millis.details[TimestampTool.DETAIL_UNIT])
        assertEquals("2023-11-14T22:13:20.123Z", millis.details[TimestampTool.DETAIL_ISO_UTC])
        val micros = tool.run(request("1700000000123456"))
        assertEquals("microseconds", micros.details[TimestampTool.DETAIL_UNIT])
        assertEquals("1700000000.123456", micros.details[TimestampTool.DETAIL_SECONDS])
        val explicit = tool.run(request("1700000000", unit = TimestampTool.UNIT_MILLISECONDS, zone = "UTC"))
        assertEquals("1970-01-20T16:13:20Z", explicit.details[TimestampTool.DETAIL_ISO_UTC])
        assertEquals("false", explicit.details[TimestampTool.DETAIL_UNIT_DETECTED])
        val fraction = tool.run(request("-1.5", unit = TimestampTool.UNIT_SECONDS))
        assertEquals("1969-12-31T23:59:58.500Z", fraction.details[TimestampTool.DETAIL_ISO_UTC])
        assertEquals("-1500", fraction.details[TimestampTool.DETAIL_MILLISECONDS])
    }

    @Test
    fun dateTimeConvertsBackToTimestampInSelectedUnit() {
        val local = tool.run(request("2023-11-15 03:43:20", unit = TimestampTool.UNIT_MILLISECONDS))
        assertEquals("1700000000000", local.details[TimestampTool.DETAIL_TIMESTAMP])
        assertEquals("dateTime", local.details[TimestampTool.DETAIL_SOURCE])
        assertEquals("Timestamp (milliseconds): 1700000000000", local.output.toString(Charsets.UTF_8).lines()[0])
        val offset = tool.run(request("2023-11-14T22:13:20Z", direction = TimestampTool.DIRECTION_TO_TIMESTAMP))
        assertEquals("1700000000", offset.details[TimestampTool.DETAIL_TIMESTAMP])
        val zoned = tool.run(request("2023-11-14T23:13:20+01:00[Europe/Paris]"))
        assertEquals("1700000000", zoned.details[TimestampTool.DETAIL_SECONDS])
        val rfc = tool.run(request("Tue, 14 Nov 2023 22:13:20 GMT"))
        assertEquals("1700000000", rfc.details[TimestampTool.DETAIL_SECONDS])
        val future = tool.run(request("2023-11-17", zone = "UTC"))
        assertEquals("in 1 day", future.details[TimestampTool.DETAIL_RELATIVE])
        val gap = tool.run(request("2024-03-10T02:30", zone = "America/New_York"))
        assertEquals(1, gap.warnings.size)
    }

    @Test
    fun additionalZonesShowTheSameInstantAcrossDatesAndDstTransitions() {
        val result = tool.run(request(
            "2024-03-10T02:30",
            zone = "America/New_York",
            additionalZones = "America/New_York,Asia/Tokyo,America/Los_Angeles"
        ))
        assertEquals(1, result.warnings.size)
        assertEquals("2024-03-10 03:30:00 -04:00", result.details[TimestampTool.DETAIL_ZONED])
        assertEquals("2024-03-09 23:30:00 -08:00", result.details["zone.America/Los_Angeles"])
        assertEquals("2024-03-10 16:30:00 +09:00", result.details["zone.Asia/Tokyo"])
        assertNull(result.details["zone.America/New_York"])
        val timeline = result.preview as PreviewModel.TimeZoneTimeline
        assertEquals(Instant.parse("2024-03-10T07:30:00Z"), timeline.instant)
        assertEquals(3, timeline.zones.size)
        val rows = timeline.rows
        assertTrue(("Time zone Asia/Tokyo" to "2024-03-10 16:30:00 +09:00") in rows)
        assertTrue(result.output.toString(Charsets.UTF_8).contains("Time zone America/Los_Angeles: 2024-03-09 23:30:00 -08:00"))
        val fractional = tool.run(request(
            "0.123456789",
            unit = TimestampTool.UNIT_SECONDS,
            zone = "UTC",
            additionalZones = "Pacific/Kiritimati,Pacific/Pago_Pago"
        ))
        assertEquals("1969-12-31 13:00:00.123456789 -11:00", fractional.details["zone.Pacific/Pago_Pago"])
        assertEquals("1969-12-31 13:20:00.123456789 -10:40", fractional.details["zone.Pacific/Kiritimati"])
        val sameZone = tool.run(request("0", zone = "UTC", additionalZones = "UTC"))
        assertTrue(sameZone.preview is PreviewModel.KeyValueTable)
    }

    @Test
    fun additionalZonesRejectUnknownAndTooManyValues() {
        val invalid = request("0", additionalZones = "UTC,Mars/Olympus")
        assertEquals(TimestampTool.OPTION_ADDITIONAL_ZONES, tool.validate(invalid).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(invalid) }
        val zones = ZoneId.getAvailableZoneIds().sorted()
        val max = request("0", additionalZones = zones.take(16).joinToString(","))
        assertTrue(tool.validate(max).isEmpty())
        val excessive = request("0", additionalZones = zones.take(17).joinToString(","))
        assertEquals(TimestampTool.OPTION_ADDITIONAL_ZONES, tool.validate(excessive).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(excessive) }
    }

    @Test
    fun nowFillsTheCurrentTimestampForEmptyInputOrNowDirection() {
        val empty = tool.run(request("   ", unit = TimestampTool.UNIT_MILLISECONDS))
        assertEquals(now.toEpochMilli().toString(), empty.details[TimestampTool.DETAIL_TIMESTAMP])
        assertEquals("now", empty.details[TimestampTool.DETAIL_RELATIVE])
        val direction = tool.run(request("ignored", direction = TimestampTool.DIRECTION_NOW))
        assertEquals(now.epochSecond.toString(), direction.details[TimestampTool.DETAIL_TIMESTAMP])
        assertEquals("now", direction.details[TimestampTool.DETAIL_SOURCE])
    }

    @Test
    fun invalidTimestampReportsCharacterPositionAndFormatNotice() {
        val findings = tool.validate(request("\n 17000x0000", direction = TimestampTool.DIRECTION_TO_DATE_TIME))
        assertEquals(1, findings.size)
        assertEquals(TextPosition(2, 7), findings[0].position)
        assertNull(findings[0].optionKey)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.noticeFor(TimestampTool.ID, findings[0]).kind)
        assertFailsWith<TimestampValueException> { tool.run(request("17000x0000", direction = TimestampTool.DIRECTION_TO_DATE_TIME)) }
        assertEquals(TextPosition(1, 4), tool.validate(request("12.", unit = TimestampTool.UNIT_SECONDS))[0].position)
    }

    @Test
    fun invalidDateTimeOutOfRangeAndUnknownZoneAreReported() {
        val date = tool.validate(request("2024-01-15T10:3x"))
        assertEquals(TextPosition(1, 15), date[0].position)
        val failure = assertFailsWith<DateTimeParseException> { tool.run(request("2024-02-30")) }
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
        assertTrue(tool.validate(request("2024-02-30"))[0].reason.contains("FEBRUARY 30"))
        val range = tool.validate(request("99999999999999999999", unit = TimestampTool.UNIT_SECONDS))
        assertNull(range[0].position)
        assertTrue(range[0].reason.contains("+999999999-12-31T05:59:59.999999999Z"))
        assertFailsWith<ParseException> { tool.run(request("99999999999999999999", unit = TimestampTool.UNIT_SECONDS)) }
        val zone = tool.validate(request("0", zone = "Mars/Olympus"))
        assertEquals(TimestampTool.OPTION_ZONE, zone[0].optionKey)
        assertEquals(listOf("UTC"), zone[0].allowedValues)
        assertTrue("Europe/Paris" in tool.validate(request("0", zone = "paris"))[0].allowedValues)
        assertFailsWith<IllegalArgumentException> { tool.run(request("0", unit = "weeks")) }
    }
}
