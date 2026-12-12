package com.sk.devutils.util.jose

import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEDecrypter
import com.nimbusds.jose.JWEEncrypter
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.JWSVerifier
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.AESDecrypter
import com.nimbusds.jose.crypto.AESEncrypter
import com.nimbusds.jose.crypto.DirectDecrypter
import com.nimbusds.jose.crypto.DirectEncrypter
import com.nimbusds.jose.crypto.ECDHDecrypter
import com.nimbusds.jose.crypto.ECDHEncrypter
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jose.crypto.Ed25519Signer
import com.nimbusds.jose.crypto.Ed25519Verifier
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jose.crypto.PasswordBasedDecrypter
import com.nimbusds.jose.crypto.PasswordBasedEncrypter
import com.nimbusds.jose.crypto.RSADecrypter
import com.nimbusds.jose.crypto.RSAEncrypter
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.crypto.X25519Decrypter
import com.nimbusds.jose.crypto.X25519Encrypter
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.util.Base64URL
import com.nimbusds.jose.util.JSONObjectUtils
import com.sk.cryptoutils.crypto.jose.JweService
import com.sk.cryptoutils.crypto.jose.JwsFamily
import com.sk.cryptoutils.crypto.jose.JwsService
import com.sk.devutils.util.spi.TextPosition
import java.io.ByteArrayOutputStream
import java.text.ParseException
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.spec.SecretKeySpec
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

enum class TokenType { AUTO, JWT, JWE }

enum class TokenKind { JWS, JWE, JWE_JSON }

enum class WrapOutput { BOTH, JWT, JWE }

class JoseProblem(val optionKey: String?, message: String) : RuntimeException(message)

data class BodyProblem(val reason: String, val position: TextPosition?)

data class UnwrapOptions(
    val tokenType: TokenType = TokenType.AUTO,
    val decryptionKey: String = "",
    val verificationKey: String = "",
    val keyFormat: SecretFormat = SecretFormat.AUTO,
    val allowedAlgorithms: List<String> = emptyList(),
    val expectedAlgorithm: String = "",
    val expectedIssuer: String = "",
    val expectedAudience: String = "",
    val clockSkewSeconds: Int = JoseComboCodec.DEFAULT_CLOCK_SKEW,
    val maxP2c: Int = JweService.MAX_PBES2_COUNT,
    val maxInflatedBytes: Int = JoseComboCodec.DEFAULT_MAX_INFLATED_BYTES
)

data class WrapOptions(
    val output: WrapOutput = WrapOutput.BOTH,
    val signAlgorithm: String = "RS256",
    val signingKey: String = "",
    val keyManagement: String = "RSA-OAEP-256",
    val contentEncryption: String = "A256GCM",
    val encryptionKey: String = "",
    val keyFormat: SecretFormat = SecretFormat.AUTO,
    val addStandardClaims: Boolean = false,
    val lifetimeSeconds: Long = JoseComboCodec.DEFAULT_LIFETIME_SECONDS,
    val jwsHeaders: String = "",
    val jweHeaders: String = "",
    val apu: String = "",
    val apv: String = "",
    val zip: Boolean = false,
    val p2c: Int = JoseComboCodec.DEFAULT_P2C,
    val maxP2c: Int = JweService.MAX_PBES2_COUNT,
    val includeContentType: Boolean = false
)

class UnwrapReport(
    val tokenType: String,
    val nested: Boolean,
    val jweAlgorithm: String?,
    val jweEncryption: String?,
    val jwsAlgorithm: String?,
    val jweHeader: String?,
    val jwsHeader: String?,
    val claimsJson: String?,
    val payloadText: String?,
    val decryptedJwt: String?,
    val segments: Map<String, String>,
    val signature: SignatureState,
    val checks: List<JoseCheck>,
    val findings: List<JoseFinding>,
    val failedStage: String?,
    val failureCause: String?
) {
    val outputAvailable: Boolean
        get() = failedStage == null || failedStage == JoseComboFindings.STAGE_VERIFICATION

    val outputText: String
        get() = if (outputAvailable) claimsJson ?: payloadText.orEmpty() else ""

    val valid: Boolean?
        get() = when {
            failedStage != null -> false
            signature == SignatureState.FAILED || signature == SignatureState.UNSIGNED -> false
            checks.any { !it.passed } || findings.any { it.severity == FindingSeverity.ERROR } -> false
            signature == SignatureState.NOT_VERIFIED -> null
            else -> true
        }
}

class WrapResult(
    val jwt: String?,
    val jwtHeader: String?,
    val jwtPayload: String?,
    val jwe: String?,
    val jweHeader: String?,
    val findings: List<JoseFinding>
) {
    val primary: String get() = jwe ?: jwt.orEmpty()
}

