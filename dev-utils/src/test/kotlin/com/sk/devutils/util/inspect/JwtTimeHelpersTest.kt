package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.inspect.JwtTool.TimeHelpers
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class JwtTimeHelpersTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 2)
    private val tool = toolAt(Clock.fixed(NOW, ZoneOffset.UTC))

    @AfterTest
    fun closeEngine() {
        engine.close()
    }

    private fun toolAt(clock: Clock, zone: ZoneId = ZoneOffset.UTC, jti: () -> UUID = { JTI }) =
        JwtTool(registry, engine, clock, zone = zone, jtiSource = jti)

    private fun request(text: String, options: Map<String, String>) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = options,
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun objectOf(json: String): ObjectNode = MAPPER.readTree(json) as ObjectNode

    private fun apply(json: String, helpers: TimeHelpers, target: JwtTool = tool): Pair<ObjectNode, List<String>> {
        val claims = objectOf(json)
        val warnings = target.applyTimeHelpers(claims, helpers, NOW)
        return claims to warnings
    }

    private fun helperOptions(helpers: TimeHelpers) = mapOf(
        JwtTool.OPTION_ISSUED_AT_NOW to helpers.issuedAtNow.toString(),
        JwtTool.OPTION_EXPIRES_IN to helpers.expiresIn.toString(),
        JwtTool.OPTION_NOT_BEFORE_OFFSET to helpers.notBeforeOffset.toString(),
        JwtTool.OPTION_GENERATE_JTI to helpers.generateJti.toString()
    )

    private fun build(target: JwtTool, claims: String, options: Map<String, String>): UtilityResult {
        val build = request(claims, BUILD_OPTIONS + options)
        assertEquals(emptyList(), target.validate(build))
        return target.run(build)
    }

    private fun tokenOf(result: UtilityResult) = String(result.output, Charsets.UTF_8)

    private fun payloadText(token: String) = String(Base64.getUrlDecoder().decode(token.split('.')[1]), Charsets.UTF_8)

    private fun payloadOf(result: UtilityResult): JsonNode = MAPPER.readTree(payloadText(tokenOf(result)))

    private fun normalized(node: JsonNode): JsonNode = MAPPER.readTree(MAPPER.writeValueAsString(node))

    private fun replacedWarnings(result: UtilityResult) = result.warnings.filter { it in REPLACED.values }

    @Test
    fun `issued at now alone sets iat to now and nothing else`() {
        val (claims, warnings) = apply("""{"sub":"alice"}""", TimeHelpers(true, 0, 0, false))
        assertEquals(objectOf("""{"sub":"alice","iat":$SECONDS}"""), normalized(claims))
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `expires in alone sets exp from now without iat`() {
        val (claims, warnings) = apply("""{"sub":"alice"}""", TimeHelpers(false, 600, 0, false))
        assertEquals(objectOf("""{"sub":"alice","exp":${SECONDS + 600}}"""), normalized(claims))
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `not before offset sets nbf in the future or the past`() {
        listOf(120, -120, 1, -1).forEach { offset ->
            val (claims, warnings) = apply("{}", TimeHelpers(false, 0, offset, false))
            assertEquals(objectOf("""{"nbf":${SECONDS + offset}}"""), normalized(claims), offset.toString())
            assertEquals(emptyList(), warnings)
        }
    }

    @Test
    fun `combined helpers set all four claims from the same now`() {
        val (claims, warnings) = apply("""{"sub":"alice"}""", TimeHelpers(true, 900, -30, true))
        val expected = """{"sub":"alice","iat":$SECONDS,"exp":${SECONDS + 900},"nbf":${SECONDS - 30},"jti":"$JTI"}"""
        assertEquals(objectOf(expected), normalized(claims))
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `zero expiry and zero offset leave exp and nbf absent or untouched`() {
        val off = TimeHelpers(true, 0, 0, false)
        val (empty, emptyWarnings) = apply("{}", off)
        assertFalse(empty.has(JwtTool.CLAIM_EXP) || empty.has(JwtTool.CLAIM_NBF))
        assertEquals(emptyList(), emptyWarnings)
        val (kept, keptWarnings) = apply("""{"exp":5,"nbf":"soon"}""", off)
        assertEquals(objectOf("""{"exp":5,"nbf":"soon","iat":$SECONDS}"""), normalized(kept))
        assertEquals(emptyList(), keptWarnings)
    }

    @Test
    fun `generate jti uses the supplier and leaves the input jti when off`() {
        val (generated, _) = apply("{}", TimeHelpers(false, 0, 0, true))
        assertEquals(JTI.toString(), generated.get(JwtTool.CLAIM_JTI).stringValue())
        val (kept, warnings) = apply("""{"jti":"keep"}""", TimeHelpers(true, 60, 0, false))
        assertEquals("keep", kept.get(JwtTool.CLAIM_JTI).stringValue())
        assertEquals(listOf<String>(), warnings)
        val random = toolAt(Clock.fixed(NOW, ZoneOffset.UTC), jti = UUID::randomUUID)
        val first = apply("{}", TimeHelpers(false, 0, 0, true), random).first.get(JwtTool.CLAIM_JTI).stringValue()
        val second = apply("{}", TimeHelpers(false, 0, 0, true), random).first.get(JwtTool.CLAIM_JTI).stringValue()
        assertEquals(4, UUID.fromString(first).version())
        assertEquals(first, UUID.fromString(first).toString())
        assertNotEquals(first, second)
    }

    @Test
    fun `each overwritten claim gets exactly one warning naming it`() {
        val all = TimeHelpers(true, 60, -60, true)
        REPLACED.forEach { (claim, message) ->
            val (_, warnings) = apply("""{"$claim":1,"sub":"alice"}""", all)
            assertEquals(listOf(message), warnings, claim)
        }
        val (_, warnings) = apply("""{"iat":1,"exp":2,"nbf":3,"jti":"x","sub":"alice"}""", all)
        assertEquals(REPLACED.values.toList(), warnings)
    }

    @Test
    fun `claims the helpers do not touch never warn`() {
        val input = """{"iat":1,"exp":2,"nbf":3,"jti":"x","sub":"alice"}"""
        val (unchanged, none) = apply(input, TimeHelpers(false, 0, 0, false))
        assertEquals(objectOf(input), unchanged)
        assertEquals(emptyList(), none)
        val (_, iatOnly) = apply(input, TimeHelpers(true, 0, 0, false))
        assertEquals(listOf(REPLACED.getValue(JwtTool.CLAIM_IAT)), iatOnly)
        val (_, nbfAndJti) = apply(input, TimeHelpers(false, 0, 5, true))
        assertEquals(listOf(REPLACED.getValue(JwtTool.CLAIM_NBF), REPLACED.getValue(JwtTool.CLAIM_JTI)), nbfAndJti)
    }

    @Test
    fun `helper values are integer numeric dates replacing string and float inputs`() {
        val input = """{"iat":"yesterday","exp":1.5,"nbf":2.0E9,"jti":7}"""
        val helpers = TimeHelpers(true, 3_600, -60, true)
        val (claims, warnings) = apply(input, helpers)
        listOf(JwtTool.CLAIM_IAT, JwtTool.CLAIM_EXP, JwtTool.CLAIM_NBF).forEach { claim ->
            val node = claims.get(claim)
            assertTrue(node.isIntegralNumber && !node.isFloatingPointNumber, claim)
        }
        assertTrue(claims.get(JwtTool.CLAIM_JTI).isString)
        assertEquals(REPLACED.values.toList(), warnings)
        val result = build(tool, input, helperOptions(helpers))
        val text = payloadText(tokenOf(result))
        listOf("\"iat\":$SECONDS", "\"exp\":${SECONDS + 3_600}", "\"nbf\":${SECONDS - 60}", "\"jti\":\"$JTI\"").forEach {
            assertTrue(it in text, "$it in $text")
        }
        val payload = payloadOf(result)
        listOf(JwtTool.CLAIM_IAT, JwtTool.CLAIM_EXP, JwtTool.CLAIM_NBF).forEach { claim ->
            assertTrue(payload.get(claim).isIntegralNumber, claim)
        }
        assertEquals(REPLACED.values.toList(), result.warnings)
    }

    @Test
    fun `the token payload and details match applyTimeHelpers`() {
        val input = """{"sub":"alice","iat":1,"jti":"old","role":"admin"}"""
        val helpers = TimeHelpers(true, 7_200, -300, true)
        val expected = objectOf(input)
        val expectedWarnings = tool.applyTimeHelpers(expected, helpers, NOW)
        val result = build(tool, input, helperOptions(helpers))
        val payload = payloadOf(result)
        assertEquals(normalized(expected), payload)
        assertEquals(payload, MAPPER.readTree(result.details.getValue(JwtTool.DETAIL_CLAIMS)))
        assertEquals(expectedWarnings, result.warnings)
        assertEquals("in 2 h", result.details[JwtTool.DETAIL_EXPIRES_IN])
    }

    @Test
    fun `a clock with sub second nanos is truncated to whole seconds`() {
        val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00.987654321Z"), ZoneOffset.UTC)
        val result = build(toolAt(clock), "{}", helperOptions(TimeHelpers(true, 90, 30, false)))
        val payload = payloadOf(result)
        assertEquals(SECONDS, payload.get(JwtTool.CLAIM_IAT).longValue())
        assertEquals(SECONDS + 90, payload.get(JwtTool.CLAIM_EXP).longValue())
        assertEquals(SECONDS + 30, payload.get(JwtTool.CLAIM_NBF).longValue())
        assertEquals("2026-01-01 00:00:00 UTC", result.details[JwtTool.DETAIL_IAT_UTC])
        assertEquals("in 1 min 30 s", result.details[JwtTool.DETAIL_EXPIRES_IN])
    }

    @Test
    fun `details show utc and local times across a daylight saving change`() {
        val now = Instant.parse("2026-03-08T06:30:00Z")
        val newYork = toolAt(Clock.fixed(now, ZoneOffset.UTC), ZoneId.of("America/New_York"))
        val result = build(newYork, """{"sub":"alice"}""", helperOptions(TimeHelpers(true, 3_600, -60, false)))
        val times = mapOf(
            JwtTool.DETAIL_IAT_UTC to "2026-03-08 06:30:00 UTC",
            JwtTool.DETAIL_IAT_LOCAL to "2026-03-08 01:30:00 EST (-05:00)",
            JwtTool.DETAIL_NBF_UTC to "2026-03-08 06:29:00 UTC",
            JwtTool.DETAIL_NBF_LOCAL to "2026-03-08 01:29:00 EST (-05:00)",
            JwtTool.DETAIL_EXP_UTC to "2026-03-08 07:30:00 UTC",
            JwtTool.DETAIL_EXP_LOCAL to "2026-03-08 03:30:00 EDT (-04:00)",
            JwtTool.DETAIL_EXPIRES_IN to "in 1 h"
        )
        assertEquals(times, result.details.filterKeys { it in times })
        assertEquals(emptyList(), result.warnings)
    }

    @Test
    fun `range limits are accepted in build mode`() {
        val longest = build(tool, "{}", helperOptions(TimeHelpers(true, JwtTool.MAX_EXPIRES_IN, 0, false)))
        val payload = payloadOf(longest)
        val lifetime = payload.get(JwtTool.CLAIM_EXP).longValue() - payload.get(JwtTool.CLAIM_IAT).longValue()
        assertEquals(31_536_000L, lifetime)
        assertEquals("in 365 d", longest.details[JwtTool.DETAIL_EXPIRES_IN])
        listOf(-86_400, 86_400).forEach { offset ->
            val result = build(tool, "{}", helperOptions(TimeHelpers(false, 0, offset, false)))
            assertEquals(SECONDS + offset, payloadOf(result).get(JwtTool.CLAIM_NBF).longValue(), offset.toString())
            assertEquals(emptyList(), replacedWarnings(result))
        }
    }

    @Test
    fun `out of range helper values are findings in build mode`() {
        val cases = listOf(
            JwtTool.OPTION_EXPIRES_IN to "31536001",
            JwtTool.OPTION_EXPIRES_IN to "-1",
            JwtTool.OPTION_EXPIRES_IN to "1h",
            JwtTool.OPTION_NOT_BEFORE_OFFSET to "86401",
            JwtTool.OPTION_NOT_BEFORE_OFFSET to "-86401"
        )
        cases.forEach { (key, value) ->
            val build = request("{}", BUILD_OPTIONS + (key to value))
            assertEquals(listOf(key), tool.validate(build).map { it.optionKey }, "$key=$value")
            assertFailsWith<IllegalArgumentException>("$key=$value") { tool.run(build) }
        }
    }

    @Test
    fun `out of range helper values are ignored in decode and verify`() {
        val token = tokenOf(build(tool, """{"sub":"alice"}""", emptyMap()))
        val hidden = mapOf(
            JwtTool.OPTION_EXPIRES_IN to "99999999",
            JwtTool.OPTION_NOT_BEFORE_OFFSET to "-86401",
            JwtTool.OPTION_ISSUED_AT_NOW to "maybe",
            JwtTool.OPTION_GENERATE_JTI to "sometimes"
        )
        val decode = request(token, hidden + (JwtTool.OPTION_MODE to JwtTool.MODE_DECODE))
        assertEquals(emptyList(), tool.validate(decode))
        assertEquals(JwtTool.VERIFIED_NOT_CHECKED, tool.run(decode).details[JwtTool.DETAIL_VERIFIED])
        val verify = request(token, hidden + mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY, JwtTool.OPTION_KEY to SECRET))
        assertEquals(emptyList(), tool.validate(verify))
        assertEquals(Verdict.VALID, tool.run(verify).verdict)
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: dev-utils-polish, Property 9: JWT time helpers are relative to the run (Validates: Requirements 13.3, 13.4)")
    fun timeHelpersAreRelativeToTheRunAndWarnOncePerReplacedClaim(): Unit = runBlocking {
        checkAll(PropTestConfig(seed = SEED, iterations = ITERATIONS), cases) { case ->
            val now = Instant.ofEpochSecond(case.seconds, case.nanos.toLong())
            val helpers = case.helpers
            val input = objectOf(case.claims)
            val result = build(toolAt(Clock.fixed(now, ZoneOffset.UTC)), case.claims, helperOptions(helpers))
            val payload = payloadOf(result)
            val touched = buildSet {
                if (helpers.issuedAtNow) add(JwtTool.CLAIM_IAT)
                if (helpers.expiresIn > 0) add(JwtTool.CLAIM_EXP)
                if (helpers.notBeforeOffset != 0) add(JwtTool.CLAIM_NBF)
                if (helpers.generateJti) add(JwtTool.CLAIM_JTI)
            }
            if (helpers.issuedAtNow) assertEquals(case.seconds, payload.get(JwtTool.CLAIM_IAT).longValue(), case.toString())
            if (helpers.expiresIn > 0) {
                assertEquals(case.seconds + helpers.expiresIn, payload.get(JwtTool.CLAIM_EXP).longValue(), case.toString())
            }
            if (helpers.issuedAtNow && helpers.expiresIn > 0) {
                val lifetime = payload.get(JwtTool.CLAIM_EXP).longValue() - payload.get(JwtTool.CLAIM_IAT).longValue()
                assertEquals(helpers.expiresIn.toLong(), lifetime, case.toString())
            }
            if (helpers.notBeforeOffset != 0) {
                assertEquals(case.seconds + helpers.notBeforeOffset, payload.get(JwtTool.CLAIM_NBF).longValue(), case.toString())
                if (helpers.issuedAtNow) {
                    val offset = payload.get(JwtTool.CLAIM_NBF).longValue() - payload.get(JwtTool.CLAIM_IAT).longValue()
                    assertEquals(helpers.notBeforeOffset.toLong(), offset, case.toString())
                }
            }
            if (helpers.generateJti) assertEquals(JTI.toString(), payload.get(JwtTool.CLAIM_JTI).stringValue(), case.toString())
            input.propertyNames().filter { it !in touched }.forEach { claim ->
                assertEquals(input.get(claim), payload.get(claim), "$claim in $case")
            }
            val replaced = replacedWarnings(result)
            val expected = touched.filter { input.has(it) }.map { REPLACED.getValue(it) }.toSet()
            assertEquals(replaced.size, replaced.toSet().size, case.toString())
            assertEquals(expected, replaced.toSet(), case.toString())
        }
    }

    private data class Case(val seconds: Long, val nanos: Int, val helpers: TimeHelpers, val claims: String)

    private companion object {
        val NOW: Instant = Instant.parse("2026-01-01T00:00:00Z")
        val SECONDS: Long = NOW.epochSecond
        val JTI: UUID = UUID.fromString("123e4567-e89b-42d3-a456-426614174000")
        const val SECRET = "0123456789abcdef0123456789abcdef"
        const val SEED = 1313L
        const val ITERATIONS = 200
        val BUILD_OPTIONS = mapOf(
            JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
            JwtTool.OPTION_ALGORITHM to "HS256",
            JwtTool.OPTION_KEY to SECRET
        )
        val REPLACED: Map<String, String> = linkedMapOf(
            JwtTool.CLAIM_IAT to "The iat claim in the input was replaced by the Issued at = now option.",
            JwtTool.CLAIM_EXP to "The exp claim in the input was replaced by the Expires in (seconds) option.",
            JwtTool.CLAIM_NBF to "The nbf claim in the input was replaced by the Not before offset (seconds) option.",
            JwtTool.CLAIM_JTI to "The jti claim in the input was replaced by the Generate JWT ID option."
        )
        val MAPPER: JsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build()
        val CLAIM_POOL = listOf("iat", "exp", "nbf", "jti", "sub", "iss", "role")

        fun literal(random: Random): String = when (random.nextInt(3)) {
            0 -> random.nextLong(0, 4_000_000_000).toString()
            1 -> "\"v${random.nextInt(1_000)}\""
            else -> "${random.nextInt(1_000_000)}.5"
        }

        val claimsArb: Arb<String> = arbitrary { source ->
            CLAIM_POOL.filter { source.random.nextBoolean() }
                .joinToString(",", "{", "}") { "\"$it\":${literal(source.random)}" }
        }

        val cases: Arb<Case> = Arb.bind(
            Arb.long(0L..4_102_444_800L),
            Arb.int(0..999_999_999),
            Arb.boolean(),
            Arb.choice(Arb.constant(0), Arb.int(1..JwtTool.MAX_EXPIRES_IN)),
            Arb.choice(Arb.constant(0), Arb.int(-JwtTool.MAX_NOT_BEFORE_OFFSET..JwtTool.MAX_NOT_BEFORE_OFFSET)),
            Arb.boolean(),
            claimsArb
        ) { seconds, nanos, issuedAt, expiresIn, offset, jti, claims ->
            Case(seconds, nanos, TimeHelpers(issuedAt, expiresIn, offset, jti), claims)
        }
    }
}
