package com.sk.cryptoutils.crypto.analysis

import com.nimbusds.jose.util.JSONObjectUtils
import com.sk.cryptoutils.crypto.encoding.DecodeResult
import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.jose.JoseDecodeResult
import com.sk.cryptoutils.crypto.jose.JoseDecoder
import com.sk.cryptoutils.crypto.jose.JoseKind
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class JwtSeverity { INFO, LOW, MEDIUM, HIGH }

data class JwtFinding(
    val id: String,
    val severity: JwtSeverity,
    val title: String,
    val description: String,
    val remediation: String
)

data class JwtWordlistResult(
    val tested: Int,
    val cancelled: Boolean,
    val secret: String?
)

data class JwtVariant(
    val label: String,
    val token: String,
    val note: String
)

data class JwtAnalysis(
    val algorithm: String?,
    val findings: List<JwtFinding>,
    val wordlist: JwtWordlistResult?,
    val variants: List<JwtVariant>,
    val error: String?
)

data class JwtAnalysisRequest(
    val token: String,
    val wordlist: List<String> = emptyList(),
    val generateVariants: Boolean = false,
    val signerPublicKeyPem: String? = null
)

class JwtAnalyzer(private val decoder: JoseDecoder = JoseDecoder()) {

    fun analyze(
        request: JwtAnalysisRequest,
        progress: ProgressSink = ProgressSink.IGNORED,
        cancellation: CancellationToken = CancellationToken.NEVER
    ): JwtAnalysis {
        val token = request.token.trim()
        val decoded = decoder.decode(token)
        if (decoded is JoseDecodeResult.Malformed) {
            return failure("${decoded.segment}: ${decoded.reason}")
        }
        val success = decoded as JoseDecodeResult.Success
        if (success.decoding.kind == JoseKind.JWE) {
            return failure("JWE tokens carry no readable claims and are out of scope")
        }
        val parts = success.decoding.rawSegments
        if (parts.size != 3) {
            return failure("Only compact JWS or unsecured JWT tokens can be analysed")
        }
        val header = parseSegment(parts[0])
        val payload = parseSegment(parts[1])
        val algorithm = header["alg"] as? String
        val findings = collectFindings(algorithm, header, payload)
        val wordlist = runWordlist(request, algorithm, parts, progress, cancellation)
        val variants = buildVariants(request, algorithm, header, parts)
        return JwtAnalysis(algorithm, findings, wordlist, variants, null)
    }

    private fun collectFindings(
        algorithm: String?,
        header: Map<String, Any?>,
        payload: Map<String, Any?>
    ): List<JwtFinding> {
        val findings = mutableListOf<JwtFinding>()
        findings += algorithmFindings(algorithm)
        findings += headerParameterFindings(header)
        findings += lifetimeFindings(payload)
        findings += sensitiveClaimFindings(payload)
        return findings
    }

    private fun algorithmFindings(algorithm: String?): List<JwtFinding> {
        val findings = mutableListOf<JwtFinding>()
        if (algorithm == null || algorithm.equals("none", ignoreCase = true)) {
            findings += JwtFinding(
                "alg-none",
                JwtSeverity.HIGH,
                "Unsecured token (alg=none)",
                "The token declares no signature algorithm, so its contents are unverified.",
                "Reject tokens whose alg is none and pin the expected algorithm."
            )
            return findings
        }
        if (algorithm in DEPRECATED_ALGORITHMS) {
            findings += JwtFinding(
                "alg-deprecated",
                JwtSeverity.HIGH,
                "Deprecated algorithm $algorithm",
                "The algorithm $algorithm is considered weak and should not be trusted.",
                "Migrate to a modern algorithm such as RS256, PS256, ES256, or EdDSA."
            )
        }
        if (algorithm.startsWith("HS")) {
            findings += JwtFinding(
                "alg-hmac-secret",
                JwtSeverity.LOW,
                "Symmetric HMAC algorithm $algorithm",
                "HMAC security depends on a long, high-entropy shared secret.",
                "Use a random secret at least as long as the hash output and run the wordlist test."
            )
        }
        return findings
    }

