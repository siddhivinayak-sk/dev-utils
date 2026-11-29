package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.mac.MacOperationProvider
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("JWT inspector cases at a fixed clock of epoch second 2000")
class JwtInspectorCasesTest {

    private val tool = JwtInspectorTool(clock = FIXED_CLOCK)

    @ParameterizedTest(name = "{0}")
    @MethodSource("algNoneCases")
    fun algNoneIsFlaggedAcrossVariantsAndNormalAlgorithmsAreNot(case: AlgCase) {
        val result = tool.run(request("${b64(case.header)}.${b64(SUBJECT_PAYLOAD)}."))
        assertEquals(case.flagged.toString(), result.details[JwtInspectorTool.DETAIL_ALG_NONE])
        assertEquals(case.algorithmDetail, result.details[JwtInspectorTool.DETAIL_ALGORITHM])
        assertEquals(case.flagged, text(result).contains(ALG_NONE_FINDING), text(result))
        if (case.flagged) {
            assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION])
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wordlistCases")
    @DisplayName("Wordlist lines trimmed, blanks skipped, first physical match")
    fun wordlistReportsTheFirstMatchingLineOrAMiss(case: WordlistCase) {
        val token = signed(case.algorithm, SUBJECT_PAYLOAD, case.signingSecret.toByteArray(StandardCharsets.UTF_8))
        val result = tool.run(request(token, wordlist = case.wordlist))
        val report = text(result)
        assertEquals("tested", result.details[JwtInspectorTool.DETAIL_WORDLIST])
        assertEquals(case.tested.toString(), result.details[JwtInspectorTool.DETAIL_WORDLIST_TESTED])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_WORDLIST_TRUNCATED])
        assertTrue(report.contains("Wordlist test: ${case.tested} candidates tested."), report)
        if (case.line == null) {
            assertEquals("false", result.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
            assertNull(result.details[JwtInspectorTool.DETAIL_SECRET_LINE])
            assertTrue(report.contains("No candidate in the wordlist matched the signature."), report)
        } else {
            assertEquals("true", result.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
            assertEquals(case.line.toString(), result.details[JwtInspectorTool.DETAIL_SECRET_LINE])
            assertTrue(report.contains("Secret found at line ${case.line}: ${case.signingSecret}"), report)
            assertTrue(result.warnings.contains("Weak HMAC secret found at line ${case.line}: ${case.signingSecret}"))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wordlistSourceCases")
    fun wordlistComesFromTheSecondaryInputOnly(case: SourceCase) {
        val token = signed("HS256", SUBJECT_PAYLOAD, SECRET.toByteArray(StandardCharsets.UTF_8))
        val options = case.option?.let { mapOf("wordlist" to it) } ?: emptyMap()
        val result = tool.run(request(token, wordlist = case.secondary, options = options))
        assertEquals(case.status, result.details[JwtInspectorTool.DETAIL_WORDLIST])
        assertEquals(case.line?.let { "true" } ?: if (case.status == "tested") "false" else null,
            result.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
        assertEquals(case.line?.toString(), result.details[JwtInspectorTool.DETAIL_SECRET_LINE])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("wordlistSkippedCases")
    fun wordlistIsSkippedForTokensThatAreNotHmacSigned(header: String) {
        val token = "${b64(header)}.${b64(SUBJECT_PAYLOAD)}.AAAA"
        val result = tool.run(request(token, wordlist = "a\n$SECRET"))
        assertEquals("skipped", result.details[JwtInspectorTool.DETAIL_WORDLIST])
        assertNull(result.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
        assertTrue(text(result).contains("Wordlist test skipped"), text(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("capCases")
    fun wordlistIsCappedAtTheConfiguredCandidateCount(case: CapCase) {
        val capped = JwtInspectorTool(clock = FIXED_CLOCK, maxWordlistCandidates = case.cap)
        val token = signed("HS256", SUBJECT_PAYLOAD, SECRET.toByteArray(StandardCharsets.UTF_8))
        val result = capped.run(request(token, wordlist = case.wordlist))
        val report = String(result.output, StandardCharsets.UTF_8)
        assertEquals(case.tested.toString(), result.details[JwtInspectorTool.DETAIL_WORDLIST_TESTED])
        assertEquals(case.truncated.toString(), result.details[JwtInspectorTool.DETAIL_WORDLIST_TRUNCATED])
        assertEquals((case.line != null).toString(), result.details[JwtInspectorTool.DETAIL_SECRET_FOUND])
        assertEquals(case.line?.toString(), result.details[JwtInspectorTool.DETAIL_SECRET_LINE])
        assertEquals(case.truncated, report.contains("capped at ${capped.wordlistLimit} candidates"), report)
    }

    @Test
    fun wordlistCapDefaultsToTenThousandAndIsClampedToItsBounds() {
        assertEquals(10_000, JwtInspectorTool().wordlistLimit)
        assertEquals(JwtInspectorTool.DEFAULT_MAX_WORDLIST_CANDIDATES, JwtInspectorTool().wordlistLimit)
        assertEquals(1, JwtInspectorTool(maxWordlistCandidates = 0).wordlistLimit)
        assertEquals(1, JwtInspectorTool(maxWordlistCandidates = -5).wordlistLimit)
        assertEquals(1_000_000, JwtInspectorTool(maxWordlistCandidates = Int.MAX_VALUE).wordlistLimit)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("generalConfusionCases")
    fun asymmetricAlgorithmsCarryTheGeneralConfusionWarning(case: GeneralCase) {
        val token = "${b64("""{"alg":"${case.algorithm}"}""")}.${b64(SUBJECT_PAYLOAD)}.AAAA"
        val result = tool.run(request(token))
        assertEquals(case.flagged.toString(), result.details[JwtInspectorTool.DETAIL_CONFUSION])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertEquals("absent", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertNull(result.details[JwtInspectorTool.DETAIL_CONFUSION_FORM])
        val warning = "Potential algorithm confusion: a token signed with ${case.algorithm} could be accepted"
        assertEquals(case.flagged, text(result).contains(warning), text(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("confirmedCases")
    fun hmacTokenSignedWithAPublicKeyFormIsConfirmedNamingTheForm(case: ConfirmedCase) {
        val token = signed(case.algorithm, SUBJECT_PAYLOAD, case.signingSecret)
        val result = tool.run(request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to case.keyText)))
        val report = text(result)
        assertEquals("valid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertEquals("true", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertEquals(case.form, result.details[JwtInspectorTool.DETAIL_CONFUSION_FORM])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION])
        assertTrue(report.contains("Confirmed algorithm confusion"), report)
        assertTrue(report.contains("(${FORM_TEXT.getValue(case.form)})"), report)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unconfirmedCases")
    fun hmacTokenNotSignedWithTheKeyIsNotConfirmed(case: ConfirmedCase) {
        val token = signed(case.algorithm, SUBJECT_PAYLOAD, case.signingSecret)
        val result = tool.run(request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to case.keyText)))
        assertEquals("valid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertNull(result.details[JwtInspectorTool.DETAIL_CONFUSION_FORM])
        assertFalse(text(result).contains("algorithm confusion"), text(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("potentialCases")
    fun asymmetricTokenWithAValidKeyIsAPotentialFinding(case: KeyCase) {
        val token = "${b64("""{"alg":"${case.algorithm}"}""")}.${b64(SUBJECT_PAYLOAD)}.AAAA"
        val result = tool.run(request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to case.keyText)))
        val report = text(result)
        assertEquals("valid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertEquals("true", result.details[JwtInspectorTool.DETAIL_CONFUSION])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertNull(result.details[JwtInspectorTool.DETAIL_CONFUSION_FORM])
        assertTrue(
            report.contains("a server that accepts HS256, HS384, or HS512 with the supplied ${case.algorithm} public key"),
            report
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidKeyCases")
    fun unparseableKeyIsAnOptionFindingAndInvalidStatus(case: KeyCase) {
        val header = b64("""{"alg":"${case.algorithm}"}""")
        val token = if (case.algorithm.startsWith("HS")) {
            signed(case.algorithm, SUBJECT_PAYLOAD, case.keyText.toByteArray(StandardCharsets.UTF_8))
        } else {
            "$header.${b64(SUBJECT_PAYLOAD)}.AAAA"
        }
        val request = request(token, options = mapOf(JwtInspectorTool.OPTION_PUBLIC_KEY to case.keyText))
        val finding = tool.validate(request).single()
        assertEquals(JwtInspectorTool.OPTION_PUBLIC_KEY, finding.optionKey)
        val result = tool.run(request)
        assertEquals("invalid", result.details[JwtInspectorTool.DETAIL_KEY_STATUS])
        assertEquals("false", result.details[JwtInspectorTool.DETAIL_CONFUSION_CONFIRMED])
        assertTrue(text(result).contains("could not be parsed as PEM or JWK"), text(result))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("timeCases")
    fun timeClaimsAreReportedAgainstTheFixedClock(case: TimeCase) {
        val token = signed("HS256", case.payload, "k".toByteArray(StandardCharsets.UTF_8))
        val result = tool.run(request(token))
        val report = text(result)
        assertEquals(case.expired.toString(), result.details[JwtInspectorTool.DETAIL_EXPIRED])
        assertEquals(case.notYetValid.toString(), result.details[JwtInspectorTool.DETAIL_NOT_YET_VALID])
        assertEquals(case.missing, result.details[JwtInspectorTool.DETAIL_MISSING_CLAIMS])
        assertEquals(case.expired, report.contains("The token expired at"), report)
        assertEquals(case.notYetValid, report.contains("The token is not valid before"), report)
        for (claim in JwtInspectorTool.TIME_CLAIMS) {
            val reported = report.contains("Missing standard time claim: ${CLAIM_LABELS.getValue(claim)}.")
            assertEquals(claim in case.missing.split(","), reported, "$claim in $report")
        }
        case.fragments.forEach { assertTrue(report.contains(it), "expected '$it' in $report") }
    }

    private fun request(
        token: String,
        wordlist: String? = null,
        options: Map<String, String> = emptyMap()
    ): UtilityRequest = UtilityRequest(
        input = token.toByteArray(StandardCharsets.UTF_8),
        secondaryInput = wordlist?.toByteArray(StandardCharsets.UTF_8),
        options = options,
        charset = StandardCharsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun text(result: UtilityResult): String = String(result.output, StandardCharsets.UTF_8)

    data class AlgCase(val label: String, val header: String, val flagged: Boolean, val algorithmDetail: String) {
        override fun toString(): String = label
    }

    data class WordlistCase(
        val label: String,
        val algorithm: String,
        val signingSecret: String,
        val wordlist: String,
        val line: Int?,
        val tested: Int
    ) {
        override fun toString(): String = label
    }

    data class SourceCase(
        val label: String,
        val secondary: String?,
        val option: String?,
        val status: String,
        val line: Int?
    ) {
        override fun toString(): String = label
    }

    data class CapCase(
        val label: String,
        val cap: Int,
        val wordlist: String,
        val line: Int?,
        val tested: Int,
        val truncated: Boolean
    ) {
        override fun toString(): String = label
    }

    data class GeneralCase(val algorithm: String, val flagged: Boolean) {
        override fun toString(): String = "$algorithm flagged=$flagged"
    }

    class ConfirmedCase(
        val label: String,
        val algorithm: String,
        val keyText: String,
        val signingSecret: ByteArray,
        val form: String
    ) {
        override fun toString(): String = label
    }

    data class KeyCase(val label: String, val algorithm: String, val keyText: String) {
        override fun toString(): String = label
    }

    data class TimeCase(
        val label: String,
        val payload: String,
        val expired: Boolean,
        val notYetValid: Boolean,
        val missing: String,
        val fragments: List<String> = emptyList()
    ) {
        override fun toString(): String = label
    }

    companion object {
        private const val NOW_SECONDS = 2_000L
        private val FIXED_CLOCK: Clock = Clock.fixed(Instant.ofEpochSecond(NOW_SECONDS), ZoneOffset.UTC)
        private const val SECRET = "s3cret"
        private const val SUBJECT_PAYLOAD = """{"sub":"x"}"""
        private const val ALG_NONE_FINDING = "Unsigned token (alg none)"
        private const val BROKEN_KEY = "-----BEGIN PUBLIC KEY-----\n!!!not-valid!!!\n-----END PUBLIC KEY-----\n"

        private val URL_ENCODER = Base64.getUrlEncoder().withoutPadding()
        private val MAC_PROVIDER = MacOperationProvider()
        private val MAC_IDS = mapOf("HS256" to "HmacSHA256", "HS384" to "HmacSHA384", "HS512" to "HmacSHA512")
        private val FORM_TEXT = mapOf(
            "pem" to "public key text exactly as supplied",
            "pemNewline" to "public key text with a trailing newline",
            "pemNoNewline" to "public key text without a trailing newline",
            "der" to "the DER-encoded public key bytes"
        )
        private val CLAIM_LABELS = mapOf("exp" to "Expires (exp)", "nbf" to "Not before (nbf)", "iat" to "Issued at (iat)")

        private val RSA: KeyPair by lazy {
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        }
        private val OTHER_RSA: KeyPair by lazy {
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        }
        private val EC: KeyPair by lazy {
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        }

        private fun b64(text: String): String = URL_ENCODER.encodeToString(text.toByteArray(StandardCharsets.UTF_8))

        private fun signed(algorithm: String, payload: String, secret: ByteArray): String {
            val signingInput = "${b64("""{"alg":"$algorithm","typ":"JWT"}""")}.${b64(payload)}"
            val signature = MAC_PROVIDER.execute(
                OperationRequest(
                    algorithmId = MAC_IDS.getValue(algorithm),
                    direction = OperationDirection.FORWARD,
                    parameters = ParameterValues.EMPTY,
                    keyMaterial = KeyMaterial.Symmetric(SecretMaterial(secret, KeyFormat.RAW_BASE64), secret.size * 8),
                    input = signingInput.toByteArray(StandardCharsets.US_ASCII)
                )
            ).output
            return "$signingInput.${URL_ENCODER.encodeToString(signature)}"
        }

        private fun pemEndingWithSingleNewline(pair: KeyPair): String {
            val body = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(pair.public.encoded)
            return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
        }

        private fun utf8(text: String): ByteArray = text.toByteArray(StandardCharsets.UTF_8)

        private fun lines(vararg entries: String): String = entries.joinToString("\n")

        @JvmStatic
        fun algNoneCases(): List<AlgCase> = listOf(
            AlgCase("none", """{"alg":"none","typ":"JWT"}""", true, "none"),
            AlgCase("None", """{"alg":"None","typ":"JWT"}""", true, "None"),
            AlgCase("NONE", """{"alg":"NONE","typ":"JWT"}""", true, "NONE"),
            AlgCase("nOnE", """{"alg":"nOnE","typ":"JWT"}""", true, "nOnE"),
            AlgCase("missing alg", """{"typ":"JWT"}""", true, "none"),
            AlgCase("null alg", """{"alg":null}""", true, "none"),
            AlgCase("non-string alg is treated as absent", """{"alg":0}""", true, "none"),
            AlgCase("HS256 not flagged", """{"alg":"HS256"}""", false, "HS256"),
            AlgCase("HS384 not flagged", """{"alg":"HS384"}""", false, "HS384"),
            AlgCase("HS512 not flagged", """{"alg":"HS512"}""", false, "HS512"),
            AlgCase("RS256 not flagged", """{"alg":"RS256"}""", false, "RS256"),
            AlgCase("PS512 not flagged", """{"alg":"PS512"}""", false, "PS512"),
            AlgCase("ES256 not flagged", """{"alg":"ES256"}""", false, "ES256"),
            AlgCase("EdDSA not flagged", """{"alg":"EdDSA"}""", false, "EdDSA"),
            AlgCase("none-like name not flagged", """{"alg":"nonex"}""", false, "nonex")
        )

        @JvmStatic
        fun wordlistCases(): List<WordlistCase> = listOf(
            WordlistCase("HS256 hit on first line", "HS256", SECRET, lines(SECRET, "b", "c"), 1, 1),
            WordlistCase("HS384 hit in the middle", "HS384", SECRET, lines("a", "b", SECRET, "d", "e"), 3, 3),
            WordlistCase("HS512 hit on last line", "HS512", SECRET, lines("a", "b", SECRET), 3, 3),
            WordlistCase("HS512 single-entry wordlist", "HS512", SECRET, SECRET, 1, 1),
            WordlistCase("duplicate reports first occurrence", "HS256", SECRET, lines("a", SECRET, SECRET), 2, 2),
            WordlistCase("blank lines skipped but line numbers kept", "HS256", SECRET, lines("", "", "a", "", SECRET), 5, 2),
            WordlistCase("whitespace-only lines skipped", "HS384", SECRET, lines("   ", "\t", SECRET), 3, 1),
            WordlistCase("candidate surrounding whitespace trimmed", "HS256", SECRET, lines("a", "  $SECRET \t", "b"), 2, 2),
            WordlistCase("CRLF line endings", "HS512", SECRET, "a\r\n$SECRET\r\nb\r\n", 2, 2),
            WordlistCase("trailing newline", "HS256", SECRET, "a\n$SECRET\n", 2, 2),
            WordlistCase("inner space kept", "HS256", "my secret", lines("my", "my secret"), 2, 2),
            WordlistCase("non-ASCII secret as UTF-8", "HS384", "pässwörd", lines("passwort", "pässwörd"), 2, 2),
            WordlistCase("miss tests every candidate", "HS256", SECRET, lines("a", "b", "c"), null, 3),
            WordlistCase("miss is case sensitive", "HS384", SECRET, lines("S3CRET", "S3cret"), null, 2),
            WordlistCase("miss on prefix and suffix", "HS512", SECRET, lines("s3cre", "s3crett"), null, 2),
            WordlistCase("secret with surrounding space cannot be found", "HS256", " pad ", lines(" pad ", "pad"), null, 2)
        )

        @JvmStatic
        fun wordlistSourceCases(): List<SourceCase> = listOf(
            SourceCase("legacy option alone is ignored", null, lines("a", SECRET), "absent", null),
            SourceCase("secondary hit ignores legacy option", SECRET, "x", "tested", 1),
            SourceCase("secondary miss ignores legacy option", "x", SECRET, "tested", null),
            SourceCase("blank secondary ignores legacy option", "  \n", lines("a", "b", SECRET), "absent", null),
            SourceCase("no wordlist anywhere", null, null, "absent", null),
            SourceCase("blank option and blank secondary", "\n\n", "   ", "absent", null)
        )

        @JvmStatic
        fun wordlistSkippedCases(): List<String> = listOf(
            """{"alg":"RS256"}""",
            """{"alg":"ES256"}""",
            """{"alg":"EdDSA"}""",
            """{"alg":"none"}""",
            """{"typ":"JWT"}"""
        )

        @JvmStatic
        fun capCases(): List<CapCase> {
            val fillers = (1..JwtInspectorTool.DEFAULT_MAX_WORDLIST_CANDIDATES).map { "filler$it" }
            val default = JwtInspectorTool.DEFAULT_MAX_WORDLIST_CANDIDATES
            return listOf(
                CapCase("secret exactly at the cap", 3, lines("a", "b", SECRET), 3, 3, false),
                CapCase("secret just past the cap", 3, lines("a", "b", "c", SECRET), null, 3, true),
                CapCase("secret before the cap in a long list", 3, lines("a", SECRET, "c", "d", "e"), 2, 2, true),
                CapCase("blank lines do not count toward the cap", 3, lines("", "", "a", "", "b", SECRET), 6, 3, false),
                CapCase("cap of one", 1, lines(SECRET, "b"), 1, 1, true),
                CapCase("cap of zero is clamped to one", 0, lines("a", SECRET), null, 1, true),
                CapCase(
                    "default cap tests line 10000",
                    default,
                    (fillers.dropLast(1) + SECRET).joinToString("\n"),
                    default,
                    default,
                    false
                ),
                CapCase(
                    "default cap skips line 10001",
                    default,
                    (fillers + SECRET).joinToString("\n"),
                    null,
                    default,
                    true
                )
            )
        }

        @JvmStatic
        fun generalConfusionCases(): List<GeneralCase> = listOf(
            "RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512", "EdDSA"
        ).map { GeneralCase(it, true) } + listOf("HS256", "HS384", "HS512", "none").map { GeneralCase(it, false) }

        @JvmStatic
        fun confirmedCases(): List<ConfirmedCase> {
            val rsaPem = pemEndingWithSingleNewline(RSA)
            val rsaStripped = rsaPem.trimEnd('\n')
            val ecPem = pemEndingWithSingleNewline(EC)
            return listOf(
                ConfirmedCase("HS256 with PEM exactly as supplied", "HS256", rsaPem, utf8(rsaPem), "pem"),
                ConfirmedCase("HS384 with PEM without trailing newline", "HS384", rsaPem, utf8(rsaStripped), "pemNoNewline"),
                ConfirmedCase("HS512 with PEM plus trailing newline", "HS512", rsaStripped, utf8(rsaPem), "pemNewline"),
                ConfirmedCase("HS256 key text lacking newline used exactly", "HS256", rsaStripped, utf8(rsaStripped), "pem"),
                ConfirmedCase("HS256 with DER bytes", "HS256", rsaPem, RSA.public.encoded, "der"),
                ConfirmedCase("HS512 with DER bytes", "HS512", rsaPem, RSA.public.encoded, "der"),
                ConfirmedCase("CRLF key text verified with LF ending", "HS256", "$rsaStripped\r\n", utf8(rsaPem), "pemNewline"),
                ConfirmedCase("double newline key text verified with single", "HS384", "$rsaPem\n", utf8(rsaPem), "pemNewline"),
                ConfirmedCase("HS256 with EC PEM", "HS256", ecPem, utf8(ecPem), "pem"),
                ConfirmedCase("HS384 with EC PEM without newline", "HS384", ecPem, utf8(ecPem.trimEnd('\n')), "pemNoNewline")
            )
        }

        @JvmStatic
        fun unconfirmedCases(): List<ConfirmedCase> {
            val rsaPem = pemEndingWithSingleNewline(RSA)
            return listOf(
                ConfirmedCase("HS256 with an unrelated secret", "HS256", rsaPem, utf8("other-secret"), "-"),
                ConfirmedCase("HS384 signed with a different RSA key", "HS384", rsaPem, utf8(pemEndingWithSingleNewline(OTHER_RSA)), "-"),
                ConfirmedCase("HS512 signed with PEM plus two newlines", "HS512", rsaPem, utf8("$rsaPem\n"), "-"),
                ConfirmedCase("HS256 signed with the PEM body only", "HS256", rsaPem, utf8(rsaPem.lines()[1]), "-")
            )
        }

        @JvmStatic
        fun potentialCases(): List<KeyCase> {
            val rsaPem = pemEndingWithSingleNewline(RSA)
            return listOf("RS256", "RS512", "PS256", "ES256", "ES512", "EdDSA").map { KeyCase("$it with RSA key", it, rsaPem) } +
                KeyCase("ES256 with EC key", "ES256", pemEndingWithSingleNewline(EC))
        }

        @JvmStatic
        fun invalidKeyCases(): List<KeyCase> = listOf(
            KeyCase("HS256 with broken PEM", "HS256", BROKEN_KEY),
            KeyCase("HS512 with plain text loaded as raw Base64", "HS512", "not a key"),
            KeyCase("RS256 with broken PEM", "RS256", BROKEN_KEY),
            KeyCase("RS256 with a symmetric oct JWK", "RS256", """{"kty":"oct","k":"c2VjcmV0"}"""),
            KeyCase("ES256 with broken JWK", "ES256", """{"kty":"EC","crv":"P-256"}""")
        )

        @JvmStatic
        fun timeCases(): List<TimeCase> = listOf(
            TimeCase("exp in the past", """{"exp":1000}""", true, false, "nbf,iat", listOf("The token expired at 1970-01-01T00:16:40Z")),
            TimeCase("exp equal to now is expired", """{"exp":2000}""", true, false, "nbf,iat", listOf("1970-01-01T00:33:20Z")),
            TimeCase("exp one second ahead", """{"exp":2001}""", false, false, "nbf,iat"),
            TimeCase("negative exp", """{"exp":-1}""", true, false, "nbf,iat", listOf("1969-12-31T23:59:59Z")),
            TimeCase("fractional exp truncated", """{"exp":1500.5}""", true, false, "nbf,iat", listOf("1970-01-01T00:25:00Z")),
            TimeCase("exp far in the future", """{"exp":4102444800}""", false, false, "nbf,iat"),
            TimeCase(
                "nbf in the future",
                """{"nbf":3000}""",
                false,
                true,
                "exp,iat",
                listOf("The token is not valid before 1970-01-01T00:50:00Z")
            ),
            TimeCase("nbf one second ahead", """{"nbf":2001}""", false, true, "exp,iat", listOf("1970-01-01T00:33:21Z")),
            TimeCase("nbf equal to now is valid", """{"nbf":2000}""", false, false, "exp,iat"),
            TimeCase("nbf in the past", """{"nbf":1000}""", false, false, "exp,iat"),
            TimeCase("expired and not yet valid", """{"exp":1000,"nbf":3000,"iat":500}""", true, true, ""),
            TimeCase("all present and current", """{"exp":3000,"nbf":1000,"iat":1000}""", false, false, ""),
            TimeCase("only iat", """{"iat":1000}""", false, false, "exp,nbf"),
            TimeCase("all missing", SUBJECT_PAYLOAD, false, false, "exp,nbf,iat"),
            TimeCase(
                "non-numeric exp is present but unusable",
                """{"exp":"soon"}""",
                false,
                false,
                "nbf,iat",
                listOf("The Expires (exp) claim is present but is not a usable numeric date.")
            ),
            TimeCase(
                "numeric-string nbf is present but unusable",
                """{"nbf":"3000"}""",
                false,
                false,
                "exp,iat",
                listOf("The Not before (nbf) claim is present but is not a usable numeric date.")
            ),
            TimeCase("array payload has no claims", "[1,2]", false, false, "exp,nbf,iat"),
            TimeCase("non-JSON payload has no claims", "hello", false, false, "exp,nbf,iat"),
            TimeCase("empty payload has no claims", "", false, false, "exp,nbf,iat")
        )
    }
}
