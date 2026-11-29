package com.sk.devutils.util.inspect

import com.cronutils.descriptor.CronDescriptor
import com.cronutils.model.Cron
import com.cronutils.model.CronType
import com.cronutils.model.definition.CronDefinition
import com.cronutils.model.definition.CronDefinitionBuilder
import com.cronutils.model.field.CronFieldName
import com.cronutils.model.field.constraint.FieldConstraints
import com.cronutils.model.field.expression.visitor.ValidationFieldExpressionVisitor
import com.cronutils.model.field.value.SpecialChar
import com.cronutils.model.time.ExecutionTime
import com.cronutils.parser.CronParser
import com.cronutils.parser.CronParserField
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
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
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException

class CronTool(
    private val clock: Clock = Clock.systemUTC(),
    defaultZone: ZoneId = ZoneId.systemDefault(),
    private val descriptionLocale: Locale = Locale.ENGLISH
) : Utility {

    private class CronToken(val text: String, val offset: Int)

    private class CronParsed(
        val format: String,
        val detected: Boolean,
        val tokens: List<CronToken>,
        val cron: Cron
    )

    private class Settings(
        val mode: String,
        val format: String,
        val count: Int,
        val zone: ZoneId,
        val builder: Map<String, String>
    )

    val defaultZoneId: String = defaultZone.id.takeIf { it in ZONE_ID_SET } ?: ZONE_UTC

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.cron.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.cron.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, MODE_PARSE),
            UtilityOption.Choice(OPTION_FORMAT, label(OPTION_FORMAT), FORMATS, FORMAT_AUTO),
            UtilityOption.IntRange(OPTION_COUNT, label(OPTION_COUNT), MIN_COUNT, MAX_COUNT, DEFAULT_COUNT),
            UtilityOption.Choice(OPTION_ZONE, label(OPTION_ZONE), ZONE_IDS, defaultZoneId, rawLabels = true)
        ) + BUILDER_FIELDS.map { UtilityOption.TextField(it, label(it), "", false, visibleWhen = builderCondition(it)) },
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        if (settings.mode == MODE_BUILD) return builderFindings(settings)
        return try {
            parseExpression(decode(request), settings.format)
            emptyList()
        } catch (invalid: CronExpressionException) {
            listOf(UtilityFinding(null, invalid.reason, invalid.allowedValues, invalid.position))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val settings = settingsOf(request.options)
        checkCancelled(request.cancellation)
        val parsed = if (settings.mode == MODE_BUILD) {
            val builderFailure = builderFindings(settings).firstOrNull()
            require(builderFailure == null) { "${builderFailure?.optionKey}: ${builderFailure?.reason}" }
            parseExpression(compose(settings.format, settings.builder), settings.format)
        } else {
            parseExpression(decode(request), settings.format)
        }
        checkCancelled(request.cancellation)
        val start = ZonedDateTime.now(clock).withZoneSameInstant(settings.zone)
        val runs = nextRuns(parsed.cron, start, settings.count, request.cancellation)
        val description = describe(parsed.cron)
        val warnings = ArrayList<String>()
        if (description == null) warnings += Messages.text("utility.cron.warning.description")
        if (runs.isEmpty()) {
            warnings += Messages.text("utility.cron.warning.noRuns", ISO_ZONED.format(start))
        } else if (runs.size < settings.count) {
            warnings += Messages.text("utility.cron.warning.fewerRuns", runs.size.toString(), settings.count.toString())
        }
        val shownDescription = description ?: Messages.text("utility.cron.description.unavailable")
        return UtilityResult(
            output = outputOf(parsed, shownDescription, settings, runs).toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = detailsOf(parsed, shownDescription, settings, runs),
            warnings = warnings,
            preview = PreviewModel.KeyValueTable(rowsOf(parsed, shownDescription, settings, runs))
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun parseExpression(text: String, requested: String): CronParsed {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) throw failureAt(text, 0, null, Messages.text("utility.cron.invalid.empty"), emptyList())
        val detected = requested == FORMAT_AUTO
        val format = if (detected) detectFormat(text, tokens) else requested
        val fields = fieldsOf(format)
        val minimum = if (format == FORMAT_UNIX) UNIX_FIELDS.size else QUARTZ_MIN_FIELDS
        if (tokens.size !in minimum..fields.size) {
            val reason = Messages.text(
                "utility.cron.invalid.count.$format",
                tokens.size.toString()
            )
            throw failureAt(text, countOffset(tokens, fields.size), null, reason, emptyList())
        }
        val definition = definitionOf(format)
        tokens.forEachIndexed { index, token -> checkField(text, definition, fields[index], token) }
        if (format == FORMAT_QUARTZ) checkQuartzDays(text, definition, tokens)
        val normalized = tokens.joinToString(" ") { it.text }
        val cron = try {
            CronParser(definition).parse(normalized)
        } catch (invalid: IllegalArgumentException) {
            val reason = Messages.text("utility.cron.invalid.expression", invalid.message.orEmpty())
            throw failureAt(text, tokens.first().offset, null, reason, emptyList())
        }
        return CronParsed(format, detected, tokens, cron)
    }

    private fun detectFormat(text: String, tokens: List<CronToken>): String = when (tokens.size) {
        UNIX_FIELDS.size -> FORMAT_UNIX
        in QUARTZ_MIN_FIELDS..QUARTZ_FIELDS.size -> FORMAT_QUARTZ
        else -> throw failureAt(
            text,
            countOffset(tokens, QUARTZ_FIELDS.size),
            null,
            Messages.text("utility.cron.invalid.count.AUTO", tokens.size.toString()),
            emptyList()
        )
    }

    private fun countOffset(tokens: List<CronToken>, maximum: Int): Int =
        if (tokens.size > maximum) tokens[maximum].offset else tokens.last().let { it.offset + it.text.length }

    private fun checkField(text: String, definition: CronDefinition, field: String, token: CronToken) {
        val fieldDefinition = definition.getFieldDefinition(CRON_FIELD_NAMES.getValue(field))
        val constraints = fieldDefinition.constraints
        val value = token.text.uppercase(Locale.ROOT)
        val valid = !value.endsWith(",") && !value.contains('|') && try {
            val parsed = CronParserField(fieldDefinition.fieldName, constraints, fieldDefinition.isOptional).parse(value)
            parsed.expression.accept(ValidationFieldExpressionVisitor(constraints))
            true
        } catch (invalid: RuntimeException) {
            false
        }
        if (valid) return
        val allowed = allowedValues(field, definition, constraints)
        val reason = Messages.text(
            "utility.cron.invalid.field",
            fieldLabel(field),
            token.text,
            allowed.joinToString(ALLOWED_SEPARATOR)
        )
        throw failureAt(text, token.offset, field, reason, allowed)
    }

    private fun checkQuartzDays(text: String, definition: CronDefinition, tokens: List<CronToken>) {
        val dayOfMonthUnset = tokens[QUARTZ_FIELDS.indexOf(FIELD_DAY_OF_MONTH)].text == NO_VALUE
        val dayOfWeekToken = tokens[QUARTZ_FIELDS.indexOf(FIELD_DAY_OF_WEEK)]
        if (dayOfMonthUnset != (dayOfWeekToken.text == NO_VALUE)) return
        val constraints = definition.getFieldDefinition(CronFieldName.DAY_OF_WEEK).constraints
        val allowed = allowedValues(FIELD_DAY_OF_WEEK, definition, constraints)
        val reason = Messages.text(
            "utility.cron.invalid.dayConflict",
            fieldLabel(FIELD_DAY_OF_WEEK),
            dayOfWeekToken.text,
            fieldLabel(FIELD_DAY_OF_MONTH),
            allowed.joinToString(ALLOWED_SEPARATOR)
        )
        throw failureAt(text, dayOfWeekToken.offset, FIELD_DAY_OF_WEEK, reason, allowed)
    }

    private fun allowedValues(field: String, definition: CronDefinition, constraints: FieldConstraints): List<String> {
        val values = ArrayList<String>()
        values += Messages.text(
            "utility.cron.allowed.range",
            constraints.startRange.toString(),
            constraints.endRange.toString()
        )
        if (field == FIELD_DAY_OF_WEEK) {
            val sundayKey = if (definition == UNIX_DEFINITION) "unix" else "quartz"
            values += Messages.text("utility.cron.allowed.sunday.$sundayKey")
        }
        val names = constraints.stringMappingKeySet.sortedBy { constraints.getStringMappingValue(it) }
        if (names.isNotEmpty()) values += Messages.text("utility.cron.allowed.names", names.joinToString(","))
        COMMON_ALLOWED_KEYS.forEach { values += Messages.text("utility.cron.allowed.$it") }
        SPECIAL_CHAR_KEYS.forEach { (special, key) ->
            if (special in constraints.specialChars) values += Messages.text("utility.cron.allowed.$key")
        }
        return values
    }

    private fun builderFindings(settings: Settings): List<UtilityFinding> {
        val used = settings.builder.filterKeys { settings.format != FORMAT_UNIX || it in UNIX_FIELDS }
        val spaced = used.entries.firstOrNull { (_, value) -> value.trim().any(Char::isWhitespace) }
        if (spaced != null) {
            val reason = Messages.text("utility.cron.invalid.builderSpace", fieldLabel(spaced.key))
            return listOf(UtilityFinding(spaced.key, reason, emptyList(), null))
        }
        return try {
            parseExpression(compose(settings.format, settings.builder), settings.format)
            emptyList()
        } catch (invalid: CronExpressionException) {
            listOf(UtilityFinding(invalid.field, invalid.reason, invalid.allowedValues, null))
        }
    }

    private fun nextRuns(
        cron: Cron,
        start: ZonedDateTime,
        count: Int,
        cancellation: CancellationToken
    ): List<ZonedDateTime> {
        val execution = try {
            ExecutionTime.forCron(cron)
        } catch (unsupported: RuntimeException) {
            return emptyList()
        }
        val runs = ArrayList<ZonedDateTime>(count)
        var cursor = start
        while (runs.size < count) {
            checkCancelled(cancellation)
            val next = try {
                execution.nextExecution(cursor).orElse(null)
            } catch (exhausted: RuntimeException) {
                null
            }
            if (next == null || !next.isAfter(cursor)) break
            runs += next
            cursor = next
        }
        return runs
    }

    private fun describe(cron: Cron): String? = try {
        CronDescriptor.instance(descriptionLocale).describe(cron)?.trim()?.ifEmpty { null }
    } catch (unsupported: RuntimeException) {
        null
    }

    private fun outputOf(
        parsed: CronParsed,
        description: String,
        settings: Settings,
        runs: List<ZonedDateTime>
    ): String {
        val lines = ArrayList<String>()
        lines += Messages.text("utility.cron.line.expression", expressionOf(parsed))
        lines += Messages.text("utility.cron.line.format", formatText(parsed))
        lines += Messages.text("utility.cron.line.description", description)
        if (runs.isEmpty()) {
            lines += Messages.text("utility.cron.line.noRuns")
        } else {
            lines += Messages.text("utility.cron.line.runs", runs.size.toString(), settings.zone.id)
            runs.forEachIndexed { index, run ->
                lines += Messages.text("utility.cron.line.run", (index + 1).toString(), zonedText(run), utcText(run))
            }
        }
        return lines.joinToString(LINE_FEED)
    }

    private fun detailsOf(
        parsed: CronParsed,
        description: String,
        settings: Settings,
        runs: List<ZonedDateTime>
    ): LinkedHashMap<String, String> {
        val details = linkedMapOf(
            DETAIL_MODE to settings.mode,
            DETAIL_EXPRESSION to expressionOf(parsed),
            DETAIL_FORMAT to parsed.format,
            DETAIL_FORMAT_DETECTED to parsed.detected.toString(),
            DETAIL_FIELD_COUNT to parsed.tokens.size.toString(),
            DETAIL_DESCRIPTION to description,
            DETAIL_ZONE to settings.zone.id,
            DETAIL_COUNT to settings.count.toString(),
            DETAIL_RUN_COUNT to runs.size.toString()
        )
        fieldsOf(parsed.format).zip(parsed.tokens).forEach { (field, token) ->
            details[DETAIL_FIELD_PREFIX + field] = token.text
        }
        runs.forEachIndexed { index, run ->
            details[DETAIL_RUN_PREFIX + (index + 1)] = zonedText(run)
            details[DETAIL_RUN_UTC_PREFIX + (index + 1)] = utcText(run)
        }
        return details
    }

    private fun rowsOf(
        parsed: CronParsed,
        description: String,
        settings: Settings,
        runs: List<ZonedDateTime>
    ): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        rows += Messages.text("utility.cron.row.expression") to expressionOf(parsed)
        rows += Messages.text("utility.cron.row.format") to formatText(parsed)
        rows += Messages.text("utility.cron.row.description") to description
        fieldsOf(parsed.format).zip(parsed.tokens).forEach { (field, token) -> rows += label(field) to token.text }
        rows += Messages.text("utility.cron.row.zone") to settings.zone.id
        runs.forEachIndexed { index, run ->
            rows += Messages.text("utility.cron.row.run", (index + 1).toString()) to
                Messages.text("utility.cron.row.runValue", zonedText(run), utcText(run))
        }
        return rows
    }

    private fun expressionOf(parsed: CronParsed): String = parsed.tokens.joinToString(" ") { it.text }

    private fun formatText(parsed: CronParsed): String {
        val name = Messages.text("utility.cron.format.${parsed.format}")
        return if (parsed.detected) Messages.text("utility.cron.format.detected", name) else name
    }

    private fun zonedText(run: ZonedDateTime): String = ISO_ZONED.format(run)

    private fun utcText(run: ZonedDateTime): String = DateTimeFormatter.ISO_INSTANT.format(run.toInstant())

    private fun tokenize(text: String): List<CronToken> {
        val tokens = ArrayList<CronToken>()
        var index = 0
        while (index < text.length) {
            if (text[index].isWhitespace()) {
                index++
                continue
            }
            val start = index
            while (index < text.length && !text[index].isWhitespace()) index++
            tokens += CronToken(text.substring(start, index), start)
        }
        return tokens
    }

    private fun failureAt(
        text: String,
        offset: Int,
        field: String?,
        reason: String,
        allowed: List<String>
    ): CronExpressionException = CronExpressionException(positionAt(text, offset), offset, field, reason, allowed)

    private fun positionAt(text: String, offset: Int): TextPosition {
        val end = offset.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun decode(request: UtilityRequest): String =
        String(request.input, request.charset).removePrefix(BYTE_ORDER_MARK)

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> =
        descriptor.options.mapNotNull { option ->
            val value = options[option.key]?.trim() ?: return@mapNotNull null
            when (option) {
                is UtilityOption.Choice -> choiceFinding(option, value)
                is UtilityOption.IntRange -> countFinding(option, value)
                else -> null
            }
        }

    private fun choiceFinding(option: UtilityOption.Choice, value: String): UtilityFinding? {
        if (value in option.values) return null
        if (option.key != OPTION_ZONE) {
            return UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
        }
        val matches = if (value.isEmpty()) emptyList() else ZONE_IDS.filter { it.contains(value, ignoreCase = true) }
        val suggestions = matches.take(MAX_ZONE_SUGGESTIONS).ifEmpty { listOf(ZONE_UTC) }
        return UtilityFinding(option.key, Messages.text("utility.cron.invalid.zone", value), suggestions, null)
    }

    private fun countFinding(option: UtilityOption.IntRange, value: String): UtilityFinding? {
        val number = value.toIntOrNull()
        if (number != null && number in option.min..option.max) return null
        val minimum = option.min.toString()
        val maximum = option.max.toString()
        return UtilityFinding(
            option.key,
            Messages.text("option.invalid.integer", minimum, maximum),
            listOf(Messages.text("option.allowed.range", minimum, maximum)),
            null
        )
    }

    private fun settingsOf(options: Map<String, String>): Settings = Settings(
        mode = options[OPTION_MODE]?.trim() ?: MODE_PARSE,
        format = options[OPTION_FORMAT]?.trim() ?: FORMAT_AUTO,
        count = options[OPTION_COUNT]?.trim()?.toIntOrNull() ?: DEFAULT_COUNT,
        zone = ZoneId.of(options[OPTION_ZONE]?.trim() ?: defaultZoneId),
        builder = BUILDER_FIELDS.associateWith { options[it].orEmpty() }
    )

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "cron"
        const val OPTION_MODE = "mode"
        const val OPTION_FORMAT = "format"
        const val OPTION_COUNT = "count"
        const val OPTION_ZONE = "zone"
        const val FIELD_SECOND = "second"
        const val FIELD_MINUTE = "minute"
        const val FIELD_HOUR = "hour"
        const val FIELD_DAY_OF_MONTH = "dayOfMonth"
        const val FIELD_MONTH = "month"
        const val FIELD_DAY_OF_WEEK = "dayOfWeek"
        const val FIELD_YEAR = "year"
        const val MODE_PARSE = "PARSE"
        const val MODE_BUILD = "BUILD"
        const val FORMAT_AUTO = "AUTO"
        const val FORMAT_UNIX = "UNIX"
        const val FORMAT_QUARTZ = "QUARTZ"
        const val MIN_COUNT = 1
        const val MAX_COUNT = 100
        const val DEFAULT_COUNT = 10
        const val ZONE_UTC = "UTC"
        const val ANY_VALUE = "*"
        const val NO_VALUE = "?"
        const val DEFAULT_QUARTZ_SECOND = "0"
        const val DETAIL_MODE = "mode"
        const val DETAIL_EXPRESSION = "expression"
        const val DETAIL_FORMAT = "format"
        const val DETAIL_FORMAT_DETECTED = "formatDetected"
        const val DETAIL_FIELD_COUNT = "fieldCount"
        const val DETAIL_DESCRIPTION = "description"
        const val DETAIL_ZONE = "zone"
        const val DETAIL_COUNT = "count"
        const val DETAIL_RUN_COUNT = "runCount"
        const val DETAIL_FIELD_PREFIX = "field."
        const val DETAIL_RUN_PREFIX = "run."
        const val DETAIL_RUN_UTC_PREFIX = "runUtc."
        val MODES: List<String> = listOf(MODE_PARSE, MODE_BUILD)
        val FORMATS: List<String> = listOf(FORMAT_AUTO, FORMAT_UNIX, FORMAT_QUARTZ)
        val UNIX_FIELDS: List<String> = listOf(FIELD_MINUTE, FIELD_HOUR, FIELD_DAY_OF_MONTH, FIELD_MONTH, FIELD_DAY_OF_WEEK)
        val QUARTZ_FIELDS: List<String> = listOf(FIELD_SECOND) + UNIX_FIELDS + FIELD_YEAR
        val BUILDER_FIELDS: List<String> = QUARTZ_FIELDS
        val ZONE_IDS: List<String> = ZoneId.getAvailableZoneIds().sorted()
        private const val QUARTZ_MIN_FIELDS = 6
        private const val MAX_ZONE_SUGGESTIONS = 8
        private const val ALLOWED_SEPARATOR = "; "
        private const val LINE_FEED = "\n"
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private val ZONE_ID_SET: Set<String> = ZONE_IDS.toHashSet()
        private val UNIX_DEFINITION: CronDefinition = CronDefinitionBuilder.instanceDefinitionFor(CronType.UNIX)
        private val QUARTZ_DEFINITION: CronDefinition = CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ)
        private val ISO_ZONED: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        private val COMMON_ALLOWED_KEYS: List<String> = listOf("any", "list", "span", "step")
        private val SPECIAL_CHAR_KEYS: List<Pair<SpecialChar, String>> = listOf(
            SpecialChar.QUESTION_MARK to "none",
            SpecialChar.L to "last",
            SpecialChar.W to "weekday",
            SpecialChar.LW to "lastWeekday",
            SpecialChar.HASH to "nth"
        )
        private val CRON_FIELD_NAMES: Map<String, CronFieldName> = mapOf(
            FIELD_SECOND to CronFieldName.SECOND,
            FIELD_MINUTE to CronFieldName.MINUTE,
            FIELD_HOUR to CronFieldName.HOUR,
            FIELD_DAY_OF_MONTH to CronFieldName.DAY_OF_MONTH,
            FIELD_MONTH to CronFieldName.MONTH,
            FIELD_DAY_OF_WEEK to CronFieldName.DAY_OF_WEEK,
            FIELD_YEAR to CronFieldName.YEAR
        )

        fun fieldsOf(format: String): List<String> = if (format == FORMAT_UNIX) UNIX_FIELDS else QUARTZ_FIELDS

        private fun builderCondition(field: String): OptionCondition {
            val building = OptionCondition.Equals(OPTION_MODE, MODE_BUILD)
            if (field in UNIX_FIELDS) return building
            return OptionCondition.All(building, OptionCondition.Not(OptionCondition.Equals(OPTION_FORMAT, FORMAT_UNIX)))
        }

        fun compose(format: String, fields: Map<String, String>): String {
            val values = fields.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
            val quartz = format == FORMAT_QUARTZ ||
                (format == FORMAT_AUTO && (FIELD_SECOND in values || FIELD_YEAR in values))
            if (!quartz) return UNIX_FIELDS.joinToString(" ") { values[it] ?: ANY_VALUE }
            val dayOfWeek = values[FIELD_DAY_OF_WEEK]
            val dayOfMonth = values[FIELD_DAY_OF_MONTH]
                ?: if (dayOfWeek != null && dayOfWeek != NO_VALUE) NO_VALUE else ANY_VALUE
            val resolvedDayOfWeek = dayOfWeek ?: if (dayOfMonth == NO_VALUE) ANY_VALUE else NO_VALUE
            val parts = listOf(
                values[FIELD_SECOND] ?: DEFAULT_QUARTZ_SECOND,
                values[FIELD_MINUTE] ?: ANY_VALUE,
                values[FIELD_HOUR] ?: ANY_VALUE,
                dayOfMonth,
                values[FIELD_MONTH] ?: ANY_VALUE,
                resolvedDayOfWeek
            ) + listOfNotNull(values[FIELD_YEAR])
            return parts.joinToString(" ")
        }

        private fun definitionOf(format: String): CronDefinition =
            if (format == FORMAT_UNIX) UNIX_DEFINITION else QUARTZ_DEFINITION

        private fun fieldLabel(field: String): String = Messages.text("utility.cron.field.$field")

        private fun label(optionKey: String): String = Messages.text("utility.cron.option.$optionKey")
    }
}