class JoseComboCodec(
    private val clock: Clock = Clock.systemUTC(),
    private val keys: JoseKeyParser = JoseKeyParser()
) {

    private sealed interface Shape {
        class Jwe(val parts: JweParts, val json: Boolean) : Shape
        class Jws(val token: String) : Shape
    }

    private class JweParts(
        val protectedB64: String,
        val header: Map<String, Any?>,
        val encryptedKey: Base64URL,
        val iv: Base64URL,
        val cipherText: Base64URL,
        val tag: Base64URL,
        val aad: ByteArray,
        val segments: Map<String, String>
    )

    private class State {
        var tokenType = TOKEN_UNKNOWN
        var nested = false
        var jweAlgorithm: String? = null
        var jweEncryption: String? = null
        var jwsAlgorithm: String? = null
        var jweHeader: String? = null
        var jwsHeader: String? = null
        var claimsJson: String? = null
        var payloadText: String? = null
        var decryptedJwt: String? = null
        var claims: Map<String, Any?>? = null
        var signature = SignatureState.NOT_APPLICABLE
        var failedStage: String? = null
        var failureCause: String? = null
        val segments = LinkedHashMap<String, String>()
        val checks = mutableListOf<JoseCheck>()
        val findings = mutableListOf<JoseFinding>()

        fun fail(stage: String, cause: String, finding: JoseFinding?) {
            if (failedStage == null) {
                failedStage = stage
                failureCause = cause
            }
            if (finding != null) findings += finding
        }

        fun toReport() = UnwrapReport(
            tokenType, nested, jweAlgorithm, jweEncryption, jwsAlgorithm, jweHeader, jwsHeader, claimsJson,
            payloadText, decryptedJwt, segments, signature, checks, findings, failedStage, failureCause
        )
    }

    private class SigningPlan(val algorithm: String, val key: JoseKey, val jwk: JWK?, val header: Map<String, Any?>)

    private class EncryptionPlan(
        val algorithm: String,
        val encryption: String,
        val key: JoseKey,
        val jwk: JWK?,
        val header: Map<String, Any?>,
        val p2c: Int
    )

    private val mapper: JsonMapper = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()

    fun detectKind(input: String, tokenType: TokenType): TokenKind =
        when (val shape = detect(input.trim(), tokenType)) {
            is Shape.Jwe -> if (shape.json) TokenKind.JWE_JSON else TokenKind.JWE
            is Shape.Jws -> TokenKind.JWS
        }

    fun unwrap(input: String, options: UnwrapOptions): UnwrapReport {
        val state = State()
        try {
            process(input.trim(), options, state)
        } catch (failure: JoseStageFailure) {
            state.fail(failure.stage, failure.causeText, failure.finding)
        }
        return state.toReport()
    }

    fun bodyProblem(body: String, requireObject: Boolean): BodyProblem? {
        if (body.isBlank()) return BodyProblem(JoseComboFindings.text("error.bodyEmpty"), null)
        val node: JsonNode = try {
            mapper.readTree(body)
        } catch (invalid: JacksonException) {
            val location = invalid.location
            val position = if (location != null && location.lineNr > 0) {
                TextPosition(location.lineNr, location.columnNr.coerceAtLeast(1))
            } else {
                TextPosition(1, 1)
            }
            return BodyProblem(invalid.originalMessage ?: invalid.message.orEmpty(), position)
        }
        if (requireObject && !node.isObject) {
            return BodyProblem(JoseComboFindings.text("error.bodyNotObject"), TextPosition(1, 1))
        }
        return null
    }

    fun wrapProblems(options: WrapOptions): List<JoseProblem> {
        val problems = mutableListOf<JoseProblem>()
        collect(problems) { if (options.output != WrapOutput.JWE) signingPlan(options) }
        collect(problems) { if (options.output != WrapOutput.JWT) encryptionPlan(options, options.output == WrapOutput.BOTH) }
        return problems
    }

    fun wrap(body: String, options: WrapOptions): WrapResult {
        val signs = options.output != WrapOutput.JWE
        val encrypts = options.output != WrapOutput.JWT
        bodyProblem(body, signs || options.addStandardClaims)?.let {
            throw JoseStageFailure(JoseComboFindings.STAGE_PARSE, it.reason)
        }
        val signingPlan = if (signs) signingPlan(options) else null
        val encryptionPlan = if (encrypts) encryptionPlan(options, signs) else null
        val findings = mutableListOf<JoseFinding>()
        if (encryptionPlan?.algorithm == RSA1_5) findings += JoseComboFindings.legacyRsa15()
        if (signs && encryptionPlan != null &&
            !(encryptionPlan.header["cty"] as? String).equals(CTY_JWT, ignoreCase = true)
        ) findings += JoseComboFindings.nestedWithoutContentTypeOnWrap()
        val claimsJson = if (options.addStandardClaims) withStandardClaims(body.trim(), options.lifetimeSeconds) else body.trim()
        val signed = signingPlan?.let { sign(it, claimsJson) }
        val encrypted = encryptionPlan?.let { encrypt(it, signed?.token ?: claimsJson) }
        return WrapResult(
            signed?.token,
            signed?.header,
            signed?.let { pretty(claimsJson) },
            encrypted?.token,
            encrypted?.header,
            findings
        )
    }

    private fun collect(problems: MutableList<JoseProblem>, block: () -> Unit) {
        try {
            block()
        } catch (problem: JoseProblem) {
            problems += problem
        }
    }

    private fun process(input: String, options: UnwrapOptions, state: State) {
        val shape = detect(input, options.tokenType)
        val decryptionKey = keys.parse(options.decryptionKey, options.keyFormat)
        val verificationKey = keys.parse(options.verificationKey, options.keyFormat)
        when (shape) {
            is Shape.Jwe -> {
                state.tokenType = if (shape.json) TOKEN_JWE_JSON else TOKEN_JWE
                unwrapJwe(shape.parts, decryptionKey, verificationKey, options, state)
            }
            is Shape.Jws -> {
                state.tokenType = TOKEN_JWS
                processJws(shape.token, verificationKey, options, state)
            }
        }
        finish(options, state)
    }


    private fun detect(input: String, tokenType: TokenType): Shape {
        if (input.isEmpty()) throw parseFailure(JoseComboFindings.text("error.notAToken"))
        val shape = if (input.startsWith("{")) detectJson(input) else detectCompact(input)
        val isJwe = shape is Shape.Jwe
        if (tokenType == TokenType.JWE && !isJwe || tokenType == TokenType.JWT && isJwe) {
            throw parseFailure(
                JoseComboFindings.text(
                    "error.tokenTypeMismatch",
                    tokenType.name,
                    if (isJwe) TOKEN_JWE else TOKEN_JWS
                )
            )
        }
        return shape
    }

    private fun detectJson(input: String): Shape {
        val map = try {
            JSONObjectUtils.parse(input)
        } catch (failure: ParseException) {
            throw parseFailure(JoseComboFindings.text("error.notAToken"), failure)
        }
        if (map.containsKey("ciphertext")) return Shape.Jwe(parseJweJson(map), true)
        if (map.containsKey("signatures") || map.containsKey("signature")) {
            throw parseFailure(JoseComboFindings.text("error.jwsJsonUnsupported"))
        }
        throw parseFailure(JoseComboFindings.text("error.notAToken"))
    }

    private fun detectCompact(input: String): Shape {
        val token = BEARER.replaceFirst(input.filterNot { it.isWhitespace() }, "")
        val parts = token.split('.')
        if (parts.size >= JWS_SEGMENTS) {
            val peek = runCatching { parseHeaderSegment(parts[0]) }.getOrNull()
            if (peek != null && isUnencoded(peek)) {
                throw JoseStageFailure(
                    JoseComboFindings.STAGE_PARSE,
                    JoseComboFindings.text("finding.b64Unsupported"),
                    JoseComboFindings.unencodedPayload()
                )
            }
        }
        if (parts.any { !BASE64URL.matches(it) }) throw parseFailure(JoseComboFindings.text("error.notAToken"))
        return when (parts.size) {
            JWE_SEGMENTS -> Shape.Jwe(parseJweCompact(parts), false)
            JWS_SEGMENTS -> Shape.Jws(token)
            else -> throw parseFailure(JoseComboFindings.text("error.notAToken"))
        }
    }

    private fun parseJweCompact(parts: List<String>): JweParts {
        val header = parseHeaderSegment(parts[0])
        val segments = linkedMapOf(
            SEG_JWE_HEADER to parts[0],
            SEG_JWE_KEY to parts[1],
            SEG_JWE_IV to parts[2],
            SEG_JWE_CIPHERTEXT to parts[3],
            SEG_JWE_TAG to parts[4]
        )
        return JweParts(
            parts[0], header, Base64URL(parts[1]), Base64URL(parts[2]), Base64URL(parts[3]), Base64URL(parts[4]),
            parts[0].toByteArray(Charsets.US_ASCII), segments
        )
    }

    private fun parseJweJson(map: Map<String, Any?>): JweParts {
        val protectedB64 = map["protected"] as? String ?: ""
        val protectedHeader = if (protectedB64.isEmpty()) emptyMap() else parseHeaderSegment(protectedB64)
        val recipient = (map["recipients"] as? List<*>)?.firstOrNull()?.let(::asMap) ?: map
        val merged = LinkedHashMap<String, Any?>()
        asMap(map["unprotected"])?.let { merged.putAll(it) }
        asMap(recipient["header"])?.let { merged.putAll(it) }
        merged.putAll(protectedHeader)
        val aadSegment = map["aad"] as? String
        val aad = if (aadSegment == null) protectedB64 else "$protectedB64.$aadSegment"
        val encryptedKey = recipient["encrypted_key"] as? String ?: ""
        val iv = map["iv"] as? String ?: ""
        val cipherText = map["ciphertext"] as? String ?: ""
        val tag = map["tag"] as? String ?: ""
        val segments = linkedMapOf(
            SEG_JWE_HEADER to protectedB64,
            SEG_JWE_KEY to encryptedKey,
            SEG_JWE_IV to iv,
            SEG_JWE_CIPHERTEXT to cipherText,
            SEG_JWE_TAG to tag
        )
        return JweParts(
            protectedB64, merged, Base64URL(encryptedKey), Base64URL(iv), Base64URL(cipherText), Base64URL(tag),
            aad.toByteArray(Charsets.US_ASCII), segments
        )
    }

    private fun asMap(value: Any?): Map<String, Any?>? =
        (value as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }

    private fun parseHeaderSegment(segment: String): Map<String, Any?> {
        try {
            return JSONObjectUtils.parse(String(Base64URL(segment).decode(), Charsets.UTF_8))
        } catch (failure: ParseException) {
            throw parseFailure(JoseComboFindings.text("error.headerInvalid"), failure)
        } catch (failure: IllegalArgumentException) {
            throw parseFailure(JoseComboFindings.text("error.headerInvalid"), failure)
        }
    }

    private fun parseFailure(cause: String, origin: Throwable? = null) =
        JoseStageFailure(JoseComboFindings.STAGE_PARSE, cause, cause = origin)

    private fun isUnencoded(header: Map<String, Any?>): Boolean =
        header["b64"] == false || (header["crit"] as? List<*>)?.contains("b64") == true

    private fun checkCritical(header: Map<String, Any?>) {
        if (isUnencoded(header)) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_PARSE,
                JoseComboFindings.text("finding.b64Unsupported"),
                JoseComboFindings.unencodedPayload()
            )
        }
        val critical = (header["crit"] as? List<*>)?.map { it.toString() }.orEmpty()
        if (critical.isNotEmpty()) {
            throw parseFailure(JoseComboFindings.text("error.critUnsupported", critical.joinToString(", ")))
        }
    }

    private fun unwrapJwe(
        parts: JweParts,
        key: JoseKey?,
        verificationKey: JoseKey?,
        options: UnwrapOptions,
        state: State
    ) {
        val header = parts.header
        state.jweHeader = pretty(JSONObjectUtils.toJSONString(header))
        state.segments.putAll(parts.segments)
        val algorithm = header["alg"] as? String ?: throw parseFailure(JoseComboFindings.text("error.noAlg"))
        val encryption = header["enc"] as? String ?: throw parseFailure(JoseComboFindings.text("error.noEnc"))
        state.jweAlgorithm = algorithm
        state.jweEncryption = encryption
        if (algorithm == RSA1_5) state.findings += JoseComboFindings.legacyRsa15()
        checkCritical(header)
        if (algorithm.startsWith(PBES2_PREFIX)) checkIterationCount(header, options.maxP2c)
        val plain = decryptPayload(parts, algorithm, encryption, key, options)
        val text = String(plain, Charsets.UTF_8).trim()
        if (NESTED_JWS.matches(text)) {
            state.nested = true
            state.decryptedJwt = text
            if (!(header["cty"] as? String).equals(CTY_JWT, ignoreCase = true)) {
                state.findings += JoseComboFindings.nestedWithoutContentType()
            }
            processJws(text, verificationKey, options, state)
        } else {
            state.signature = SignatureState.NOT_APPLICABLE
            state.findings += JoseComboFindings.jweOnlyUnsigned()
            setPayload(state, plain)
        }
    }

    private fun checkIterationCount(header: Map<String, Any?>, maximum: Int) {
        val count = (header["p2c"] as? Number)?.toLong()
            ?: throw JoseStageFailure(
                JoseComboFindings.STAGE_DECRYPTION,
                JoseComboFindings.text("error.p2cMissing")
            )
        if (count > maximum) {
            val finding = JoseComboFindings.p2cTooHigh(count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), maximum)
            throw JoseStageFailure(JoseComboFindings.STAGE_DECRYPTION, finding.message, finding)
        }
    }

    private fun decryptPayload(
        parts: JweParts,
        algorithm: String,
        encryption: String,
        key: JoseKey?,
        options: UnwrapOptions
    ): ByteArray {
        if (key == null) {
            throw JoseStageFailure(JoseComboFindings.STAGE_DECRYPTION, JoseComboFindings.text("error.noDecryptionKey"))
        }
        val failures = ArrayList<JoseStageFailure>()
        for (variant in key.variants()) {
            try {
                return decryptWith(parts, algorithm, encryption, variant, options)
            } catch (failure: JoseStageFailure) {
                failures += failure
            }
        }
        throw failures.firstOrNull { it.cause !is KeySizeMismatch } ?: failures.first()
    }

    private class KeySizeMismatch : RuntimeException()

    private fun decryptWith(
        parts: JweParts,
        algorithm: String,
        encryption: String,
        key: JoseKey,
        options: UnwrapOptions
    ): ByteArray {
        val kid = parts.header["kid"] as? String
        try {
            val decrypter = decrypterFor(algorithm, encryption, key, kid)
            val supported = JWEAlgorithm.parse(algorithm) in decrypter.supportedJWEAlgorithms() &&
                EncryptionMethod.parse(encryption) in decrypter.supportedEncryptionMethods()
            if (!supported) {
                throw JoseStageFailure(
                    JoseComboFindings.STAGE_DECRYPTION,
                    JoseComboFindings.text("error.unsupportedAlgorithm", algorithm, encryption)
                )
            }
            val header = JWEHeader.parse(parts.header - ZIP, Base64URL(parts.protectedB64))
            val encryptedKey = parts.encryptedKey.takeIf { it.toString().isNotEmpty() }
            val raw = decrypter.decrypt(header, encryptedKey, parts.iv, parts.cipherText, parts.tag, parts.aad)
            return when (val zip = parts.header[ZIP] as? String) {
                null -> raw
                ZIP_DEFLATE -> inflate(raw, options.maxInflatedBytes)
                else -> throw JoseStageFailure(
                    JoseComboFindings.STAGE_DECRYPTION,
                    JoseComboFindings.text("error.unsupportedZip", zip)
                )
            }
        } catch (failure: JoseStageFailure) {
            throw failure
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_DECRYPTION,
                failure.message ?: failure.javaClass.simpleName,
                cause = failure
            )
        }
    }

    private fun sizedSecret(algorithm: String, encryption: String, key: JoseKey, kid: String?, stage: String): ByteArray {
        val parsed = JWEAlgorithm.parse(algorithm)
        val expected = when {
            parsed in AES_KEY_WRAP_ALGORITHMS -> AES_KEY_BYTES[algorithm]
            parsed == JWEAlgorithm.DIR -> CEK_BYTES[encryption]
            else -> null
        }
        val bytes = key.secretBytes(kid, expected)
        if (expected != null && bytes.size != expected) {
            val target = if (parsed == JWEAlgorithm.DIR) "$algorithm with $encryption" else algorithm
            throw JoseStageFailure(
                stage,
                JoseComboFindings.text("error.keyLength", target, expected, bytes.size) + keys.formatHint(key) { it == expected },
                cause = KeySizeMismatch()
            )
        }
        return bytes
    }

    private fun decrypterFor(algorithm: String, encryption: String, key: JoseKey, kid: String?): JWEDecrypter {
        val parsed = JWEAlgorithm.parse(algorithm)
        val stage = JoseComboFindings.STAGE_DECRYPTION
        return when {
            parsed in RSA_ALGORITHMS -> RSADecrypter(jwkOf<RSAKey>(key, kid, algorithm))
            parsed in AES_KEY_WRAP_ALGORITHMS -> AESDecrypter(sizedSecret(algorithm, encryption, key, kid, stage))
            parsed == JWEAlgorithm.DIR -> DirectDecrypter(SecretKeySpec(sizedSecret(algorithm, encryption, key, kid, stage), AES))
            parsed in PBES2_ALGORITHMS -> PasswordBasedDecrypter(key.secretBytes(kid))
            parsed in ECDH_ALGORITHMS -> when (val jwk = if (key.secret == null) key.select(kid) else null) {
                is ECKey -> ECDHDecrypter(jwk)
                is OctetKeyPair -> X25519Decrypter(jwk)
                else -> throw mismatch(algorithm, key, kid)
            }
            else -> throw JoseStageFailure(
                JoseComboFindings.STAGE_DECRYPTION,
                JoseComboFindings.text("error.unsupportedAlgorithm", algorithm, "-")
            )
        }
    }

    private inline fun <reified T : JWK> jwkOf(key: JoseKey, kid: String?, algorithm: String): T {
        val jwk = if (key.secret == null) key.select(kid) else null
        return jwk as? T ?: throw mismatch(algorithm, key, kid)
    }

    private fun mismatch(algorithm: String, key: JoseKey, kid: String?) = JoseStageFailure(
        JoseComboFindings.STAGE_DECRYPTION,
        JoseComboFindings.text("error.keyAlgorithmMismatch", algorithm, key.typeFor(kid).name)
    )

    private fun inflate(data: ByteArray, maximum: Int): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(INFLATE_BUFFER)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, count)
                if (out.size() > maximum) {
                    val finding = JoseComboFindings.inflateTooLarge(maximum)
                    throw JoseStageFailure(JoseComboFindings.STAGE_DECRYPTION, finding.message, finding)
                }
            }
            return out.toByteArray()
        } catch (failure: DataFormatException) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_DECRYPTION,
                JoseComboFindings.text("error.inflateFailed"),
                cause = failure
            )
        } finally {
            inflater.end()
        }
    }

    private fun processJws(token: String, key: JoseKey?, options: UnwrapOptions, state: State) {
        val parts = token.split('.')
        if (parts.size != JWS_SEGMENTS || parts.any { !BASE64URL.matches(it) }) {
            throw parseFailure(JoseComboFindings.text("error.notAToken"))
        }
        val header = parseHeaderSegment(parts[0])
        state.jwsHeader = pretty(JSONObjectUtils.toJSONString(header))
        state.segments[SEG_JWS_HEADER] = parts[0]
        state.segments[SEG_JWS_PAYLOAD] = parts[1]
        state.segments[SEG_JWS_SIGNATURE] = parts[2]
        checkCritical(header)
        val algorithm = header["alg"] as? String ?: throw parseFailure(JoseComboFindings.text("error.noAlg"))
        state.jwsAlgorithm = algorithm
        setPayload(state, Base64URL(parts[1]).decode())
        when {
            algorithm.equals(ALG_NONE, ignoreCase = true) -> {
                state.signature = SignatureState.UNSIGNED
                state.findings += JoseComboFindings.unsigned()
            }
            key == null -> {
                state.signature = SignatureState.NOT_VERIFIED
                state.findings += JoseComboFindings.notVerified()
                if (options.allowedAlgorithms.isNotEmpty() && algorithm !in options.allowedAlgorithms) {
                    state.findings += JoseComboFindings.algorithmNotAllowed(algorithm, options.allowedAlgorithms)
                }
            }
            else -> try {
                verifySignature(parts, header, algorithm, key, options)
                state.signature = SignatureState.VERIFIED
            } catch (failure: JoseStageFailure) {
                state.signature = SignatureState.FAILED
                state.fail(JoseComboFindings.STAGE_VERIFICATION, failure.causeText, failure.finding)
            }
        }
    }

    private fun verifySignature(
        parts: List<String>,
        header: Map<String, Any?>,
        algorithm: String,
        key: JoseKey,
        options: UnwrapOptions
    ) {
        try {
            val kid = header["kid"] as? String
            val jwk = if (key.secret == null) key.select(kid) else null
            val keyType = JoseKey.typeOf(key.secret, jwk)
            val family = runCatching { JwsService.familyOf(algorithm) }.getOrNull()
            val allowed = options.allowedAlgorithms.ifEmpty { defaultAllowed(keyType) }
            if (family == null || keyTypeOf(family) != keyType) {
                val finding = if (family == JwsFamily.HMAC && key.fromPem) {
                    JoseComboFindings.pemHmacConfusion(algorithm)
                } else {
                    JoseComboFindings.keyTypeMismatch(algorithm, keyType.name)
                }
                rejectWith(finding)
            }
            if (algorithm !in allowed) rejectWith(JoseComboFindings.algorithmNotAllowed(algorithm, allowed))
            val verifiers: List<() -> JWSVerifier> = when (family) {
                JwsFamily.HMAC -> key.hmacCandidates(kid, HMAC_MINIMUM_BYTES[algorithm] ?: 0).map { bytes -> { MACVerifier(bytes) } }
                JwsFamily.RSA -> listOf { RSASSAVerifier(jwk as RSAKey) }
                JwsFamily.EC -> listOf { ECDSAVerifier(jwk as ECKey) }
                JwsFamily.EDWARDS -> listOf { Ed25519Verifier((jwk as OctetKeyPair).toPublicJWK()) }
            }
            val input = "${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII)
            val header = JWSHeader.parse(Base64URL(parts[0]))
            var lastError: Exception? = null
            val valid = verifiers.any { create ->
                try {
                    create().verify(header, input, Base64URL(parts[2]))
                } catch (failure: Exception) {
                    lastError = failure
                    false
                }
            }
            if (!valid && lastError != null && verifiers.size == 1) throw lastError!!
            if (!valid) {
                throw JoseStageFailure(
                    JoseComboFindings.STAGE_VERIFICATION,
                    JoseComboFindings.text("error.signatureMismatch")
                )
            }
        } catch (failure: JoseStageFailure) {
            throw failure
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_VERIFICATION,
                failure.message ?: failure.javaClass.simpleName,
                cause = failure
            )
        }
    }

    private fun rejectWith(finding: JoseFinding): Nothing =
        throw JoseStageFailure(JoseComboFindings.STAGE_VERIFICATION, finding.message, finding)

    private fun defaultAllowed(type: JoseKeyType): List<String> = when (type) {
        JoseKeyType.OCT -> listOf("HS256", "HS384", "HS512")
        JoseKeyType.RSA -> listOf("RS256", "RS384", "RS512", "PS256", "PS384", "PS512")
        JoseKeyType.EC -> listOf("ES256", "ES384", "ES512", "ES256K")
        JoseKeyType.OKP -> listOf("EdDSA")
    }

    private fun keyTypeOf(family: JwsFamily): JoseKeyType = when (family) {
        JwsFamily.HMAC -> JoseKeyType.OCT
        JwsFamily.RSA -> JoseKeyType.RSA
        JwsFamily.EC -> JoseKeyType.EC
        JwsFamily.EDWARDS -> JoseKeyType.OKP
    }

    private fun setPayload(state: State, bytes: ByteArray) {
        val text = String(bytes, Charsets.UTF_8)
        val claims = try {
            JSONObjectUtils.parse(text)
        } catch (_: ParseException) {
            null
        }
        if (claims != null) {
            state.claims = claims
            state.claimsJson = pretty(text)
        } else {
            state.payloadText = text
            state.findings += JoseComboFindings.payloadNotJson()
        }
    }

    private fun finish(options: UnwrapOptions, state: State) {
        val claims = state.claims
        if (claims != null) {
            state.checks += timeChecks(claims, options.clockSkewSeconds.toLong())
            expectedIssuer(claims, options, state)
            expectedAudience(claims, options, state)
        }
        val expectedAlgorithm = options.expectedAlgorithm.trim()
        val actualAlgorithm = state.jwsAlgorithm ?: state.jweAlgorithm
        if (expectedAlgorithm.isNotEmpty() && actualAlgorithm != null && expectedAlgorithm != actualAlgorithm) {
            state.findings += JoseComboFindings.expectedMismatch("alg", expectedAlgorithm, actualAlgorithm)
        }
    }

    private fun expectedIssuer(claims: Map<String, Any?>, options: UnwrapOptions, state: State) {
        val expected = options.expectedIssuer.trim()
        if (expected.isEmpty()) return
        val actual = claims["iss"]?.toString().orEmpty()
        if (actual != expected) state.findings += JoseComboFindings.expectedMismatch("iss", expected, actual)
    }

    private fun expectedAudience(claims: Map<String, Any?>, options: UnwrapOptions, state: State) {
        val expected = options.expectedAudience.trim()
        if (expected.isEmpty()) return
        val audience = claims["aud"]
        val values = when (audience) {
            is List<*> -> audience.map { it.toString() }
            null -> emptyList()
            else -> listOf(audience.toString())
        }
        if (expected !in values) {
            state.findings += JoseComboFindings.expectedMismatch("aud", expected, values.joinToString(", "))
        }
    }

    private fun timeChecks(claims: Map<String, Any?>, skew: Long): List<JoseCheck> {
        val now = clock.instant().epochSecond
        val checks = mutableListOf<JoseCheck>()
        for (name in TIME_CLAIMS) {
            if (!claims.containsKey(name)) continue
            val value = (claims[name] as? Number)?.toLong()
            if (value == null) {
                checks += JoseCheck(name, false, JoseComboFindings.text("check.notNumber", name))
                continue
            }
            val passed = when (name) {
                CLAIM_EXP -> now <= value + skew
                else -> now + skew >= value
            }
            val key = "check.$name.${if (passed) "passed" else "failed"}"
            checks += JoseCheck(name, passed, JoseComboFindings.text(key, Instant.ofEpochSecond(value).toString(), skew))
        }
        return checks
    }

    private fun signingPlan(options: WrapOptions): SigningPlan {
        val algorithm = options.signAlgorithm.trim()
        if (algorithm.equals(ALG_NONE, ignoreCase = true)) {
            throw JoseProblem(KEY_SIGN_ALGORITHM, JoseComboFindings.text("error.noneRejected"))
        }
        if (algorithm !in SIGN_ALGORITHMS) {
            throw JoseProblem(KEY_SIGN_ALGORITHM, JoseComboFindings.text("error.unknownAlgorithm", algorithm))
        }
        val key = parseWrapKey(KEY_SIGNING, options.signingKey, options.keyFormat)
            ?: throw JoseProblem(KEY_SIGNING, JoseComboFindings.text("error.signingKeyRequired"))
        val header = linkedMapOf<String, Any?>("alg" to algorithm, "typ" to CTY_JWT)
        header.putAll(customHeaders(options.jwsHeaders, KEY_JWS_HEADERS, JWS_RESERVED))
        val jwk = selectJwk(key, header["kid"] as? String, KEY_SIGNING)
        val type = JoseKey.typeOf(key.secret, jwk)
        val family = JwsService.familyOf(algorithm)
        if (keyTypeOf(family) != type) {
            throw JoseProblem(KEY_SIGNING, JoseComboFindings.text("error.keyAlgorithmMismatch", algorithm, type.name))
        }
        if (family == JwsFamily.HMAC) {
            val minimum = HMAC_MINIMUM_BYTES.getValue(algorithm)
            val actual = key.hmacCandidates(header["kid"] as? String, minimum).first().size
            if (actual < minimum) {
                throw JoseProblem(
                    KEY_SIGNING,
                    JoseComboFindings.text("error.hmacKeyShort", algorithm, minimum, actual) + keys.formatHint(key) { it >= minimum }
                )
            }
        } else if (jwk != null && !jwk.isPrivate) {
            throw JoseProblem(KEY_SIGNING, JoseComboFindings.text("error.privateKeyRequired", algorithm))
        }
        return SigningPlan(algorithm, key, jwk, header)
    }

    private fun encryptionPlan(options: WrapOptions, nested: Boolean): EncryptionPlan {
        val algorithm = options.keyManagement.trim()
        val encryption = options.contentEncryption.trim()
        if (algorithm !in JweService.KEY_MANAGEMENT) {
            throw JoseProblem(KEY_MANAGEMENT, JoseComboFindings.text("error.unknownKeyManagement", algorithm))
        }
        if (encryption !in JweService.CONTENT_ENCRYPTION) {
            throw JoseProblem(KEY_ENCRYPTION, JoseComboFindings.text("error.unknownContentEncryption", encryption))
        }
        val key = parseWrapKey(KEY_ENCRYPTION_KEY, options.encryptionKey, options.keyFormat)
            ?: throw JoseProblem(KEY_ENCRYPTION_KEY, JoseComboFindings.text("error.encryptionKeyRequired"))
        val header = linkedMapOf<String, Any?>("alg" to algorithm, "enc" to encryption)
        header.putAll(customHeaders(options.jweHeaders, KEY_JWE_HEADERS, JWE_RESERVED))
        if (nested && options.includeContentType) header["cty"] = CTY_JWT
        if (options.zip) header[ZIP] = ZIP_DEFLATE
        if (algorithm.startsWith(ECDH_PREFIX)) {
            if (options.apu.isNotEmpty()) header["apu"] = Base64URL.encode(options.apu.toByteArray(Charsets.UTF_8)).toString()
            if (options.apv.isNotEmpty()) header["apv"] = Base64URL.encode(options.apv.toByteArray(Charsets.UTF_8)).toString()
        }
        val kid = header["kid"] as? String
        val jwk = selectJwk(key, kid, KEY_ENCRYPTION_KEY)
        checkEncryptionKey(algorithm, encryption, key, jwk, kid)
        if (algorithm.startsWith(PBES2_PREFIX) && options.p2c !in 1..options.maxP2c) {
            throw JoseProblem(KEY_P2C, JoseComboFindings.text("error.p2cRange", options.maxP2c))
        }
        return EncryptionPlan(algorithm, encryption, key, jwk, header, options.p2c)
    }

    private fun checkEncryptionKey(algorithm: String, encryption: String, key: JoseKey, jwk: JWK?, kid: String?) {
        val parsed = JWEAlgorithm.parse(algorithm)
        val type = JoseKey.typeOf(key.secret, jwk)
        val mismatch = JoseProblem(
            KEY_ENCRYPTION_KEY,
            JoseComboFindings.text("error.keyAlgorithmMismatch", algorithm, type.name)
        )
        when {
            parsed in RSA_ALGORITHMS -> if (type != JoseKeyType.RSA) throw mismatch
            parsed in ECDH_ALGORITHMS -> if (type != JoseKeyType.EC && type != JoseKeyType.OKP) throw mismatch
            else -> {
                if (type != JoseKeyType.OCT) throw mismatch
                val expected = when {
                    parsed in AES_KEY_WRAP_ALGORITHMS -> AES_KEY_BYTES[algorithm]
                    parsed == JWEAlgorithm.DIR -> CEK_BYTES[encryption]
                    else -> null
                }
                val actual = key.secretBytes(kid, expected).size
                if (expected != null && expected != actual) {
                    throw JoseProblem(
                        KEY_ENCRYPTION_KEY,
                        JoseComboFindings.text("error.keyLength", algorithm, expected, actual) +
                            keys.formatHint(key) { it == expected }
                    )
                }
            }
        }
    }

    private fun parseWrapKey(optionKey: String, text: String, format: SecretFormat): JoseKey? =
        try {
            keys.parse(text, format)
        } catch (failure: JoseStageFailure) {
            throw JoseProblem(optionKey, failure.causeText)
        }

    private fun selectJwk(key: JoseKey, kid: String?, optionKey: String): JWK? =
        if (key.secret != null) {
            null
        } else {
            try {
                key.select(kid)
            } catch (failure: JoseStageFailure) {
                throw JoseProblem(optionKey, failure.causeText)
            }
        }

    private fun customHeaders(json: String, optionKey: String, reserved: Set<String>): Map<String, Any?> {
        if (json.isBlank()) return emptyMap()
        val map = try {
            JSONObjectUtils.parse(json)
        } catch (failure: ParseException) {
            throw JoseProblem(optionKey, JoseComboFindings.text("error.headersJson"))
        }
        reserved.firstOrNull { it in map }?.let {
            throw JoseProblem(optionKey, JoseComboFindings.text("error.reservedHeader", it))
        }
        return map
    }

    private fun withStandardClaims(json: String, lifetimeSeconds: Long): String {
        val claims = LinkedHashMap<String, Any?>(JSONObjectUtils.parse(json))
        val now = clock.instant().epochSecond
        claims[CLAIM_IAT] = now
        claims[CLAIM_EXP] = now + lifetimeSeconds
        claims["jti"] = UUID.randomUUID().toString()
        return JSONObjectUtils.toJSONString(claims)
    }

    private class Produced(val token: String, val header: String)

    private fun sign(plan: SigningPlan, claimsJson: String): Produced {
        try {
            val header = JWSHeader.parse(plan.header)
            val kid = plan.header["kid"] as? String
            val signer = when (JwsService.familyOf(plan.algorithm)) {
                JwsFamily.HMAC -> MACSigner(plan.key.hmacCandidates(kid, HMAC_MINIMUM_BYTES[plan.algorithm] ?: 0).first())
                JwsFamily.RSA -> RSASSASigner(plan.jwk as RSAKey)
                JwsFamily.EC -> ECDSASigner(plan.jwk as ECKey)
                JwsFamily.EDWARDS -> Ed25519Signer(plan.jwk as OctetKeyPair)
            }
            val jws = JWSObject(header, Payload(claimsJson))
            jws.sign(signer)
            return Produced(jws.serialize(), pretty(JSONObjectUtils.toJSONString(jws.header.toJSONObject())))
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_SIGNING,
                failure.message ?: failure.javaClass.simpleName,
                cause = failure
            )
        }
    }

    private fun encrypt(plan: EncryptionPlan, payload: String): Produced {
        try {
            val header = JWEHeader.parse(plan.header)
            val jwe = JWEObject(header, Payload(payload))
            jwe.encrypt(encrypterFor(plan))
            return Produced(jwe.serialize(), pretty(JSONObjectUtils.toJSONString(jwe.header.toJSONObject())))
        } catch (failure: Exception) {
            throw JoseStageFailure(
                JoseComboFindings.STAGE_ENCRYPTION,
                failure.message ?: failure.javaClass.simpleName,
                cause = failure
            )
        }
    }

    private fun encrypterFor(plan: EncryptionPlan): JWEEncrypter {
        val parsed = JWEAlgorithm.parse(plan.algorithm)
        val kid = plan.header["kid"] as? String
        return when {
            parsed in RSA_ALGORITHMS -> RSAEncrypter(plan.jwk as RSAKey)
            parsed in AES_KEY_WRAP_ALGORITHMS ->
                AESEncrypter(sizedSecret(plan.algorithm, plan.encryption, plan.key, kid, JoseComboFindings.STAGE_ENCRYPTION))
            parsed == JWEAlgorithm.DIR ->
                DirectEncrypter(SecretKeySpec(sizedSecret(plan.algorithm, plan.encryption, plan.key, kid, JoseComboFindings.STAGE_ENCRYPTION), AES))
            parsed in PBES2_ALGORITHMS -> PasswordBasedEncrypter(plan.key.passwordBytes(kid), PBES2_SALT_BYTES, plan.p2c)
            else -> when (val jwk = plan.jwk) {
                is ECKey -> ECDHEncrypter(jwk)
                is OctetKeyPair -> X25519Encrypter(jwk)
                else -> throw IllegalArgumentException(JoseComboFindings.text("error.keyAlgorithmMismatch", plan.algorithm, "-"))
            }
        }
    }

    private fun pretty(json: String): String =
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(json))
        } catch (_: JacksonException) {
            json
        }

    companion object {
        const val DEFAULT_CLOCK_SKEW = 60
        const val MAX_CLOCK_SKEW = 600
        const val DEFAULT_P2C = 10_000
        const val DEFAULT_LIFETIME_SECONDS = 3600L
        const val DEFAULT_MAX_INFLATED_BYTES = 10 * 1024 * 1024

        const val KEY_DECRYPTION = "decryptionKey"
        const val KEY_VERIFICATION = "verificationKey"
        const val KEY_SIGNING = "signingKey"
        const val KEY_ENCRYPTION_KEY = "encryptionKey"
        const val KEY_SIGN_ALGORITHM = "signAlgorithm"
        const val KEY_MANAGEMENT = "keyManagement"
        const val KEY_ENCRYPTION = "contentEncryption"
        const val KEY_JWS_HEADERS = "jwsHeaders"
        const val KEY_JWE_HEADERS = "jweHeaders"
        const val KEY_P2C = "p2c"

        const val TOKEN_UNKNOWN = "UNKNOWN"
        const val TOKEN_JWS = "JWS"
        const val TOKEN_JWE = "JWE"
        const val TOKEN_JWE_JSON = "JWE_JSON"

        const val SEG_JWE_HEADER = "jweHeaderSegment"
        const val SEG_JWE_KEY = "jweEncryptedKeySegment"
        const val SEG_JWE_IV = "jweIvSegment"
        const val SEG_JWE_CIPHERTEXT = "jweCiphertextSegment"
        const val SEG_JWE_TAG = "jweTagSegment"
        const val SEG_JWS_HEADER = "jwsHeaderSegment"
        const val SEG_JWS_PAYLOAD = "jwsPayloadSegment"
        const val SEG_JWS_SIGNATURE = "jwsSignatureSegment"

        val SIGN_ALGORITHMS: List<String> = listOf(
            "HS256", "HS384", "HS512",
            "RS256", "RS384", "RS512",
            "PS256", "PS384", "PS512",
            "ES256", "ES384", "ES512",
            "EdDSA"
        )

        private const val RSA1_5 = "RSA1_5"
        private const val ALG_NONE = "none"
        private const val CTY_JWT = "JWT"
        private const val ZIP = "zip"
        private const val ZIP_DEFLATE = "DEF"
        private const val AES = "AES"
        private const val PBES2_PREFIX = "PBES2"
        private const val ECDH_PREFIX = "ECDH-ES"
        private const val CLAIM_EXP = "exp"
        private const val CLAIM_IAT = "iat"
        private const val JWS_SEGMENTS = 3
        private const val JWE_SEGMENTS = 5
        private const val INFLATE_BUFFER = 8192
        private const val PBES2_SALT_BYTES = 16

        private val TIME_CLAIMS = listOf("exp", "nbf", "iat")
        private val BASE64URL = Regex("[A-Za-z0-9_-]*")
        private val BEARER = Regex("^bearer", RegexOption.IGNORE_CASE)
        private val NESTED_JWS = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*")
        private val JWS_RESERVED = setOf("alg", "b64", "crit")
        private val JWE_RESERVED = setOf("alg", "enc", "zip", "p2c", "p2s", "epk", "apu", "apv", "crit")

        private val HMAC_MINIMUM_BYTES = mapOf("HS256" to 32, "HS384" to 48, "HS512" to 64)
        private val AES_KEY_BYTES = mapOf(
            "A128KW" to 16, "A192KW" to 24, "A256KW" to 32,
            "A128GCMKW" to 16, "A192GCMKW" to 24, "A256GCMKW" to 32
        )
        private val CEK_BYTES = mapOf(
            "A128GCM" to 16, "A192GCM" to 24, "A256GCM" to 32,
            "A128CBC-HS256" to 32, "A192CBC-HS384" to 48, "A256CBC-HS512" to 64
        )

        private val RSA_ALGORITHMS = setOf(
            JWEAlgorithm.RSA1_5, JWEAlgorithm.RSA_OAEP, JWEAlgorithm.RSA_OAEP_256,
            JWEAlgorithm.RSA_OAEP_384, JWEAlgorithm.RSA_OAEP_512
        )
        private val AES_KEY_WRAP_ALGORITHMS = setOf(
            JWEAlgorithm.A128KW, JWEAlgorithm.A192KW, JWEAlgorithm.A256KW,
            JWEAlgorithm.A128GCMKW, JWEAlgorithm.A192GCMKW, JWEAlgorithm.A256GCMKW
        )
        private val PBES2_ALGORITHMS = setOf(
            JWEAlgorithm.PBES2_HS256_A128KW, JWEAlgorithm.PBES2_HS384_A192KW, JWEAlgorithm.PBES2_HS512_A256KW
        )
        private val ECDH_ALGORITHMS = setOf(
            JWEAlgorithm.ECDH_ES, JWEAlgorithm.ECDH_ES_A128KW, JWEAlgorithm.ECDH_ES_A192KW, JWEAlgorithm.ECDH_ES_A256KW
        )
    }
}
