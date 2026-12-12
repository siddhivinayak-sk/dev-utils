package com.sk.devutils.util.jose

import com.sk.cryptoutils.crypto.jose.JweService
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.examples.UtilityExamples
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.time.Clock
import java.util.concurrent.CancellationException

class JoseComboUtility(
    clock: Clock = Clock.systemUTC(),
    private val keys: JoseKeyParser = JoseKeyParser(),
    private val codec: JoseComboCodec = JoseComboCodec(clock, keys)
) : Utility {

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = message("name"),
        category = UtilityCategory.CRYPTO,
        summary = message("summary"),
        inputKind = InputKind.TEXT,
        options = buildOptions(),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        sensitiveInput = true,
        inputCaptions = InputCaptions.forUtility(ID),
        keywords = KEYWORDS,
        examples = buildExamples(),
        actionOption = MODE,
        sharedOptions = listOf(
            listOf(DECRYPTION_KEY, ENCRYPTION_KEY),
            listOf(VERIFICATION_KEY, SIGNING_KEY),
            listOf(EXPECTED_ALGORITHM, JoseComboCodec.KEY_SIGN_ALGORITHM)
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        return if (request.options[MODE] == MODE_WRAP) validateWrap(request) else validateUnwrap(request)
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey ?: ID}: ${it.reason}" } }
        request.progress.report(0)
        val result = if (request.options[MODE] == MODE_WRAP) runWrap(request) else runUnwrap(request)
        request.progress.report(COMPLETE)
        return result
    }

    override fun supportsStreaming(): Boolean = false

    private fun validateUnwrap(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val findings = mutableListOf<UtilityFinding>()
        val format = formatOf(options)
        findings += keyFinding(DECRYPTION_KEY, options, format)
        findings += keyFinding(VERIFICATION_KEY, options, format)
        val kind = try {
            codec.detectKind(String(request.input, request.charset), tokenTypeOf(options))
        } catch (failure: JoseStageFailure) {
            findings += UtilityFinding(null, failure.causeText, emptyList(), null)
            return findings
        }
        val needsKey = kind != TokenKind.JWS
        if (needsKey && options[DECRYPTION_KEY].isNullOrBlank()) {
            findings += UtilityFinding(DECRYPTION_KEY, Messages.text("option.invalid.required"), emptyList(), null)
        }
        return findings
    }

    private fun keyFinding(optionKey: String, options: Map<String, String>, format: SecretFormat): List<UtilityFinding> {
        val text = options[optionKey].orEmpty()
        if (text.isBlank()) return emptyList()
        return try {
            keys.parse(text, format)
            emptyList()
        } catch (failure: JoseStageFailure) {
            listOf(UtilityFinding(optionKey, failure.causeText, emptyList(), null))
        }
    }

    private fun validateWrap(request: UtilityRequest): List<UtilityFinding> {
        val options = wrapOptionsOf(request.options)
        val findings = mutableListOf<UtilityFinding>()
        val requireObject = options.output != WrapOutput.JWE || options.addStandardClaims
        codec.bodyProblem(String(request.input, request.charset), requireObject)?.let {
            findings += UtilityFinding(null, it.reason, emptyList(), it.position)
        }
        codec.wrapProblems(options).mapTo(findings) {
            UtilityFinding(it.optionKey, it.message.orEmpty(), emptyList(), null)
        }
        return findings
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        choiceFinding(options, MODE, listOf(MODE_UNWRAP, MODE_WRAP))?.let { findings += it }
        choiceFinding(options, TOKEN_TYPE, TokenType.entries.map { it.name })?.let { findings += it }
        choiceFinding(options, KEY_FORMAT, SecretFormat.entries.map { it.name })?.let { findings += it }
        choiceFinding(options, WRAP_OUTPUT, WrapOutput.entries.map { it.name })?.let { findings += it }
        rangeFinding(options, CLOCK_SKEW, 0, JoseComboCodec.MAX_CLOCK_SKEW)?.let { findings += it }
        rangeFinding(options, LIFETIME, 1, MAX_LIFETIME)?.let { findings += it }
        rangeFinding(options, JoseComboCodec.KEY_P2C, 1, JweService.MAX_PBES2_COUNT)?.let { findings += it }
        val allowed = options[ALLOWED_ALGORITHMS].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (allowed.any { it !in KNOWN_VERIFY_ALGORITHMS }) {
            findings += UtilityFinding(ALLOWED_ALGORITHMS, message("error.allowedAlgorithms"), KNOWN_VERIFY_ALGORITHMS, null)
        }
        return findings
    }

    private fun choiceFinding(options: Map<String, String>, key: String, values: List<String>): UtilityFinding? {
        val value = options[key]?.trim() ?: return null
        if (value in values) return null
        return UtilityFinding(key, Messages.text("option.invalid.choice"), values, null)
    }

    private fun rangeFinding(options: Map<String, String>, key: String, min: Int, max: Int): UtilityFinding? {
        val raw = options[key]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val value = raw.toIntOrNull()
        if (value != null && value in min..max) return null
        return UtilityFinding(key, Messages.text("option.invalid.integer", min, max), emptyList(), null)
    }

    private fun runUnwrap(request: UtilityRequest): UtilityResult {
        val report = codec.unwrap(String(request.input, request.charset), unwrapOptionsOf(request.options))
        checkCancelled(request)
        val details = linkedMapOf<String, String>()
        details["tokenType"] = report.tokenType
        details["nested"] = report.nested.toString()
        report.jweAlgorithm?.let { details["jweAlgorithm"] = it }
        report.jweAlgorithm?.let { details["jweEncryption"] = report.jweEncryption.orEmpty() }
        report.jwsAlgorithm?.let { details["jwsAlgorithm"] = it }
        details["signature"] = message("signature.${report.signature.name}")
        details[Verdict.DETAIL_VERIFIED] = (report.signature == SignatureState.VERIFIED).toString()
        report.failedStage?.let {
            details["failedStage"] = JoseComboFindings.stageLabel(it)
            details["failureCause"] = report.failureCause.orEmpty()
        }
        report.jweHeader?.let { details["jweHeader"] = it }
        report.jwsHeader?.let { details["jwsHeader"] = it }
        if (report.outputAvailable) {
            report.claimsJson?.let { details["claims"] = it }
            report.decryptedJwt?.let { details["decryptedJwt"] = it }
        }
        report.segments.forEach { (key, value) -> details[key] = value }
        report.checks.forEach { details["check.${it.name}"] = checkText(it) }
        return UtilityResult(
            output = report.outputText.toByteArray(request.charset),
            outputSyntax = if (report.claimsJson != null && report.outputAvailable) SyntaxStyle.JSON else SyntaxStyle.NONE,
            details = details,
            warnings = warningsOf(report),
            preview = previewOf(report),
            verdict = verdictOf(report)
        )
    }

    private fun checkText(check: JoseCheck): String =
        message(if (check.passed) "check.passed" else "check.failed", check.reason)

    private fun warningsOf(report: UnwrapReport): List<String> {
        val warnings = report.findings.map { it.message }.toMutableList()
        val cause = report.failureCause
        if (report.failedStage != null && cause != null && cause !in warnings) {
            warnings += message("warning.failedStage", JoseComboFindings.stageLabel(report.failedStage), cause)
        }
        val untrusted = report.signature in UNTRUSTED && report.outputAvailable && report.outputText.isNotEmpty()
        if (untrusted) warnings += message("warning.untrusted")
        return warnings
    }

    private fun previewOf(report: UnwrapReport): PreviewModel {
        val rows = mutableListOf<Pair<String, String>>()
        rows += message("preview.type") to report.tokenType
        report.jweHeader?.let { rows += message("preview.jweHeader") to it }
        report.jwsHeader?.let { rows += message("preview.jwsHeader") to it }
        if (report.outputAvailable) report.claimsJson?.let { rows += message("preview.claims") to it }
        report.checks.forEach { rows += message("preview.check", it.name) to checkText(it) }
        return PreviewModel.KeyValueTable(rows)
    }

    private fun verdictOf(report: UnwrapReport): Verdict? = when (report.valid) {
        true -> Verdict.VALID
        false -> Verdict.invalid(invalidReason(report))
        null -> null
    }

    private fun invalidReason(report: UnwrapReport): String? =
        report.failureCause
            ?: report.checks.firstOrNull { !it.passed }?.reason
            ?: report.findings.firstOrNull { it.severity == FindingSeverity.ERROR }?.message

    private fun runWrap(request: UtilityRequest): UtilityResult {
        val options = wrapOptionsOf(request.options)
        val result = try {
            codec.wrap(String(request.input, request.charset), options)
        } catch (failure: JoseStageFailure) {
            throw IllegalArgumentException(failure.causeText, failure)
        }
        val details = linkedMapOf<String, String>()
        details["output"] = message("wrapOutput.${options.output.name}")
        result.jwt?.let { details["jwt"] = it }
        result.jwtHeader?.let { details["jwtHeader"] = it }
        result.jwtPayload?.let { details["jwtPayload"] = it }
        result.jwe?.let { details["jwe"] = it }
        result.jweHeader?.let { details["jweHeader"] = it }
        val rows = mutableListOf<Pair<String, String>>()
        if (result.jwe != null) result.jwt?.let { rows += message("preview.innerJwt") to it }
        result.jwtHeader?.let { rows += message("preview.jwtHeader") to it }
        result.jwtPayload?.let { rows += message("preview.jwtPayload") to it }
        result.jweHeader?.let { rows += message("preview.jweHeader") to it }
        return UtilityResult(
            output = result.primary.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = result.findings.map { it.message },
            preview = PreviewModel.KeyValueTable(rows)
        )
    }

    private fun unwrapOptionsOf(options: Map<String, String>): UnwrapOptions = UnwrapOptions(
        tokenType = tokenTypeOf(options),
        decryptionKey = options[DECRYPTION_KEY].orEmpty(),
        verificationKey = options[VERIFICATION_KEY].orEmpty(),
        keyFormat = formatOf(options),
        allowedAlgorithms = options[ALLOWED_ALGORITHMS].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
        expectedAlgorithm = options[EXPECTED_ALGORITHM].orEmpty(),
        expectedIssuer = options[EXPECTED_ISSUER].orEmpty(),
        expectedAudience = options[EXPECTED_AUDIENCE].orEmpty(),
        clockSkewSeconds = intOf(options, CLOCK_SKEW, JoseComboCodec.DEFAULT_CLOCK_SKEW)
    )

    private fun wrapOptionsOf(options: Map<String, String>): WrapOptions = WrapOptions(
        output = WrapOutput.entries.firstOrNull { it.name == options[WRAP_OUTPUT]?.trim() } ?: WrapOutput.BOTH,
        signAlgorithm = options[JoseComboCodec.KEY_SIGN_ALGORITHM]?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_SIGN_ALGORITHM,
        signingKey = options[SIGNING_KEY].orEmpty(),
        keyManagement = options[JoseComboCodec.KEY_MANAGEMENT]?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_KEY_MANAGEMENT,
        contentEncryption = options[JoseComboCodec.KEY_ENCRYPTION]?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_ENCRYPTION,
        encryptionKey = options[ENCRYPTION_KEY].orEmpty(),
        keyFormat = formatOf(options),
        addStandardClaims = options[ADD_STANDARD_CLAIMS]?.trim().equals(TRUE, ignoreCase = true),
        lifetimeSeconds = intOf(options, LIFETIME, JoseComboCodec.DEFAULT_LIFETIME_SECONDS.toInt()).toLong(),
        jwsHeaders = options[JoseComboCodec.KEY_JWS_HEADERS].orEmpty(),
        jweHeaders = options[JoseComboCodec.KEY_JWE_HEADERS].orEmpty(),
        apu = options[APU].orEmpty(),
        apv = options[APV].orEmpty(),
        zip = options[ZIP]?.trim().equals(TRUE, ignoreCase = true),
        p2c = intOf(options, JoseComboCodec.KEY_P2C, JoseComboCodec.DEFAULT_P2C),
        includeContentType = options[INCLUDE_CONTENT_TYPE]?.trim().equals(TRUE, ignoreCase = true)
    )

    private fun tokenTypeOf(options: Map<String, String>): TokenType =
        TokenType.entries.firstOrNull { it.name == options[TOKEN_TYPE]?.trim() } ?: TokenType.AUTO

    private fun formatOf(options: Map<String, String>): SecretFormat =
        SecretFormat.entries.firstOrNull { it.name == options[KEY_FORMAT]?.trim() } ?: SecretFormat.AUTO

    private fun intOf(options: Map<String, String>, key: String, default: Int): Int =
        options[key]?.trim()?.toIntOrNull() ?: default

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "jose-combo"
        const val MODE = "mode"
        const val MODE_UNWRAP = "unwrap"
        const val MODE_WRAP = "wrap"
        const val TOKEN_TYPE = "tokenType"
        const val DECRYPTION_KEY = JoseComboCodec.KEY_DECRYPTION
        const val VERIFICATION_KEY = JoseComboCodec.KEY_VERIFICATION
        const val SIGNING_KEY = JoseComboCodec.KEY_SIGNING
        const val ENCRYPTION_KEY = JoseComboCodec.KEY_ENCRYPTION_KEY
        const val KEY_FORMAT = "keyFormat"
        const val ALLOWED_ALGORITHMS = "allowedAlgorithms"
        const val EXPECTED_ALGORITHM = "expectedAlgorithm"
        const val EXPECTED_ISSUER = "expectedIssuer"
        const val EXPECTED_AUDIENCE = "expectedAudience"
        const val CLOCK_SKEW = "clockSkew"
        const val WRAP_OUTPUT = "wrapOutput"
        const val ADD_STANDARD_CLAIMS = "addStandardClaims"
        const val LIFETIME = "lifetimeSeconds"
        const val APU = "apu"
        const val APV = "apv"
        const val ZIP = "zip"
        const val INCLUDE_CONTENT_TYPE = "includeContentType"

        private const val KEY_PREFIX = "utility.$ID"
        private const val TRUE = "true"
        private const val COMPLETE = 100
        private const val KEY_ROWS = 4
        private const val HEADER_ROWS = 3
        private const val MAX_LIFETIME = 31_536_000
        private const val DEFAULT_SIGN_ALGORITHM = "RS256"
        private const val DEFAULT_KEY_MANAGEMENT = "RSA-OAEP-256"
        private const val DEFAULT_ENCRYPTION = "A256GCM"
        private const val EXAMPLE_SECRET = "jose-combo-example-secret-0123456789"
        private const val EXAMPLE_CEK = "0123456789abcdef"
        private const val EXAMPLE_TOKEN =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJodHRwczovL2lzc3Vlci5leGFtcGxlIiwic3ViIjoiMTIzNDU2" +
                "Nzg5MCIsIm5hbWUiOiJFeGFtcGxlIFVzZXIiLCJhZG1pbiI6dHJ1ZX0.6pwuZk-6S-ZyJlEb7t-sT7UDdQOID7qh6OAz1Z3A_Xg"
        private const val EXAMPLE_BODY = "{\"iss\":\"https://issuer.example\",\"sub\":\"1234567890\",\"name\":\"Example User\"}"

        private val UNTRUSTED = setOf(SignatureState.FAILED, SignatureState.UNSIGNED, SignatureState.NOT_VERIFIED)

        private val KNOWN_VERIFY_ALGORITHMS: List<String> = JoseComboCodec.SIGN_ALGORITHMS + "ES256K"

        private val KEYWORDS = listOf(
            "jose", "jwt", "jwe", "jws", "jwk", "token", "unwrap", "wrap", "decrypt", "encrypt", "sign", "verify",
            "nested", "claims", "bearer"
        )

        private val UNWRAP_ONLY: OptionCondition = OptionCondition.Equals(MODE, MODE_UNWRAP)
        private val WRAP_ONLY: OptionCondition = OptionCondition.Equals(MODE, MODE_WRAP)
        private val SIGNING_SHOWN: OptionCondition =
            OptionCondition.All(WRAP_ONLY, OptionCondition.Equals(WRAP_OUTPUT, WrapOutput.BOTH.name, WrapOutput.JWT.name))
        private val ENCRYPTION_SHOWN: OptionCondition =
            OptionCondition.All(WRAP_ONLY, OptionCondition.Equals(WRAP_OUTPUT, WrapOutput.BOTH.name, WrapOutput.JWE.name))
        private val NESTED_SHOWN: OptionCondition =
            OptionCondition.All(WRAP_ONLY, OptionCondition.Equals(WRAP_OUTPUT, WrapOutput.BOTH.name))
        private val ECDH_SHOWN: OptionCondition = OptionCondition.All(
            ENCRYPTION_SHOWN,
            OptionCondition.Equals(
                JoseComboCodec.KEY_MANAGEMENT,
                "ECDH-ES", "ECDH-ES+A128KW", "ECDH-ES+A192KW", "ECDH-ES+A256KW"
            )
        )
        private val PBES2_SHOWN: OptionCondition = OptionCondition.All(
            ENCRYPTION_SHOWN,
            OptionCondition.Equals(
                JoseComboCodec.KEY_MANAGEMENT,
                "PBES2-HS256+A128KW", "PBES2-HS384+A192KW", "PBES2-HS512+A256KW"
            )
        )

        private fun message(suffix: String, vararg args: Any): String = Messages.text("$KEY_PREFIX.$suffix", *args)

        private fun label(key: String): String = message("option.$key")

        private fun secretField(key: String, visibleWhen: OptionCondition): UtilityOption =
            UtilityOption.TextField(
                key, label(key), "", false,
                secret = true, rows = KEY_ROWS, fileLoad = FileLoad.KEY, visibleWhen = visibleWhen
            )

        private fun textField(key: String, visibleWhen: OptionCondition, rows: Int = 1): UtilityOption =
            UtilityOption.TextField(key, label(key), "", false, rows = rows, visibleWhen = visibleWhen)

        private fun buildOptions(): List<UtilityOption> = listOf(
            UtilityOption.Choice(MODE, label(MODE), listOf(MODE_UNWRAP, MODE_WRAP), MODE_UNWRAP),
            UtilityOption.Choice(
                TOKEN_TYPE, label(TOKEN_TYPE), TokenType.entries.map { it.name }, TokenType.AUTO.name, UNWRAP_ONLY
            ),
            secretField(DECRYPTION_KEY, UNWRAP_ONLY),
            secretField(VERIFICATION_KEY, UNWRAP_ONLY),
            UtilityOption.Choice(
                KEY_FORMAT, label(KEY_FORMAT), SecretFormat.entries.map { it.name }, SecretFormat.AUTO.name
            ),
            textField(ALLOWED_ALGORITHMS, UNWRAP_ONLY),
            textField(EXPECTED_ALGORITHM, UNWRAP_ONLY),
            textField(EXPECTED_ISSUER, UNWRAP_ONLY),
            textField(EXPECTED_AUDIENCE, UNWRAP_ONLY),
            UtilityOption.IntRange(
                CLOCK_SKEW, label(CLOCK_SKEW), 0, JoseComboCodec.MAX_CLOCK_SKEW, JoseComboCodec.DEFAULT_CLOCK_SKEW, UNWRAP_ONLY
            ),
            UtilityOption.Choice(
                WRAP_OUTPUT, label(WRAP_OUTPUT), WrapOutput.entries.map { it.name }, WrapOutput.BOTH.name, WRAP_ONLY
            ),
            UtilityOption.Choice(
                JoseComboCodec.KEY_SIGN_ALGORITHM, label(JoseComboCodec.KEY_SIGN_ALGORITHM),
                JoseComboCodec.SIGN_ALGORITHMS, DEFAULT_SIGN_ALGORITHM, SIGNING_SHOWN, rawLabels = true
            ),
            secretField(SIGNING_KEY, SIGNING_SHOWN),
            textField(JoseComboCodec.KEY_JWS_HEADERS, SIGNING_SHOWN, HEADER_ROWS),
            UtilityOption.Choice(
                JoseComboCodec.KEY_MANAGEMENT, label(JoseComboCodec.KEY_MANAGEMENT),
                JweService.KEY_MANAGEMENT, DEFAULT_KEY_MANAGEMENT, ENCRYPTION_SHOWN, rawLabels = true
            ),
            UtilityOption.Choice(
                JoseComboCodec.KEY_ENCRYPTION, label(JoseComboCodec.KEY_ENCRYPTION),
                JweService.CONTENT_ENCRYPTION, DEFAULT_ENCRYPTION, ENCRYPTION_SHOWN, rawLabels = true
            ),
            secretField(ENCRYPTION_KEY, ENCRYPTION_SHOWN),
            textField(JoseComboCodec.KEY_JWE_HEADERS, ENCRYPTION_SHOWN, HEADER_ROWS),
            UtilityOption.Toggle(INCLUDE_CONTENT_TYPE, label(INCLUDE_CONTENT_TYPE), false, NESTED_SHOWN),
            textField(APU, ECDH_SHOWN),
            textField(APV, ECDH_SHOWN),
            UtilityOption.Toggle(ZIP, label(ZIP), false, ENCRYPTION_SHOWN),
            UtilityOption.IntRange(
                JoseComboCodec.KEY_P2C, label(JoseComboCodec.KEY_P2C), 1, JweService.MAX_PBES2_COUNT,
                JoseComboCodec.DEFAULT_P2C, PBES2_SHOWN
            ),
            UtilityOption.Toggle(ADD_STANDARD_CLAIMS, label(ADD_STANDARD_CLAIMS), false, WRAP_ONLY),
            UtilityOption.IntRange(
                LIFETIME, label(LIFETIME), 1, MAX_LIFETIME, JoseComboCodec.DEFAULT_LIFETIME_SECONDS.toInt(),
                OptionCondition.All(WRAP_ONLY, OptionCondition.IsTrue(ADD_STANDARD_CLAIMS))
            )
        )

        private fun example(
            id: String,
            input: String,
            options: Map<String, String>
        ): UtilityExample = UtilityExample(id, UtilityExamples.titleKey(ID, id), input, null, options)

        private fun buildExamples(): List<UtilityExample> = listOf(
            example(
                "unwrap-signed",
                EXAMPLE_TOKEN,
                mapOf(MODE to MODE_UNWRAP, VERIFICATION_KEY to EXAMPLE_SECRET, KEY_FORMAT to SecretFormat.AUTO.name)
            ),
            example(
                "wrap-signed",
                EXAMPLE_BODY,
                mapOf(
                    MODE to MODE_WRAP,
                    WRAP_OUTPUT to WrapOutput.JWT.name,
                    JoseComboCodec.KEY_SIGN_ALGORITHM to "HS256",
                    SIGNING_KEY to EXAMPLE_SECRET,
                    ADD_STANDARD_CLAIMS to TRUE,
                    KEY_FORMAT to SecretFormat.AUTO.name
                )
            ),
            example(
                "wrap-nested",
                EXAMPLE_BODY,
                mapOf(
                    MODE to MODE_WRAP,
                    WRAP_OUTPUT to WrapOutput.BOTH.name,
                    JoseComboCodec.KEY_SIGN_ALGORITHM to "HS256",
                    SIGNING_KEY to EXAMPLE_SECRET,
                    JoseComboCodec.KEY_MANAGEMENT to "dir",
                    JoseComboCodec.KEY_ENCRYPTION to "A128GCM",
                    ENCRYPTION_KEY to EXAMPLE_CEK,
                    KEY_FORMAT to SecretFormat.AUTO.name
                )
            )
        )
    }
}