    private fun headerParameterFindings(header: Map<String, Any?>): List<JwtFinding> {
        val findings = mutableListOf<JwtFinding>()
        for (parameter in RISKY_URL_HEADERS) {
            if (header.containsKey(parameter)) {
                findings += JwtFinding(
                    "header-$parameter",
                    JwtSeverity.HIGH,
                    "Risky header parameter '$parameter'",
                    "The '$parameter' header can point verification at an attacker-controlled key.",
                    "Remove '$parameter' or restrict it to a trusted allowlist of sources."
                )
            }
        }
        if (header.containsKey("kid")) {
            findings += JwtFinding(
                "header-kid",
                JwtSeverity.MEDIUM,
                "Header parameter 'kid' present",
                "An unvalidated 'kid' can enable key injection or path and query manipulation.",
                "Validate 'kid' against a fixed key set and never use it in file paths or queries."
            )
        }
        return findings
    }

    private fun lifetimeFindings(payload: Map<String, Any?>): List<JwtFinding> {
        val findings = mutableListOf<JwtFinding>()
        val expiration = longClaim(payload, "exp")
        if (expiration == null) {
            findings += JwtFinding(
                "exp-missing",
                JwtSeverity.MEDIUM,
                "Missing expiry (exp)",
                "The token has no exp claim, so it never expires.",
                "Add a short exp claim so tokens stop being accepted after a bounded lifetime."
            )
            return findings
        }
        val now = Instant.now().epochSecond
        if (expiration < now) {
            findings += JwtFinding(
                "exp-expired",
                JwtSeverity.INFO,
                "Token already expired",
                "The exp claim is in the past relative to the current time.",
                "Expired tokens must be rejected; no action is needed if this is expected."
            )
        }
        val start = longClaim(payload, "iat") ?: longClaim(payload, "nbf")
        if (start != null && expiration - start > ONE_DAY_SECONDS) {
            findings += JwtFinding(
                "exp-long",
                JwtSeverity.LOW,
                "Lifetime longer than 24 hours",
                "The token is valid for more than a day, widening the window for misuse.",
                "Shorten the lifetime and use refresh tokens for longer sessions."
            )
        }
        return findings
    }

    private fun sensitiveClaimFindings(payload: Map<String, Any?>): List<JwtFinding> =
        payload.keys
            .filter { it.lowercase() in SENSITIVE_CLAIM_NAMES }
            .map { name ->
                JwtFinding(
                    "claim-$name",
                    JwtSeverity.HIGH,
                    "Sensitive claim name '$name'",
                    "The claim '$name' looks like it carries a secret inside a readable token.",
                    "Remove secrets from token claims; the payload is only encoded, not encrypted."
                )
            }

    private fun runWordlist(
        request: JwtAnalysisRequest,
        algorithm: String?,
        parts: List<String>,
        progress: ProgressSink,
        cancellation: CancellationToken
    ): JwtWordlistResult? {
        if (request.wordlist.isEmpty()) {
            return null
        }
        val macAlgorithm = HMAC_ALGORITHMS[algorithm] ?: return JwtWordlistResult(0, false, null)
        val signingInput = "${parts[0]}.${parts[1]}".toByteArray(StandardCharsets.US_ASCII)
        val expected = decodeUrl(parts[2])
        val total = request.wordlist.size
        var tested = 0
        for (candidate in request.wordlist) {
            if (cancellation.cancelled) {
                return JwtWordlistResult(tested, true, null)
            }
            tested++
            if (matchesHmac(macAlgorithm, candidate, signingInput, expected)) {
                progress.report(100)
                return JwtWordlistResult(tested, false, candidate)
            }
            progress.report(tested * 100 / total)
        }
        return JwtWordlistResult(tested, false, null)
    }

    private fun matchesHmac(
        macAlgorithm: String,
        secret: String,
        signingInput: ByteArray,
        expected: ByteArray
    ): Boolean {
        return secretReadings(secret).any { bytes ->
            bytes.isNotEmpty() && MessageDigest.isEqual(hmac(macAlgorithm, bytes, signingInput), expected)
        }
    }

    private fun secretReadings(secret: String): List<ByteArray> {
        val text = secret.toByteArray(StandardCharsets.UTF_8)
        val decoded = SECRET_SCHEMES.mapNotNull { scheme ->
            (EncodingCodec.decode(secret.trim(), scheme) as? DecodeResult.Success)?.bytes?.takeIf { it.isNotEmpty() }
        }
        return (listOf(text) + decoded).distinctBy { it.toList() }
    }

