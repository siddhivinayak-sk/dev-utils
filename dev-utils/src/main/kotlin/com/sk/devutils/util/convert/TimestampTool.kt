package com.sk.devutils.util.convert

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Clock
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAccessor
import java.time.temporal.TemporalQueries
import java.util.Locale

class TimestampTool(
    private val clock: Clock = Clock.systemUTC(),
    defaultZone: ZoneId = ZoneId.systemDefault()
) : Utility {

    private enum class Scale(val key: String, val nanos: Long) {
        SECONDS(UNIT_SECONDS, 1_000_000_000L),
        MILLISECONDS(UNIT_MILLISECONDS, 1_000_000L),
        MICROSECONDS(UNIT_MICROSECONDS, 1_000L),
        NANOSECONDS(UNIT_NANOSECONDS, 1L)
    }

    private data class Settings(val direction: String, val unit: String, val zone: ZoneId, val additionalZones: List<ZoneId>)

    private data class Conversion(
        val instant: Instant,
        val source: String,
        val scale: Scale,
        val detected: Boolean,
        val warnings: List<String>
    )

    val defaultZoneId: String = defaultZone.id.takeIf { it in ZONE_ID_SET } ?: ZONE_UTC
    private val additionalZonesOption = UtilityOption.MultiChoice(
        OPTION_ADDITIONAL_ZONES,
        Messages.text("utility.timestamp.option.additionalZones"),
        ZONE_IDS,
        emptyList(),
        rawLabels = true
    )

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.timestamp.name"),
        category = UtilityCategory.CONVERSION,
        summary = Messages.text("utility.timestamp.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(
                OPTION_DIRECTION,
                Messages.text("utility.timestamp.option.direction"),
                DIRECTIONS,
                DIRECTION_AUTO
            ),
            UtilityOption.Choice(OPTION_UNIT, Messages.text("utility.timestamp.option.unit"), UNITS, UNIT_AUTO),
            UtilityOption.Choice(
                OPTION_ZONE,
                Messages.text("utility.timestamp.option.zone"),
                ZONE_IDS,
                defaultZoneId,
                rawLabels = true
            ),
            additionalZonesOption
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val text = String(request.input, request.charset)
        return try {
            convert(text, settingsOf(request.options))
            emptyList()
        } catch (invalid: TimestampValueException) {
            listOf(UtilityFinding(null, invalid.reason, emptyList(), invalid.position))
        } catch (range: TimestampRangeException) {
            listOf(UtilityFinding(null, range.reason, emptyList(), null))
        } catch (parse: DateTimeParseException) {
            listOf(UtilityFinding(null, dateTimeReason(parse), emptyList(), positionAt(text, parse.errorIndex)))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        val conversion = convert(String(request.input, request.charset), settings)
        val values = detailsOf(conversion, settings.zone)
        val rows = LINE_KEYS.map { key -> labelFor(key, conversion, settings.zone) to values.getValue(key) }.toMutableList()
        val additionalZones = settings.additionalZones.filterNot { it == settings.zone }
        for (zone in additionalZones) {
            if (request.cancellation.cancelled) throw java.util.concurrent.CancellationException(ID)
            val value = DISPLAY_FORMAT.format(conversion.instant.atZone(zone))
            values["zone.${zone.id}"] = value
            rows += Messages.text("utility.timestamp.row.additionalZone", zone.id) to value
        }
        val lines = rows.map { (label, value) -> Messages.text("utility.timestamp.line", label, value) }
        val sourceRow = Messages.text("utility.timestamp.row.source") to
            Messages.text("utility.timestamp.source.${conversion.source}")
        val previewRows = listOf(sourceRow) + rows
        val preview = if (additionalZones.isEmpty()) PreviewModel.KeyValueTable(previewRows)
            else PreviewModel.TimeZoneTimeline(conversion.instant, listOf(settings.zone) + additionalZones, previewRows)
        return UtilityResult(
            output = lines.joinToString("\n").toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = values,
            warnings = conversion.warnings,
            preview = preview
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun convert(text: String, settings: Settings): Conversion {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || settings.direction == DIRECTION_NOW) {
            return Conversion(clock.instant(), SOURCE_NOW, reverseScale(settings.unit), false, emptyList())
        }
        val start = text.indexOfFirst { !it.isWhitespace() }
        val numeric = when (settings.direction) {
            DIRECTION_TO_DATE_TIME -> true
            DIRECTION_TO_TIMESTAMP -> false
            else -> trimmed.removePrefix("+").removePrefix("-").let { body ->
                body.isNotEmpty() && body.all { it in '0'..'9' || it == '.' }
            }
        }
        return if (numeric) {
            fromTimestamp(text, trimmed, start, settings.unit)
        } else {
            fromDateTime(text, trimmed, start, settings)
        }
    }

    private fun fromTimestamp(text: String, trimmed: String, start: Int, unit: String): Conversion {
        var index = 0
        if (index < trimmed.length && (trimmed[index] == '+' || trimmed[index] == '-')) index++
        val integerStart = index
        while (index < trimmed.length && trimmed[index] in '0'..'9') index++
        if (index == integerStart) throw invalidAt(text, start + index)
        val integerEnd = index
        if (index < trimmed.length && trimmed[index] == '.') {
            index++
            val fractionStart = index
            while (index < trimmed.length && trimmed[index] in '0'..'9') index++
            if (index == fractionStart) throw invalidAt(text, start + index)
        }
        if (index < trimmed.length) throw invalidAt(text, start + index)
        val integerDigits = trimmed.substring(integerStart, integerEnd).trimStart('0').length.coerceAtLeast(1)
        if (integerDigits > MAX_INTEGER_DIGITS) throw rangeFailure()
        val detected = unit == UNIT_AUTO
        val scale = if (detected) detectScale(integerDigits) else scaleOf(unit)
        val nanos = BigDecimal(trimmed).multiply(BigDecimal.valueOf(scale.nanos))
            .setScale(0, RoundingMode.FLOOR)
            .toBigIntegerExact()
        return Conversion(instantOf(nanos), SOURCE_TIMESTAMP, scale, detected, emptyList())
    }

    private fun fromDateTime(text: String, trimmed: String, start: Int, settings: Settings): Conversion {
        val parsed = parseDateTime(text, trimmed, start)
        val date = parsed.query(TemporalQueries.localDate())
        val time = parsed.query(TemporalQueries.localTime()) ?: LocalTime.MIDNIGHT
        val local = LocalDateTime.of(date, time)
        val offset = parsed.query(TemporalQueries.offset())
        val region = parsed.query(TemporalQueries.zoneId())
        val target = region ?: offset ?: settings.zone
        val zoned = try {
            ZonedDateTime.ofLocal(local, target, offset)
        } catch (outside: DateTimeException) {
            throw rangeFailure()
        }
        val warnings = if (offset == null) transitionWarnings(local, target, zoned) else emptyList()
        val instant = zoned.toInstant()
        instantOf(nanosOf(instant))
        return Conversion(instant, SOURCE_DATE_TIME, reverseScale(settings.unit), false, warnings)
    }

    private fun parseDateTime(text: String, trimmed: String, start: Int): TemporalAccessor {
        var best: DateTimeParseException? = null
        var bestReach = -1
        for (formatter in DATE_TIME_FORMATS) {
            try {
                return formatter.parse(trimmed)
            } catch (failure: DateTimeParseException) {
                val reach = if (failure.cause != null) trimmed.length + 1 else failure.errorIndex
                if (reach > bestReach) {
                    best = failure
                    bestReach = reach
                }
            }
        }
        val failure = requireNotNull(best)
        throw DateTimeParseException(failure.message.orEmpty(), text, start + failure.errorIndex, failure)
    }

    private fun transitionWarnings(local: LocalDateTime, zone: ZoneId, zoned: ZonedDateTime): List<String> {
        val valid = zone.rules.getValidOffsets(local)
        val shown = DISPLAY_FORMAT.format(local.atOffset(zoned.offset))
        return when {
            valid.isEmpty() -> listOf(
                Messages.text("utility.timestamp.warning.gap", local.toString(), zone.id, DISPLAY_FORMAT.format(zoned))
            )
            valid.size > 1 -> listOf(
                Messages.text("utility.timestamp.warning.overlap", local.toString(), zone.id, shown)
            )
            else -> emptyList()
        }
    }

    private fun detailsOf(conversion: Conversion, zone: ZoneId): LinkedHashMap<String, String> {
        val instant = conversion.instant
        val nanos = nanosOf(instant)
        val zoned = instant.atZone(zone)
        val utc = instant.atZone(ZoneOffset.UTC)
        return linkedMapOf(
            DETAIL_SOURCE to conversion.source,
            DETAIL_UNIT to conversion.scale.key,
            DETAIL_UNIT_DETECTED to conversion.detected.toString(),
            DETAIL_ZONE to zone.id,
            DETAIL_TIMESTAMP to inScale(nanos, conversion.scale),
            DETAIL_ZONED to DISPLAY_FORMAT.format(zoned),
            DETAIL_UTC to DISPLAY_FORMAT.format(utc),
            DETAIL_ISO to DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(zoned),
            DETAIL_ISO_UTC to DateTimeFormatter.ISO_INSTANT.format(instant),
            DETAIL_SECONDS to inScale(nanos, Scale.SECONDS),
            DETAIL_MILLISECONDS to inScale(nanos, Scale.MILLISECONDS),
            DETAIL_MICROSECONDS to inScale(nanos, Scale.MICROSECONDS),
            DETAIL_NANOSECONDS to inScale(nanos, Scale.NANOSECONDS),
            DETAIL_RELATIVE to relative(instant)
        )
    }

    private fun labelFor(key: String, conversion: Conversion, zone: ZoneId): String {
        val unitName = Messages.text("utility.timestamp.unit.${conversion.scale.key}")
        val labelKey = if (key == DETAIL_TIMESTAMP && conversion.detected) "$key.detected" else key
        return Messages.text("utility.timestamp.row.$labelKey", unitName, zone.id)
    }

    private fun relative(instant: Instant): String {
        val now = clock.instant()
        val from = OffsetDateTime.ofInstant(minOf(now, instant), ZoneOffset.UTC)
        val to = OffsetDateTime.ofInstant(maxOf(now, instant), ZoneOffset.UTC)
        val unit = RELATIVE_UNITS.firstOrNull { it.between(from, to) >= 1 }
            ?: return Messages.text("utility.timestamp.relative.now")
        val count = unit.between(from, to)
        val plurality = if (count == 1L) "one" else "other"
        val amount = Messages.text("utility.timestamp.relative.${unit.name.lowercase(Locale.ROOT)}.$plurality", count.toString())
        val direction = if (instant.isBefore(now)) "past" else "future"
        return Messages.text("utility.timestamp.relative.$direction", amount)
    }

    private fun inScale(nanos: BigInteger, scale: Scale): String =
        BigDecimal(nanos).divide(BigDecimal.valueOf(scale.nanos)).stripTrailingZeros().toPlainString()

    private fun detectScale(integerDigits: Int): Scale = when {
        integerDigits <= AUTO_SECONDS_MAX_DIGITS -> Scale.SECONDS
        integerDigits <= AUTO_MILLISECONDS_MAX_DIGITS -> Scale.MILLISECONDS
        integerDigits <= AUTO_MICROSECONDS_MAX_DIGITS -> Scale.MICROSECONDS
        else -> Scale.NANOSECONDS
    }

    private fun scaleOf(unit: String): Scale = Scale.entries.first { it.key == unit }

    private fun reverseScale(unit: String): Scale = if (unit == UNIT_AUTO) Scale.SECONDS else scaleOf(unit)

    private fun instantOf(nanos: BigInteger): Instant {
        if (nanos < MIN_NANOS || nanos > MAX_NANOS) throw rangeFailure()
        val parts = nanos.divideAndRemainder(BILLION)
        return Instant.ofEpochSecond(parts[0].longValueExact(), parts[1].longValueExact())
    }

    private fun rangeFailure(): TimestampRangeException =
        TimestampRangeException(Messages.text("utility.timestamp.invalid.range", MIN_INSTANT.toString(), MAX_INSTANT.toString()))

    private fun invalidAt(text: String, index: Int): TimestampValueException {
        val reason = if (index < text.length && !text.substring(index).isBlank()) {
            val character = String(Character.toChars(text.codePointAt(index)))
            Messages.text("utility.timestamp.invalid.character", character)
        } else {
            Messages.text("utility.timestamp.invalid.incomplete")
        }
        return TimestampValueException(index, positionAt(text, index), reason)
    }

    private fun dateTimeReason(failure: DateTimeParseException): String {
        val detail = generateSequence(failure.cause) { it.cause }
            .firstOrNull { it is DateTimeException && it !is DateTimeParseException }
            ?.message
        return if (detail.isNullOrBlank()) {
            Messages.text("utility.timestamp.invalid.datetime")
        } else {
            Messages.text("utility.timestamp.invalid.datetime.detail", detail)
        }
    }

    private fun positionAt(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option ->
            val value = options[option.key]?.trim() ?: return@mapNotNull null
            when (option) {
                is UtilityOption.Choice -> if (value in option.values) null else if (option.key == OPTION_ZONE) {
                    UtilityFinding(option.key, Messages.text("utility.timestamp.invalid.zone", value), zoneSuggestions(value), null)
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
                }
                is UtilityOption.MultiChoice -> {
                    when {
                        value.length > MAX_ZONE_INPUT_LENGTH ->
                            UtilityFinding(option.key, Messages.text("utility.timestamp.invalid.zones"), emptyList(), null)
                        option.unknownEntries(value).isNotEmpty() ->
                            UtilityFinding(option.key, Messages.text("utility.timestamp.invalid.zones"), emptyList(), null)
                        option.selectionOf(value).size > MAX_ADDITIONAL_ZONES ->
                            UtilityFinding(option.key, Messages.text("utility.timestamp.invalid.zones"), emptyList(), null)
                        else -> null
                    }
                }
                else -> null
            }
        }

    private fun zoneSuggestions(value: String): List<String> {
        val matches = if (value.isEmpty()) emptyList() else ZONE_IDS.filter { it.contains(value, ignoreCase = true) }
        return matches.take(MAX_ZONE_SUGGESTIONS).ifEmpty { listOf(ZONE_UTC) }
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        direction = options[OPTION_DIRECTION]?.trim() ?: DIRECTION_AUTO,
        unit = options[OPTION_UNIT]?.trim() ?: UNIT_AUTO,
        zone = ZoneId.of(options[OPTION_ZONE]?.trim() ?: defaultZoneId),
        additionalZones = additionalZonesOption.selectionOf(options[OPTION_ADDITIONAL_ZONES]).map(ZoneId::of)
    )

    companion object {
        const val ID = "timestamp"
        const val OPTION_DIRECTION = "direction"
        const val OPTION_UNIT = "unit"
        const val OPTION_ZONE = "zone"
        const val OPTION_ADDITIONAL_ZONES = "additionalZones"
        const val DIRECTION_AUTO = "auto"
        const val DIRECTION_TO_DATE_TIME = "timestampToDateTime"
        const val DIRECTION_TO_TIMESTAMP = "dateTimeToTimestamp"
        const val DIRECTION_NOW = "now"
        const val UNIT_AUTO = "auto"
        const val UNIT_SECONDS = "seconds"
        const val UNIT_MILLISECONDS = "milliseconds"
        const val UNIT_MICROSECONDS = "microseconds"
        const val UNIT_NANOSECONDS = "nanoseconds"
        const val ZONE_UTC = "UTC"
        const val SOURCE_TIMESTAMP = "timestamp"
        const val SOURCE_DATE_TIME = "dateTime"
        const val SOURCE_NOW = "now"
        const val DETAIL_SOURCE = "source"
        const val DETAIL_UNIT = "unit"
        const val DETAIL_UNIT_DETECTED = "unitDetected"
        const val DETAIL_ZONE = "zone"
        const val DETAIL_TIMESTAMP = "timestamp"
        const val DETAIL_ZONED = "zoned"
        const val DETAIL_UTC = "utc"
        const val DETAIL_ISO = "iso"
        const val DETAIL_ISO_UTC = "isoUtc"
        const val DETAIL_SECONDS = "seconds"
        const val DETAIL_MILLISECONDS = "milliseconds"
        const val DETAIL_MICROSECONDS = "microseconds"
        const val DETAIL_NANOSECONDS = "nanoseconds"
        const val DETAIL_RELATIVE = "relative"
        const val AUTO_SECONDS_MAX_DIGITS = 11
        const val AUTO_MILLISECONDS_MAX_DIGITS = 14
        const val AUTO_MICROSECONDS_MAX_DIGITS = 17
        val DIRECTIONS: List<String> = listOf(DIRECTION_AUTO, DIRECTION_TO_DATE_TIME, DIRECTION_TO_TIMESTAMP, DIRECTION_NOW)
        val UNITS: List<String> = listOf(UNIT_AUTO, UNIT_SECONDS, UNIT_MILLISECONDS, UNIT_MICROSECONDS, UNIT_NANOSECONDS)
        val ZONE_IDS: List<String> = ZoneId.getAvailableZoneIds().sorted()
        val MIN_INSTANT: Instant = LocalDateTime.MIN.toInstant(ZoneOffset.MIN)
        val MAX_INSTANT: Instant = LocalDateTime.MAX.toInstant(ZoneOffset.MAX)
        private val ZONE_ID_SET: Set<String> = ZONE_IDS.toHashSet()
        private val LINE_KEYS: List<String> = listOf(
            DETAIL_TIMESTAMP,
            DETAIL_ZONED,
            DETAIL_UTC,
            DETAIL_ISO,
            DETAIL_ISO_UTC,
            DETAIL_SECONDS,
            DETAIL_MILLISECONDS,
            DETAIL_MICROSECONDS,
            DETAIL_NANOSECONDS,
            DETAIL_RELATIVE
        )
        private val RELATIVE_UNITS: List<ChronoUnit> = listOf(
            ChronoUnit.YEARS,
            ChronoUnit.MONTHS,
            ChronoUnit.DAYS,
            ChronoUnit.HOURS,
            ChronoUnit.MINUTES,
            ChronoUnit.SECONDS
        )
        private val BILLION: BigInteger = BigInteger.valueOf(1_000_000_000L)
        private val MIN_NANOS: BigInteger = nanosOf(MIN_INSTANT)
        private val MAX_NANOS: BigInteger = nanosOf(MAX_INSTANT)
        private const val MAX_INTEGER_DIGITS = 40
        private const val MAX_ZONE_SUGGESTIONS = 8
        private const val MAX_ADDITIONAL_ZONES = 16
        private const val MAX_ZONE_INPUT_LENGTH = 4096
        private val DISPLAY_FORMAT: DateTimeFormatter = DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendLiteral(' ')
            .appendPattern("HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .appendLiteral(' ')
            .appendOffset("+HH:MM:ss", "+00:00")
            .toFormatter(Locale.ROOT)
            .withChronology(IsoChronology.INSTANCE)
        private val DATE_TIME_FORMATS: List<DateTimeFormatter> = listOf(
            isoFormat('T'),
            isoFormat(' '),
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.RFC_1123_DATE_TIME
        )

        private fun nanosOf(instant: Instant): BigInteger =
            BigInteger.valueOf(instant.epochSecond).multiply(BILLION).add(BigInteger.valueOf(instant.nano.toLong()))

        private fun isoFormat(separator: Char): DateTimeFormatter = DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendLiteral(separator)
            .append(DateTimeFormatter.ISO_LOCAL_TIME)
            .optionalStart()
            .appendOffset("+HH:MM:ss", "Z")
            .optionalEnd()
            .optionalStart()
            .appendOffset("+HHMMss", "Z")
            .optionalEnd()
            .optionalStart()
            .appendLiteral('[')
            .appendZoneRegionId()
            .appendLiteral(']')
            .optionalEnd()
            .toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)
            .withChronology(IsoChronology.INSTANCE)
    }
}
