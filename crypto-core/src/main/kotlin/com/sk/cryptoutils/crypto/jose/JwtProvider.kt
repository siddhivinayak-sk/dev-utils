package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.util.JSONObjectUtils
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.nio.charset.StandardCharsets

class JwtProvider(private val service: JwtService = JwtService()) : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.JWT

    override fun algorithms(): List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = JWT,
            displayName = "JSON Web Token",
            category = OperationCategory.JWT,
            standardReference = "RFC 7519",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement(KeyKind.NONE, keyRequired = true, optionalWhenReverse = true),
            parameterSchema = schema(),
            supportsDirection = true
        )
    )

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        if (request.algorithmId != JWT) {
            findings.add(ValidationFinding("algorithmId", "Unknown JWT operation '${request.algorithmId}'"))
            return findings
        }
        val mode = effectiveMode(request)
        if (mode == null) {
            findings.add(ValidationFinding(MODE, "A supported token mode is required", MODES))
            return findings
        }
        validateKey(mode, request, findings)
        if (request.direction != OperationDirection.REVERSE || !detectFromHeader(request)) {
            validateSignAlgorithm(mode, request, findings)
            validateEncryptionAlgorithms(mode, request, findings)
        }
        validateClockSkew(request, findings)
        validateCustomClaims(request, findings)
        validateBody(request, findings)
        if (request.direction == OperationDirection.REVERSE && request.input.isEmpty()) {
            findings.add(ValidationFinding("input", "A serialized JWT is required to validate"))
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(ByteArray(0), Outcome.FAILED, findings.associate { it.field to it.reason })
        }
        return try {
            if (request.direction == OperationDirection.FORWARD) create(request) else validateToken(request)
        } catch (error: JweAlgMismatch) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf(
                    "headerAlg" to error.headerAlg,
                    "expectedAlg" to error.expectedAlg,
                    "error" to (error.message ?: "JWE header mismatch")
                )
            )
        } catch (error: JwePbes2TooHigh) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("pbes2Count" to error.count.toString(), "error" to (error.message ?: "PBES2 count too high"))
            )
        } catch (error: JweIntegrityFailure) {
            OperationResult(
                ByteArray(0),
                Outcome.INTEGRITY_FAILURE,
                mapOf("error" to (error.message ?: "Integrity check failed"))
            )
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun create(request: OperationRequest): OperationResult {
        val mode = modeOf(request)!!
        val createRequest = JwtCreateRequest(
            mode = mode,
            claims = claimsOf(request),
            signAlgorithm = request.parameters.choiceValue(SIGN_ALG),
            keyManagement = request.parameters.choiceValue(ALG),
            contentEncryption = request.parameters.choiceValue(ENC),
            keyId = request.parameters.textValue(KID)?.takeIf { it.isNotBlank() },
            includeNestedContentType = request.parameters.boolValue(INCLUDE_NESTED_CONTENT_TYPE) ?: false
        )
        val token = service.create(createRequest, request.keyMaterial, request.keyMaterial)
        val details = buildMap {
            put("mode", mode.name)
            when (mode) {
                JwtMode.SIGNED -> put("algorithm", createRequest.signAlgorithm ?: "-")
                JwtMode.ENCRYPTED -> put("algorithm", "${createRequest.keyManagement}/${createRequest.contentEncryption}")
                JwtMode.NESTED -> put(
                    "algorithm",
                    "${createRequest.signAlgorithm} then ${createRequest.keyManagement}/${createRequest.contentEncryption}"
                )
                JwtMode.UNSECURED -> put("algorithm", "none")
            }
        }
        val warnings = buildList {
            if (mode == JwtMode.UNSECURED) add(UNSECURED_WARNING)
            if (mode == JwtMode.NESTED && !createRequest.includeNestedContentType) add(NESTED_CONTENT_TYPE_WARNING)
        }
        return OperationResult(token.toByteArray(StandardCharsets.UTF_8), Outcome.SUCCEEDED, details, warnings)
    }

    private fun validateToken(request: OperationRequest): OperationResult {
        val requested = modeOf(request)!!
        val validateRequest = JwtValidateRequest(
            mode = requested,
            token = String(request.input, StandardCharsets.UTF_8),
            signAlgorithm = request.parameters.choiceValue(SIGN_ALG),
            keyManagement = request.parameters.choiceValue(ALG),
            contentEncryption = request.parameters.choiceValue(ENC),
            expectedIssuer = request.parameters.textValue(EXPECTED_ISS)?.takeIf { it.isNotBlank() },
            expectedAudience = request.parameters.textValue(EXPECTED_AUD)?.takeIf { it.isNotBlank() },
            clockSkewSeconds = request.parameters.integerValue(CLOCK_SKEW) ?: 0,
            detectFromHeader = detectFromHeader(request)
        )
        val result = service.validate(validateRequest, request.keyMaterial, request.keyMaterial)
        val mode = result.mode ?: requested
        val details = buildMap {
            put("mode", mode.name)
            put("valid", result.valid.toString())
            put("header", result.headerJson)
            put("claims", result.claimsJson)
            result.checks.forEach { put("check.${it.name}", "${if (it.passed) "Passed" else "Failed"}: ${it.reason}") }
        }
        val signatureFailed = result.checks.any { it.name == JwtService.CHECK_SIGNATURE && !it.passed }
        val outcome = when {
            result.valid -> Outcome.SUCCEEDED
            signatureFailed -> Outcome.INTEGRITY_FAILURE
            else -> Outcome.FAILED
        }
        val warnings = buildList {
            if (mode == JwtMode.UNSECURED) add(UNSECURED_WARNING)
            if (!result.signatureVerified) add(NOT_VERIFIED_WARNING)
        }
        return OperationResult(result.claimsJson.toByteArray(StandardCharsets.UTF_8), outcome, details, warnings)
    }

    private fun detectFromHeader(request: OperationRequest): Boolean =
        request.parameters.boolValue(DETECT_FROM_HEADER) ?: false

    private fun effectiveMode(request: OperationRequest): JwtMode? {
        val requested = modeOf(request) ?: return null
        if (request.direction != OperationDirection.REVERSE || !detectFromHeader(request) || request.input.isEmpty()) {
            return requested
        }
        return runCatching { service.detectMode(String(request.input, StandardCharsets.UTF_8)) }.getOrDefault(requested)
    }

    private fun claimsOf(request: OperationRequest): JwtClaims = JwtClaims(
        issuer = request.parameters.textValue(ISS)?.takeIf { it.isNotBlank() },
        subject = request.parameters.textValue(SUB)?.takeIf { it.isNotBlank() },
        audience = audienceOf(request),
        expiration = timeSpecOf(request, EXP_MODE, EXP_VALUE),
        notBefore = timeSpecOf(request, NBF_MODE, NBF_VALUE),
        issuedAt = timeSpecOf(request, IAT_MODE, IAT_VALUE),
        jwtId = request.parameters.textValue(JTI)?.takeIf { it.isNotBlank() },
        customJson = request.parameters.textValue(CLAIMS)?.takeIf { it.isNotBlank() },
        bodyJson = bodyOf(request)
    )

    private fun bodyOf(request: OperationRequest): String? =
        String(request.input, StandardCharsets.UTF_8).takeIf { it.isNotBlank() }

    private fun validateBody(request: OperationRequest, findings: MutableList<ValidationFinding>) {
        if (request.direction != OperationDirection.FORWARD) return
        val text = bodyOf(request) ?: return
        runCatching { JSONObjectUtils.parse(text) }
            .onFailure { findings.add(ValidationFinding("input", "The input must be a JSON object of claims, for example {\"sub\":\"123\"}")) }
    }

    private fun audienceOf(request: OperationRequest): List<String> =
        request.parameters.textValue(AUD)
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

    private fun timeSpecOf(request: OperationRequest, modeParam: String, valueParam: String): JwtTimeSpec? {
        val mode = request.parameters.choiceValue(modeParam) ?: TIME_NONE
        if (mode == TIME_NONE) return null
        val value = request.parameters.integerValue(valueParam) ?: return null
        val timeMode = runCatching { JwtTimeMode.valueOf(mode) }.getOrNull() ?: return null
        return JwtTimeSpec(timeMode, value)
    }

    private fun modeOf(request: OperationRequest): JwtMode? {
        val value = request.parameters.choiceValue(MODE) ?: JwtMode.SIGNED.name
        return runCatching { JwtMode.valueOf(value) }.getOrNull()
    }

    private fun validateKey(mode: JwtMode, request: OperationRequest, findings: MutableList<ValidationFinding>) {
        if (mode == JwtMode.UNSECURED || request.keyMaterial != null) return
        if (request.direction == OperationDirection.REVERSE && mode == JwtMode.SIGNED) return
        val action = if (request.direction == OperationDirection.REVERSE) "decrypt" else "create"
        findings.add(ValidationFinding("keyMaterial", "A key is required to $action ${mode.name} tokens"))
    }

    private fun validateSignAlgorithm(
        mode: JwtMode,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (mode != JwtMode.SIGNED && mode != JwtMode.NESTED) return
        val algorithm = request.parameters.choiceValue(SIGN_ALG)
        if (algorithm == null || algorithm !in JwtService.SIGN_ALGORITHMS) {
            findings.add(ValidationFinding(SIGN_ALG, "A supported sign algorithm is required", JwtService.SIGN_ALGORITHMS))
        }
    }

    private fun validateEncryptionAlgorithms(
        mode: JwtMode,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (mode != JwtMode.ENCRYPTED && mode != JwtMode.NESTED) return
        val alg = request.parameters.choiceValue(ALG)
        if (alg == null || alg !in JweService.KEY_MANAGEMENT) {
            findings.add(ValidationFinding(ALG, "A supported key management algorithm is required", JweService.KEY_MANAGEMENT))
        }
        val enc = request.parameters.choiceValue(ENC)
        if (enc == null || enc !in JweService.CONTENT_ENCRYPTION) {
            findings.add(ValidationFinding(ENC, "A supported content encryption algorithm is required", JweService.CONTENT_ENCRYPTION))
        }
    }

    private fun validateClockSkew(request: OperationRequest, findings: MutableList<ValidationFinding>) {
        val skew = request.parameters.integerValue(CLOCK_SKEW) ?: return
        if (skew < 0 || skew > MAX_CLOCK_SKEW) {
            findings.add(ValidationFinding(CLOCK_SKEW, "Clock skew must be between 0 and $MAX_CLOCK_SKEW seconds"))
        }
    }

    private fun validateCustomClaims(request: OperationRequest, findings: MutableList<ValidationFinding>) {
        val text = request.parameters.textValue(CLAIMS)?.takeIf { it.isNotBlank() } ?: return
        runCatching { JSONObjectUtils.parse(text) }
            .onFailure { findings.add(ValidationFinding(CLAIMS, "Custom claims must be valid JSON")) }
    }

    private fun schema(): ParameterSchema = ParameterSchema(
        listOf(
            ParameterDefinition(
                MODE,
                "Token mode",
                ParameterKind.CHOICE,
                required = true,
                defaultValue = ParameterValue.Choice(JwtMode.SIGNED.name),
                choices = MODES
            ),
            ParameterDefinition(
                SIGN_ALG,
                "Sign algorithm",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice("RS256"),
                choices = JwtService.SIGN_ALGORITHMS
            ),
            ParameterDefinition(
                ALG,
                "Key management (alg)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice("RSA-OAEP-256"),
                choices = JweService.KEY_MANAGEMENT
            ),
            ParameterDefinition(
                ENC,
                "Content encryption (enc)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice("A256GCM"),
                choices = JweService.CONTENT_ENCRYPTION
            ),
            ParameterDefinition(KID, "Key id (kid)", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                INCLUDE_NESTED_CONTENT_TYPE,
                "Include nested content type (cty=JWT)",
                ParameterKind.BOOLEAN,
                required = false,
                defaultValue = ParameterValue.Bool(false),
                direction = OperationDirection.FORWARD
            ),
            ParameterDefinition(ISS, "Issuer (iss)", ParameterKind.TEXT, required = false),
            ParameterDefinition(SUB, "Subject (sub)", ParameterKind.TEXT, required = false),
            ParameterDefinition(AUD, "Audience (aud, comma-separated)", ParameterKind.TEXT, required = false),
            ParameterDefinition(JTI, "JWT id (jti)", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                EXP_MODE,
                "Expiry mode (exp)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(TIME_NONE),
                choices = TIME_MODES
            ),
            ParameterDefinition(EXP_VALUE, "Expiry value", ParameterKind.INTEGER, required = false),
            ParameterDefinition(
                NBF_MODE,
                "Not-before mode (nbf)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(TIME_NONE),
                choices = TIME_MODES
            ),
            ParameterDefinition(NBF_VALUE, "Not-before value", ParameterKind.INTEGER, required = false),
            ParameterDefinition(
                IAT_MODE,
                "Issued-at mode (iat)",
                ParameterKind.CHOICE,
                required = false,
                defaultValue = ParameterValue.Choice(TIME_NONE),
                choices = TIME_MODES
            ),
            ParameterDefinition(IAT_VALUE, "Issued-at value", ParameterKind.INTEGER, required = false),
            ParameterDefinition(CLAIMS, "Custom claims (JSON)", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                DETECT_FROM_HEADER,
                "Use mode and algorithms from the token header",
                ParameterKind.BOOLEAN,
                required = false,
                defaultValue = ParameterValue.Bool(false),
                direction = OperationDirection.REVERSE
            ),
            ParameterDefinition(EXPECTED_ISS, "Expected issuer", ParameterKind.TEXT, required = false),
            ParameterDefinition(EXPECTED_AUD, "Expected audience", ParameterKind.TEXT, required = false),
            ParameterDefinition(
                CLOCK_SKEW,
                "Clock skew (seconds)",
                ParameterKind.INTEGER,
                required = false,
                defaultValue = ParameterValue.Integer(0),
                minimum = 0,
                maximum = MAX_CLOCK_SKEW
            )
        )
    )

    companion object {
        const val JWT = "jwt"

        private const val MODE = "mode"
        private const val SIGN_ALG = "signAlgorithm"
        private const val ALG = "alg"
        private const val ENC = "enc"
        private const val KID = "kid"
        private const val ISS = "iss"
        private const val SUB = "sub"
        private const val AUD = "aud"
        private const val JTI = "jti"
        private const val EXP_MODE = "expMode"
        private const val EXP_VALUE = "expValue"
        private const val NBF_MODE = "nbfMode"
        private const val NBF_VALUE = "nbfValue"
        private const val IAT_MODE = "iatMode"
        private const val IAT_VALUE = "iatValue"
        private const val CLAIMS = "claims"
        private const val EXPECTED_ISS = "expectedIssuer"
        private const val EXPECTED_AUD = "expectedAudience"
        private const val CLOCK_SKEW = "clockSkew"
        const val DETECT_FROM_HEADER = "detectFromHeader"
        const val INCLUDE_NESTED_CONTENT_TYPE = "includeNestedContentType"
        private const val TIME_NONE = "NONE"
        private const val MAX_CLOCK_SKEW = 600L
        private const val UNSECURED_WARNING =
            "Unsecured JWT (alg=none) is for authorised testing only and offers no integrity protection"
        private const val NOT_VERIFIED_WARNING =
            "The signature was not verified because no key was provided. Do not trust the decoded claims."
        private const val NESTED_CONTENT_TYPE_WARNING =
            "Nested JWTs require cty=JWT for RFC 7519 interoperability. Without it, select NESTED explicitly when validating."

        private val MODES = JwtMode.entries.map { it.name }
        private val TIME_MODES = listOf(TIME_NONE) + JwtTimeMode.entries.map { it.name }
    }
}