    private fun buildVariants(
        request: JwtAnalysisRequest,
        algorithm: String?,
        header: Map<String, Any?>,
        parts: List<String>
    ): List<JwtVariant> {
        if (!request.generateVariants) {
            return emptyList()
        }
        val variants = mutableListOf<JwtVariant>()
        variants += noneVariant(header, parts)
        variants += confusionVariant(request, algorithm, header, parts)
        return variants
    }

    private fun noneVariant(header: Map<String, Any?>, parts: List<String>): JwtVariant {
        val forged = header.toMutableMap()
        forged["alg"] = "none"
        val encodedHeader = encodeJson(forged)
        val token = "$encodedHeader.${parts[1]}."
        return JwtVariant(
            "alg=none",
            token,
            "Authorised-testing variant: accepted only by servers that trust alg=none."
        )
    }

    private fun confusionVariant(
        request: JwtAnalysisRequest,
        algorithm: String?,
        header: Map<String, Any?>,
        parts: List<String>
    ): JwtVariant {
        val label = "RS256 to HS256 key confusion"
        if (algorithm == null || !algorithm.startsWith("RS")) {
            return JwtVariant(label, "", "Skipped: the token is not signed with an RSA algorithm.")
        }
        val pem = request.signerPublicKeyPem?.trim()?.takeIf { it.isNotEmpty() }
            ?: return JwtVariant(label, "", "Provide the signer public key (PEM) to forge this variant.")
        val forged = header.toMutableMap()
        forged["alg"] = "HS256"
        val encodedHeader = encodeJson(forged)
        val signingInput = "$encodedHeader.${parts[1]}".toByteArray(StandardCharsets.US_ASCII)
        val signature = hmac("HmacSHA256", pem.toByteArray(StandardCharsets.UTF_8), signingInput)
        val token = "$encodedHeader.${parts[1]}.${encodeUrl(signature)}"
        return JwtVariant(
            label,
            token,
            "Authorised-testing variant: HS256 signed with the RSA public key as the secret."
        )
    }

    private fun parseSegment(segment: String): Map<String, Any?> {
        val bytes = runCatching { decodeUrl(segment) }.getOrNull() ?: return emptyMap()
        val text = String(bytes, StandardCharsets.UTF_8)
        return runCatching { JSONObjectUtils.parse(text) }.getOrDefault(emptyMap())
    }

    private fun longClaim(payload: Map<String, Any?>, name: String): Long? =
        (payload[name] as? Number)?.toLong()

    private fun encodeJson(value: Map<String, Any?>): String {
        val json = JSONObjectUtils.toJSONString(value)
        return encodeUrl(json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun hmac(macAlgorithm: String, key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(macAlgorithm)
        mac.init(SecretKeySpec(key, macAlgorithm))
        return mac.doFinal(data)
    }

    private fun decodeUrl(value: String): ByteArray = BASE64_URL_DECODER.decode(value)

    private fun encodeUrl(bytes: ByteArray): String = BASE64_URL_ENCODER.encodeToString(bytes)

    private fun failure(reason: String): JwtAnalysis =
        JwtAnalysis(null, emptyList(), null, emptyList(), reason)

    companion object {
        private const val ONE_DAY_SECONDS = 86400L

        private val DEPRECATED_ALGORITHMS = setOf("RSA1_5", "RS1", "HS1")

        private val RISKY_URL_HEADERS = listOf("jku", "x5u", "jwk")

        private val SENSITIVE_CLAIM_NAMES = setOf(
            "password", "passwd", "pwd", "secret", "ssn", "api_key", "apikey",
            "access_token", "refresh_token", "private_key", "privatekey", "credit_card", "creditcard"
        )

        private val SECRET_SCHEMES = listOf(
            EncodingScheme.HEX, EncodingScheme.BASE64, EncodingScheme.BASE64URL, EncodingScheme.BASE32
        )

        private val HMAC_ALGORITHMS = mapOf(
            "HS256" to "HmacSHA256",
            "HS384" to "HmacSHA384",
            "HS512" to "HmacSHA512"
        )

        private val BASE64_URL_DECODER = Base64.getUrlDecoder()
        private val BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding()
    }
}
