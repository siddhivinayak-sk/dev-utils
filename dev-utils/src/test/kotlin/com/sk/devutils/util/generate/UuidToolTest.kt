package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UuidToolTest {
    private val vectorInstant = Instant.parse("2022-02-22T19:22:22Z")
    private val fixedClock = Clock.fixed(vectorInstant, ZoneOffset.UTC)
    private val tool = UuidTool(SecureRandom(), fixedClock)

    private class SteppingClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }

    private fun request(
        options: Map<String, String>,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun generated(vararg options: Pair<String, String>): List<String> =
        tool.run(request(mapOf(*options))).output.toString(Charsets.UTF_8).lines()

    private fun uuids(version: Int, count: Int): List<UUID> =
        generated(UuidTool.OPTION_VERSION to version.toString(), UuidTool.OPTION_COUNT to count.toString())
            .map(UUID::fromString)

    @Test
    fun descriptorDeclaresGenerationToolWithUuidOptions() {
        val descriptor = tool.descriptor
        assertEquals("uuid", descriptor.id)
        assertEquals(UtilityCategory.GENERATION, descriptor.category)
        assertEquals(InputKind.NONE, descriptor.inputKind)
        val keys = listOf("version", "count", "namespace", "namespaceUuid", "name", "uppercase", "hyphens", "urn")
        assertEquals(keys, descriptor.options.map { it.key })
        assertEquals(listOf("1", "3", "4", "5", "6", "7"), (descriptor.options[0] as UtilityOption.Choice).values)
        val count = descriptor.options[1] as UtilityOption.IntRange
        assertEquals(1 to 1000, count.min to count.max)
        assertEquals(listOf("dns", "url", "oid", "x500", "custom"), (descriptor.options[2] as UtilityOption.Choice).values)
        assertFalse(tool.supportsStreaming())
        assertFalse(descriptor.isSecurityTool)
    }

    @Test
    fun everyGeneratedVersionCarriesItsVersionAndTheRfcVariant() {
        for (version in listOf(1, 4, 6, 7)) {
            val batch = uuids(version, 50)
            assertEquals(50, batch.toSet().size)
            batch.forEach {
                assertEquals(version, it.version())
                assertEquals(2, it.variant())
            }
        }
        val generator = UuidGenerator(SecureRandom(), fixedClock)
        val v1 = List(2) { generator.next(1) }
        assertEquals(UuidLayout.gregorianTimestamp(vectorInstant), v1[0].timestamp())
        assertEquals(v1[0].timestamp() + 1, v1[1].timestamp())
        assertTrue(v1[0].node() and UuidGenerator.MULTICAST_BIT != 0L)
        val v6 = generator.next(6)
        assertTrue(v6.leastSignificantBits and UuidGenerator.MULTICAST_BIT != 0L)
        assertEquals(v1[0].leastSignificantBits, v6.leastSignificantBits)
        val v7 = generator.next(7)
        assertEquals(vectorInstant.toEpochMilli(), v7.mostSignificantBits ushr 16)
    }

    @Test
    fun layoutsReproduceTheRfc9562TestVectors() {
        val timestamp = UuidLayout.gregorianTimestamp(vectorInstant)
        assertEquals(0x01EC9414C232AB00L, timestamp)
        val node = 0x9F6BDECED846L
        assertEquals("c232ab00-9414-11ec-b3c8-9f6bdeced846", UuidLayout.timeV1(timestamp, 0x33C8, node).toString())
        assertEquals("1ec9414c-232a-6b00-b3c8-9f6bdeced846", UuidLayout.timeV6(timestamp, 0x33C8, node).toString())
        val v7 = UuidLayout.unixV7(0x017F22E279B0L, 0xCC3, 0x18C4DC0C0C07398FL)
        assertEquals("017f22e2-79b0-7cc3-98c4-dc0c0c07398f", v7.toString())
        val v4 = UuidLayout.randomV4(ByteArray(16) { 0xFF.toByte() })
        assertEquals("ffffffff-ffff-4fff-bfff-ffffffffffff", v4.toString())
        assertFailsWith<IllegalArgumentException> { UuidLayout.randomV4(ByteArray(15)) }
    }

    @Test
    fun nameBasedVersionsMatchRfc9562VectorsAndAreDeterministic() {
        val dns = UuidLayout.NAMESPACE_DNS
        assertEquals("5df41881-3aed-3515-88a7-2f4a814cf09e", UuidLayout.nameBased(3, dns, "www.example.com").toString())
        assertEquals("2ed6657d-e927-568b-95e1-2665a8aea6a2", UuidLayout.nameBased(5, dns, "www.example.com").toString())
        assertFailsWith<IllegalArgumentException> { UuidLayout.nameBased(4, dns, "x") }
        val options = arrayOf(UuidTool.OPTION_VERSION to "5", UuidTool.OPTION_NAME to "www.example.com")
        assertEquals(listOf("2ed6657d-e927-568b-95e1-2665a8aea6a2"), generated(*options))
        assertEquals(generated(*options), generated(*options))
        val custom = generated(
            UuidTool.OPTION_VERSION to "3",
            UuidTool.OPTION_NAMESPACE to "custom",
            UuidTool.OPTION_NAMESPACE_UUID to " {6BA7B8109DAD11D180B400C04FD430C8} ",
            UuidTool.OPTION_NAME to "www.example.com"
        )
        assertEquals(listOf("5df41881-3aed-3515-88a7-2f4a814cf09e"), custom)
        val urlName = UuidLayout.nameBased(5, UuidTool.standardNamespace("url"), "https://example.com")
        assertEquals(5, urlName.version())
        assertEquals(UuidLayout.NAMESPACE_OID, UuidTool.standardNamespace("oid"))
        assertEquals(UuidLayout.NAMESPACE_X500, UuidTool.standardNamespace("x500"))
        assertFailsWith<IllegalArgumentException> { UuidTool.standardNamespace("custom") }
    }

    @Test
    fun nameBasedRunReportsNamespaceAndShowsOneUuidWhenCountIsHigher() {
        val result = tool.run(
            request(mapOf(UuidTool.OPTION_VERSION to "3", UuidTool.OPTION_COUNT to "5", UuidTool.OPTION_NAME to "a"))
        )
        assertEquals(1, result.output.toString(Charsets.UTF_8).lines().size)
        assertEquals(UuidLayout.NAMESPACE_DNS.toString(), result.details[UuidTool.DETAIL_NAMESPACE])
        assertEquals("a", result.details[UuidTool.DETAIL_NAME])
        assertEquals("1", result.details[UuidTool.DETAIL_COUNT])
        assertTrue(result.warnings.single().contains("5 identical copies"))
        val rows = (result.preview as PreviewModel.KeyValueTable).rows
        assertEquals("Version" to "3", rows[0])
        assertEquals(4, rows.size)
    }

    @Test
    fun timeOrderedVersionsStayOrderedWhenTheClockRepeatsOrGoesBack() {
        val batch = uuids(7, 1000)
        assertEquals(batch.map { it.toString() }.sorted(), batch.map { it.toString() })
        assertEquals(1000, batch.toSet().size)
        val clock = SteppingClock(vectorInstant)
        val generator = UuidGenerator(SecureRandom(), clock)
        val first = generator.next(7)
        clock.now = vectorInstant.minusSeconds(5)
        val second = generator.next(7)
        clock.now = vectorInstant.plusMillis(1)
        val third = generator.next(7)
        val ordered = listOf(first, second, third).map { it.toString() }
        assertEquals(ordered.sorted(), ordered)
        assertEquals(vectorInstant.toEpochMilli() + 1, third.mostSignificantBits ushr 16)
        val gregorian = UuidGenerator(SecureRandom(), clock)
        val early = gregorian.next(6)
        clock.now = vectorInstant
        val later = gregorian.next(6)
        assertTrue(later.toString() > early.toString())
        assertFailsWith<IllegalArgumentException> { generator.next(3) }
    }

    @Test
    fun formattingAppliesUppercaseHyphenationAndUrnForm() {
        val uuid = UUID.fromString("2ed6657d-e927-568b-95e1-2665a8aea6a2")
        assertEquals("2ED6657D-E927-568B-95E1-2665A8AEA6A2", UuidLayout.format(uuid, true, true, false))
        assertEquals("2ed6657de927568b95e12665a8aea6a2", UuidLayout.format(uuid, false, false, false))
        assertEquals("urn:uuid:2ED6657D-E927-568B-95E1-2665A8AEA6A2", UuidLayout.format(uuid, true, false, true))
        val lines = generated(
            UuidTool.OPTION_COUNT to "3",
            UuidTool.OPTION_UPPERCASE to "true",
            UuidTool.OPTION_HYPHENS to "false"
        )
        assertEquals(3, lines.size)
        lines.forEach { assertTrue(Regex("[0-9A-F]{32}").matches(it)) }
        val urn = tool.run(request(mapOf(UuidTool.OPTION_URN to "true", UuidTool.OPTION_HYPHENS to "false")))
        assertTrue(urn.output.toString(Charsets.UTF_8).startsWith("urn:uuid:"))
        assertEquals(45, urn.output.size)
        assertTrue(urn.warnings.single().contains("URN"))
        val defaults = tool.run(request(emptyMap()))
        assertEquals(4, UUID.fromString(defaults.output.toString(Charsets.UTF_8)).version())
        assertTrue(defaults.warnings.isEmpty())
        assertNull(defaults.details[UuidTool.DETAIL_NAMESPACE])
    }

    @Test
    fun parseAcceptsCommonFormsAndRejectsOthers() {
        val expected = UuidLayout.NAMESPACE_DNS
        assertEquals(expected, UuidLayout.parse("6ba7b810-9dad-11d1-80b4-00c04fd430c8"))
        assertEquals(expected, UuidLayout.parse("URN:UUID:6BA7B810-9DAD-11D1-80B4-00C04FD430C8"))
        assertEquals(expected, UuidLayout.parse("6ba7b8109dad11d180b400c04fd430c8"))
        assertNull(UuidLayout.parse("6ba7b810-9dad-11d1-80b4-00c04fd430c"))
        assertNull(UuidLayout.parse("1-1-1-1-1"))
        assertNull(UuidLayout.parse("zba7b810-9dad-11d1-80b4-00c04fd430c8"))
    }

    @Test
    fun missingOrInvalidNamespaceYieldsAnOptionFindingWithRemediation() {
        val missing = tool.validate(request(mapOf(UuidTool.OPTION_VERSION to "5", UuidTool.OPTION_NAMESPACE to "custom")))
        val finding = missing.single()
        assertEquals(UuidTool.OPTION_NAMESPACE_UUID, finding.optionKey)
        assertTrue(finding.reason.contains("version 5") && finding.reason.contains("namespace UUID"))
        val notice = RemediationCatalog.noticeFor(UuidTool.ID, finding)
        assertEquals(FailureKind.VALIDATION, notice.kind)
        assertTrue(notice.remediation.contains("6ba7b810-9dad-11d1-80b4-00c04fd430c8"))
        val invalid = tool.validate(
            request(
                mapOf(
                    UuidTool.OPTION_VERSION to "3",
                    UuidTool.OPTION_NAMESPACE to "custom",
                    UuidTool.OPTION_NAMESPACE_UUID to "not-a-uuid"
                )
            )
        ).single()
        assertTrue(invalid.reason.contains("\"not-a-uuid\" is not a UUID"))
        val ignoredForRandom = mapOf(UuidTool.OPTION_NAMESPACE to "custom", UuidTool.OPTION_NAMESPACE_UUID to "x")
        assertTrue(tool.validate(request(ignoredForRandom)).isEmpty())
        val failure = mapOf(UuidTool.OPTION_VERSION to "3", UuidTool.OPTION_NAMESPACE to "custom")
        assertFailsWith<IllegalArgumentException> { tool.run(request(failure)) }
    }

    @Test
    fun invalidOptionsAreReportedAndCancellationStopsGeneration() {
        val findings = tool.validate(
            request(
                mapOf(
                    UuidTool.OPTION_VERSION to "2",
                    UuidTool.OPTION_COUNT to "1001",
                    UuidTool.OPTION_NAMESPACE to "isbn",
                    UuidTool.OPTION_UPPERCASE to "yes"
                )
            )
        )
        assertEquals(listOf("version", "count", "namespace", "uppercase"), findings.map { it.optionKey })
        assertEquals(listOf("1 to 1000"), findings[1].allowedValues)
        assertEquals(listOf("true", "false"), findings[3].allowedValues)
        assertEquals(1, tool.validate(request(mapOf(UuidTool.OPTION_COUNT to "0"))).size)
        assertFailsWith<IllegalArgumentException> { tool.run(request(mapOf(UuidTool.OPTION_COUNT to "x"))) }
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(emptyMap(), cancelled)) }
    }
}
