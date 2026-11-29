package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CronToolTest {
    private val now: Instant = Instant.parse("2024-01-15T10:30:00Z")
    private val tool = CronTool(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("UTC"))

    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(CronTool.OPTION_ZONE to "UTC", CronTool.OPTION_COUNT to "3") + options,
        charset = Charsets.UTF_8,
        cancellation = cancellation,
        progress = ProgressSink.IGNORED
    )

    @Test
    fun descriptorDeclaresInspectionToolWithBuilderFields() {
        val descriptor = tool.descriptor
        assertEquals("cron", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(
            listOf("mode", "format", "count", "zone", "second", "minute", "hour", "dayOfMonth", "month", "dayOfWeek", "year"),
            descriptor.options.map { it.key }
        )
    }

    @Test
    fun unixExpressionIsDetectedDescribedAndListsNextRuns() {
        val result = tool.run(request("0 9 * * 1-5"))
        assertEquals(CronTool.FORMAT_UNIX, result.details[CronTool.DETAIL_FORMAT])
        assertEquals("true", result.details[CronTool.DETAIL_FORMAT_DETECTED])
        assertTrue(result.details.getValue(CronTool.DETAIL_DESCRIPTION).isNotBlank())
        assertEquals("2024-01-16T09:00:00Z", result.details["run.1"])
        assertEquals("2024-01-18T09:00:00Z", result.details["run.3"])
        assertEquals("3", result.details[CronTool.DETAIL_RUN_COUNT])
        assertEquals("9", result.details["field.hour"])
        assertTrue(result.preview is PreviewModel.KeyValueTable)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun quartzExpressionRunsInSelectedZoneWithUtc() {
        val result = tool.run(
            request("0 0 9 ? * MON-FRI", mapOf(CronTool.OPTION_ZONE to "Asia/Kolkata", CronTool.OPTION_COUNT to "1"))
        )
        assertEquals(CronTool.FORMAT_QUARTZ, result.details[CronTool.DETAIL_FORMAT])
        assertEquals("2024-01-16T09:00:00+05:30", result.details["run.1"])
        assertEquals("2024-01-16T03:30:00Z", result.details["runUtc.1"])
        assertTrue(String(result.output, Charsets.UTF_8).contains("2024-01-16T03:30:00Z"))
    }

    @Test
    fun invalidFieldIsNamedWithColumnAndAllowedValues() {
        val findings = tool.validate(request("0 25 * * *"))
        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals(TextPosition(1, 3), finding.position)
        assertTrue(finding.reason.contains("hour"))
        assertTrue(finding.allowedValues.any { it.contains("0-23") })
        val failure = assertFailsWith<CronExpressionException> { tool.run(request("0 25 * * *")) }
        assertEquals(CronTool.FIELD_HOUR, failure.field)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(failure))
    }

    @Test
    fun quartzDayConflictAndFieldCountAreReported() {
        val conflict = tool.validate(request("0 0 12 * * MON")).single()
        assertEquals(TextPosition(1, 12), conflict.position)
        assertTrue(conflict.reason.contains("day-of-week"))
        val count = tool.validate(request("0 0 12 * * ?", mapOf(CronTool.OPTION_FORMAT to CronTool.FORMAT_UNIX))).single()
        assertEquals(TextPosition(1, 12), count.position)
    }

    @Test
    fun impossibleDateWarnsAboutNoRuns() {
        val result = tool.run(request("0 0 30 2 *"))
        assertEquals("0", result.details[CronTool.DETAIL_RUN_COUNT])
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun builderModeComposesTheExpression() {
        val options = mapOf(
            CronTool.OPTION_MODE to CronTool.MODE_BUILD,
            CronTool.OPTION_FORMAT to CronTool.FORMAT_QUARTZ,
            CronTool.FIELD_MINUTE to "0/15",
            CronTool.FIELD_HOUR to "9",
            CronTool.FIELD_DAY_OF_WEEK to "MON"
        )
        assertTrue(tool.validate(request("", options)).isEmpty())
        val result = tool.run(request("", options))
        assertEquals("0 0/15 9 ? * MON", result.details[CronTool.DETAIL_EXPRESSION])
        assertEquals("* 9 * * *", CronTool.compose(CronTool.FORMAT_AUTO, mapOf(CronTool.FIELD_HOUR to "9")))
        val invalid = tool.validate(request("", options + (CronTool.FIELD_MINUTE to "99"))).single()
        assertEquals(CronTool.FIELD_MINUTE, invalid.optionKey)
        assertTrue(invalid.allowedValues.isNotEmpty())
    }

    @Test
    fun cancelledRequestStops() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("* * * * *", cancellation = cancelled)) }
    }
}
