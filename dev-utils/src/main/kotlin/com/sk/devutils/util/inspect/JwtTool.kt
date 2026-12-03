package com.sk.devutils.util.inspect

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.jose.JoseDecodeResult
import com.sk.cryptoutils.crypto.jose.JoseDecoder
import com.sk.cryptoutils.crypto.jose.JwsProvider
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.crypto.CryptoIntegrityFailure
import com.sk.devutils.util.crypto.CryptoOperationFailure
import com.sk.devutils.util.crypto.CryptoOperationUtility
import com.sk.devutils.util.crypto.CryptoOptionKeys
import com.sk.devutils.util.crypto.CryptoResultMapper
import com.sk.devutils.util.crypto.CryptoTextEncoding
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.crypto.KeyFieldContext
import com.sk.devutils.util.crypto.KeyFieldSource
import com.sk.devutils.util.crypto.KeyHalf
import com.sk.devutils.util.crypto.KeyTypeFilter
import com.sk.devutils.util.spi.FileLoad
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
import com.sk.devutils.util.spi.Verdict
import java.math.RoundingMode
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs
import tools.jackson.core.JacksonException
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.core.util.Separators
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class JwtTool(
    registry: OperationRegistry,
    engine: ExecutionEngine,
    private val clock: Clock = Clock.systemUTC(),
    keyLoader: () -> KeyLoader = { KeyLoader() },
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val jtiSource: () -> UUID = UUID::randomUUID
) : Utility, KeyFieldSource {

    data class TimeHelpers(
        val issuedAtNow: Boolean = DEFAULT_ISSUED_AT_NOW,
        val expiresIn: Int = DEFAULT_EXPIRES_IN,
        val notBeforeOffset: Int = DEFAULT_NOT_BEFORE_OFFSET,
        val generateJti: Boolean = DEFAULT_GENERATE_JTI
    )

    private class JwtSettings(
        val mode: String,
        val key: String,
        val keyFormat: String,
        val keyPassword: String,
        val expectedAlgorithm: String,
        val algorithm: String,
        val kid: String,
        val typ: String,
        val helpers: TimeHelpers
    )

    private class JwtDecoded(
        val header: JsonNode,
        val payload: JsonNode,
        val signature: String,
        val signatureHex: String,
        val signatureBytes: Int,
        val algorithm: String
    )

    private class JwtClaimView(
        val rows: List<Pair<String, String>>,
        val warnings: List<String>,
        val expired: Boolean,
        val notYetValid: Boolean,
        val timeProblems: List<String>
    )

    private val jws = CryptoOperationUtility(
        CryptoUtilityCatalog.specFor(OperationCategory.JWS),
        registry,
        engine,
        keyLoader
    )

    private val decoder = JoseDecoder()

    val algorithms: List<String> = jws.algorithms.map { it.id }

    val defaultAlgorithm: String = DEFAULT_ALGORITHM.takeIf { it in algorithms } ?: algorithms.first()

    val secretAlgorithms: Set<String> =
        jws.algorithms.filter { it.keyRequirement.keyKind == KeyKind.SYMMETRIC }.mapTo(LinkedHashSet()) { it.id }

    val asymmetricAlgorithms: Set<String> = algorithms.filterNotTo(LinkedHashSet()) { it in secretAlgorithms }

    private val minimumKeyBits: Map<String, Int> =
        jws.algorithms.associate { it.id to (it.keyRequirement.minimumBitLength ?: 0) }

    private val buildMode = OptionCondition.Equals(OPTION_MODE, MODE_BUILD)

    private val keyedModes = OptionCondition.Equals(OPTION_MODE, MODE_VERIFY, MODE_BUILD)

    private val passwordCapable = OptionCondition.Any(
        OptionCondition.All(buildMode, OptionCondition.Equals(OPTION_ALGORITHM, asymmetricAlgorithms)),
        OptionCondition.All(
            OptionCondition.Equals(OPTION_MODE, MODE_VERIFY),
            OptionCondition.Not(OptionCondition.Equals(OPTION_EXPECTED_ALGORITHM, secretAlgorithms))
        )
    )

    private val mapper: JsonMapper = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
        .build()

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.jwt.name"),
        category = UtilityCategory.INSPECTION,
        summary = Messages.text("utility.jwt.summary"),
        inputKind = InputKind.TEXT,
        actionOption = OPTION_MODE,
        sharedOptions = listOf(listOf(OPTION_ALGORITHM, OPTION_EXPECTED_ALGORITHM)),
        options = listOf(
            UtilityOption.Choice(OPTION_MODE, label(OPTION_MODE), MODES, MODE_DECODE),
            UtilityOption.Choice(
                OPTION_ALGORITHM,
                label(OPTION_ALGORITHM),
                algorithms,
                defaultAlgorithm,
                visibleWhen = buildMode,
                rawLabels = true
            ),
            UtilityOption.Choice(
                OPTION_EXPECTED_ALGORITHM,
                label(OPTION_EXPECTED_ALGORITHM),
                listOf(ALGORITHM_HEADER) + algorithms,
                ALGORITHM_HEADER,
                visibleWhen = OptionCondition.Equals(OPTION_MODE, MODE_VERIFY),
                rawLabels = true
            ),
            UtilityOption.TextField(
                OPTION_KEY,
                label(OPTION_KEY),
                "",
                false,
                secret = true,
                rows = KEY_ROWS,
                fileLoad = FileLoad.KEY,
                visibleWhen = keyedModes
            ),
            UtilityOption.Choice(
                OPTION_KEY_FORMAT,
                label(OPTION_KEY_FORMAT),
                KEY_FORMATS,
                CryptoTextEncoding.AUTO.name,
                visibleWhen = keyedModes,
                valueLabelPrefix = ENCODING_LABEL_PREFIX
            ),
            UtilityOption.TextField(
                OPTION_KEY_PASSWORD,
                label(OPTION_KEY_PASSWORD),
                "",
                false,
                secret = true,
                visibleWhen = passwordCapable
            ),
            UtilityOption.TextField(OPTION_KID, label(OPTION_KID), "", false, visibleWhen = buildMode),
            UtilityOption.TextField(OPTION_TYP, label(OPTION_TYP), DEFAULT_TYP, false, visibleWhen = buildMode),
            UtilityOption.Toggle(OPTION_ISSUED_AT_NOW, label(OPTION_ISSUED_AT_NOW), DEFAULT_ISSUED_AT_NOW, buildMode),
            UtilityOption.IntRange(
                OPTION_EXPIRES_IN,
                label(OPTION_EXPIRES_IN),
                0,
                MAX_EXPIRES_IN,
                DEFAULT_EXPIRES_IN,
                buildMode
            ),
            UtilityOption.IntRange(
                OPTION_NOT_BEFORE_OFFSET,
                label(OPTION_NOT_BEFORE_OFFSET),
                -MAX_NOT_BEFORE_OFFSET,
                MAX_NOT_BEFORE_OFFSET,
                DEFAULT_NOT_BEFORE_OFFSET,
                buildMode
            ),
            UtilityOption.Toggle(OPTION_GENERATE_JTI, label(OPTION_GENERATE_JTI), DEFAULT_GENERATE_JTI, buildMode)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        autoRunDefault = true,
        autoRunWhen = OptionCondition.Equals(OPTION_MODE, MODE_DECODE)
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = optionFindings(request.options)
        if (findings.isNotEmpty()) return findings
        val settings = settingsOf(request.options)
        val text = String(request.input, request.charset)
        return try {
            when (settings.mode) {
                MODE_BUILD -> buildFindings(request, settings, text)
                MODE_VERIFY -> verifyFindings(request, settings, decodeToken(text))
                else -> {
                    decodeToken(text)
                    emptyList()
                }
            }
        } catch (malformed: JwtMalformedException) {
            listOf(UtilityFinding(null, malformed.reason, emptyList(), malformed.position))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = optionFindings(request.options)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        checkCancelled(request.cancellation)
        val settings = settingsOf(request.options)
        val text = String(request.input, request.charset)
        return when (settings.mode) {
            MODE_BUILD -> buildResult(request, settings, text)
            MODE_VERIFY -> verifyResult(request, settings, text)
            else -> decodeResult(request, text)
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun decodeResult(request: UtilityRequest, text: String): UtilityResult {
        val decoded = decodeToken(text)
        checkCancelled(request.cancellation)
        val view = claimView(decoded.payload)
        val warnings = view.warnings.toMutableList()
        if (decoded.algorithm == ALG_NONE) warnings += Messages.text("utility.jwt.warning.unsecured")
        val report = report(decoded, view, Messages.text("utility.jwt.report.notVerified"))
        return UtilityResult(
            output = report.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = detailsOf(MODE_DECODE, decoded, view, VERIFIED_NOT_CHECKED),
            warnings = warnings,
            preview = PreviewModel.KeyValueTable(view.rows)
        )
    }

    private fun verifyResult(request: UtilityRequest, settings: JwtSettings, text: String): UtilityResult {
        val decoded = decodeToken(text)
        checkCancelled(request.cancellation)
        val view = claimView(decoded.payload)
        if (decoded.algorithm == ALG_NONE) {
            return invalidResult(request, decoded, view, emptyMap(), Messages.text("utility.jwt.reason.unsecured"))
        }
        verifyPreconditions(settings, decoded)?.let { throw JwtKeyUnusableException(it.reason, null) }
        val algorithm = verifyAlgorithm(settings, decoded)
        val delegate = delegateRequest(request, settings, verifyInput(text), algorithm, OperationDirection.REVERSE)
        delegateFindings(delegate, OPTION_EXPECTED_ALGORITHM).takeIf { it.isNotEmpty() }?.let { problems ->
            throw JwtKeyUnusableException(problems.joinToString("; ") { it.reason }, null)
        }
        val verified = try {
            jws.run(delegate)
        } catch (mismatch: CryptoIntegrityFailure) {
            return invalidResult(request, decoded, view, mismatch.details, mismatchReason(mismatch.details, decoded))
        } catch (failure: CryptoOperationFailure) {
            throw JwtKeyUnusableException(failure.reason, failure)
        }
        if (verified.verdict?.valid == false) {
            val providerDetails = verified.details - DELEGATE_DETAIL_KEYS
            return invalidResult(request, decoded, view, providerDetails, mismatchReason(providerDetails, decoded))
        }
        val report = report(decoded, view, Messages.text("utility.jwt.report.verified", algorithm))
        val details = detailsOf(MODE_VERIFY, decoded, view, VERIFIED_TRUE)
        val verdict = if (view.timeProblems.isEmpty()) {
            Verdict.VALID
        } else {
            Verdict.invalid(view.timeProblems.joinToString(" "))
        }
        return UtilityResult(
            output = report.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = (view.warnings + verified.warnings).distinct(),
            preview = PreviewModel.KeyValueTable(view.rows),
            verdict = verdict
        )
    }

    private fun invalidResult(
        request: UtilityRequest,
        decoded: JwtDecoded,
        view: JwtClaimView,
        providerDetails: Map<String, String>,
        reason: String
    ): UtilityResult {
        val details = LinkedHashMap(providerDetails)
        details.putAll(detailsOf(MODE_VERIFY, decoded, view, VERIFIED_FALSE))
        details[DETAIL_REASON] = reason
        return UtilityResult(
            output = report(decoded, view, reason).toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = view.warnings,
            preview = PreviewModel.KeyValueTable(view.rows),
            verdict = Verdict.invalid(reason)
        )
    }

    private fun buildResult(request: UtilityRequest, settings: JwtSettings, text: String): UtilityResult {
        val claims = parseClaims(text)
        checkCancelled(request.cancellation)
        if (settings.key.isBlank()) {
            throw JwtKeyUnusableException(Messages.text("utility.jwt.reason.signingKeyRequired"), null)
        }
        val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        val replaced = applyTimeHelpers(claims, settings.helpers, now)
        val delegate = buildDelegate(request, settings, claims)
        delegateFindings(delegate, OPTION_ALGORITHM).takeIf { it.isNotEmpty() }?.let { problems ->
            throw JwtKeyUnusableException(problems.joinToString("; ") { it.reason }, null)
        }
        val signed = try {
            jws.run(delegate)
        } catch (failure: CryptoOperationFailure) {
            throw JwtKeyUnusableException(failure.reason, failure)
        }
        val token = String(signed.output, Charsets.UTF_8).trim()
        val decoded = decodeToken(token)
        val view = claimView(decoded.payload, now)
        val details = detailsOf(MODE_BUILD, decoded, view, VERIFIED_NOT_CHECKED)
        details.putAll(buildDetails(decoded, now))
        return UtilityResult(
            output = token.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = replaced + view.warnings,
            preview = PreviewModel.KeyValueTable(view.rows)
        )
    }

    fun applyTimeHelpers(claims: ObjectNode, helpers: TimeHelpers, now: Instant): List<String> {
        val seconds = now.epochSecond
        val warnings = mutableListOf<String>()
        fun replacing(claim: String, option: String) {
            if (claims.has(claim)) warnings += Messages.text("utility.jwt.warning.replaced", claim, label(option))
        }
        if (helpers.issuedAtNow) {
            replacing(CLAIM_IAT, OPTION_ISSUED_AT_NOW)
            claims.put(CLAIM_IAT, seconds)
        }
        if (helpers.expiresIn > 0) {
            replacing(CLAIM_EXP, OPTION_EXPIRES_IN)
            claims.put(CLAIM_EXP, seconds + helpers.expiresIn)
        }
        if (helpers.notBeforeOffset != 0) {
            replacing(CLAIM_NBF, OPTION_NOT_BEFORE_OFFSET)
            claims.put(CLAIM_NBF, seconds + helpers.notBeforeOffset)
        }
        if (helpers.generateJti) {
            replacing(CLAIM_JTI, OPTION_GENERATE_JTI)
            claims.put(CLAIM_JTI, jtiSource().toString())
        }
        return warnings
    }

    private fun buildDetails(decoded: JwtDecoded, now: Instant): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_HEADER to mapper.writeValueAsString(decoded.header),
            DETAIL_CLAIMS to mapper.writeValueAsString(decoded.payload)
        )
        for ((claim, keys) in TIME_DETAIL_KEYS) {
            val instant = decoded.payload.get(claim)?.let(::instantOf) ?: continue
            val (utc, local) = timeTexts(instant) ?: continue
            details[keys.first] = utc
            details[keys.second] = local
        }
        expiresInText(decoded.payload.get(CLAIM_EXP), now)?.let { details[DETAIL_EXPIRES_IN] = it }
        return details
    }

    private fun timeTexts(instant: Instant): Pair<String, String>? = try {
        val utc = Messages.text("utility.jwt.time.utc", DATE_TIME_FORMAT.format(instant.atOffset(ZoneOffset.UTC)))
        val zoned = instant.atZone(zone)
        val local = Messages.text(
            "utility.jwt.time.local",
            DATE_TIME_FORMAT.format(zoned),
            ZONE_NAME_FORMAT.format(zoned),
            OFFSET_FORMAT.format(zoned)
        )
        utc to local
    } catch (outside: DateTimeException) {
        null
    }

    private fun expiresInText(node: JsonNode?, now: Instant): String? {
        if (node == null) return Messages.text("utility.jwt.expiresIn.none")
        val exp = instantOf(node) ?: return null
        if (now.isBefore(exp)) {
            val remaining = Duration.between(now, exp)
            val seconds = remaining.seconds + if (remaining.nano > 0) 1 else 0
            return Messages.text("utility.jwt.expiresIn.future", durationText(seconds))
        }
        val elapsed = Duration.between(exp, now).seconds
        if (elapsed == 0L) return Messages.text("utility.jwt.expiresIn.now")
        return Messages.text("utility.jwt.expiresIn.past", durationText(elapsed))
    }

    private fun durationText(seconds: Long): String = listOf(
        seconds / SECONDS_PER_DAY to UNIT_DAY,
        seconds % SECONDS_PER_DAY / SECONDS_PER_HOUR to UNIT_HOUR,
        seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE to UNIT_MINUTE,
        seconds % SECONDS_PER_MINUTE to UNIT_SECOND
    ).filter { it.first > 0 }.joinToString(" ") { (count, unit) ->
        Messages.text("utility.jwt.duration.$unit", count.toString())
    }

    private fun verifyFindings(request: UtilityRequest, settings: JwtSettings, decoded: JwtDecoded): List<UtilityFinding> {
        if (decoded.algorithm == ALG_NONE) return emptyList()
        verifyPreconditions(settings, decoded)?.let { return listOf(it) }
        val algorithm = verifyAlgorithm(settings, decoded)
        val input = verifyInput(String(request.input, request.charset))
        val delegate = delegateRequest(request, settings, input, algorithm, OperationDirection.REVERSE)
        return delegateFindings(delegate, OPTION_EXPECTED_ALGORITHM)
    }

    private fun buildFindings(request: UtilityRequest, settings: JwtSettings, text: String): List<UtilityFinding> {
        val claims = parseClaims(text)
        if (settings.key.isBlank()) {
            return listOf(UtilityFinding(OPTION_KEY, Messages.text("utility.jwt.reason.signingKeyRequired"), emptyList(), null))
        }
        return delegateFindings(buildDelegate(request, settings, claims), OPTION_ALGORITHM)
    }

    private fun verifyPreconditions(settings: JwtSettings, decoded: JwtDecoded): UtilityFinding? {
        if (settings.key.isBlank()) {
            return UtilityFinding(OPTION_KEY, Messages.text("utility.jwt.reason.keyRequired"), emptyList(), null)
        }
        val algorithm = verifyAlgorithm(settings, decoded)
        if (algorithm !in algorithms) {
            return UtilityFinding(
                OPTION_EXPECTED_ALGORITHM,
                Messages.text("utility.jwt.reason.algorithm", algorithm),
                algorithms,
                null
            )
        }
        return null
    }

    private fun verifyAlgorithm(settings: JwtSettings, decoded: JwtDecoded): String =
        if (settings.expectedAlgorithm.isEmpty() || settings.expectedAlgorithm == ALGORITHM_HEADER) {
            decoded.algorithm
        } else {
            settings.expectedAlgorithm
        }

    private fun verifyInput(text: String): ByteArray = text.trim().toByteArray(Charsets.UTF_8)

    private fun buildDelegate(request: UtilityRequest, settings: JwtSettings, claims: JsonNode): UtilityRequest {
        val extra = buildMap<String, String> {
            settings.kid.takeIf { it.isNotBlank() }?.let { put(CryptoOptionKeys.parameterKey(JwsProvider.PARAM_KID), it) }
            settings.typ.takeIf { it.isNotBlank() }?.let { put(CryptoOptionKeys.parameterKey(JwsProvider.PARAM_TYP), it) }
        }
        val payload = mapper.writeValueAsString(claims).toByteArray(Charsets.UTF_8)
        return delegateRequest(request, settings, payload, settings.algorithm, OperationDirection.FORWARD, extra)
    }

    private fun delegateRequest(
        request: UtilityRequest,
        settings: JwtSettings,
        input: ByteArray,
        algorithm: String,
        direction: OperationDirection,
        extra: Map<String, String> = emptyMap()
    ): UtilityRequest {
        val options = linkedMapOf(
            CryptoOptionKeys.ALGORITHM to algorithm,
            CryptoOptionKeys.DIRECTION to direction.name,
            CryptoOptionKeys.INPUT_ENCODING to CryptoTextEncoding.RAW.name,
            CryptoOptionKeys.OUTPUT_ENCODING to CryptoTextEncoding.RAW.name,
            CryptoOptionKeys.KEY to settings.key,
            CryptoOptionKeys.KEY_ENCODING to keyEncoding(settings, algorithm)
        )
        if (settings.keyPassword.isNotEmpty()) options[CryptoOptionKeys.KEY_PASSWORD] = settings.keyPassword
        options.putAll(extra)
        return UtilityRequest(input, null, options, request.charset, request.cancellation, request.progress)
    }

    private fun keyEncoding(settings: JwtSettings, algorithm: String): String {
        if (settings.keyFormat != CryptoTextEncoding.AUTO.name || algorithm !in secretAlgorithms) return settings.keyFormat
        return JwtSecretFormat.detect(settings.key, minimumKeyBits[algorithm] ?: 0).name
    }

    override fun keyFieldContext(optionKey: String, values: Map<String, String>): KeyFieldContext {
        val verify = values[OPTION_MODE]?.trim() == MODE_VERIFY
        val name = if (verify) {
            values[OPTION_EXPECTED_ALGORITHM]?.trim()?.takeIf { it in algorithms }
        } else {
            values[OPTION_ALGORITHM]?.trim()?.takeIf { it in algorithms } ?: defaultAlgorithm
        }
        val types = name?.let { KeyTypeFilter.forJoseAlgorithm(it) }
            ?: algorithms.flatMap { KeyTypeFilter.forJoseAlgorithm(it).orEmpty() }.distinct()
        return KeyFieldContext(types.ifEmpty { KeyTypeFilter.ALL }, if (verify) KeyHalf.PUBLIC else KeyHalf.PRIVATE, name)
    }

    private fun delegateFindings(delegate: UtilityRequest, algorithmOption: String): List<UtilityFinding> =
        jws.validate(delegate).map { finding ->
            val optionKey = when (finding.optionKey) {
                CryptoOptionKeys.KEY -> OPTION_KEY
                CryptoOptionKeys.KEY_ENCODING -> OPTION_KEY_FORMAT
                CryptoOptionKeys.KEY_PASSWORD -> OPTION_KEY_PASSWORD
                CryptoOptionKeys.ALGORITHM -> algorithmOption
                CryptoOptionKeys.parameterKey(JwsProvider.PARAM_KID) -> OPTION_KID
                CryptoOptionKeys.parameterKey(JwsProvider.PARAM_TYP) -> OPTION_TYP
                else -> null
            }
            UtilityFinding(optionKey, finding.reason, finding.allowedValues, null)
        }

    private fun mismatchReason(mismatch: Map<String, String>, decoded: JwtDecoded): String {
        val expected = mismatch[DETAIL_EXPECTED_ALGORITHM]
        return if (expected != null) {
            Messages.text("utility.jwt.reason.algorithmMismatch", decoded.algorithm, expected)
        } else {
            Messages.text("utility.jwt.reason.mismatch")
        }
    }

    private fun decodeToken(text: String): JwtDecoded {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) throw malformed(text, SEGMENT_TOKEN, text.length, Messages.text("utility.jwt.reason.empty"))
        val end = text.indexOfLast { !it.isWhitespace() } + 1
        val token = text.substring(start, end)
        val parts = token.split(SEPARATOR)
        val starts = segmentStarts(parts, start)
        if (parts.size != SEGMENT_COUNT) {
            val offset = if (parts.size < SEGMENT_COUNT) end else starts[SEGMENT_COUNT] - 1
            throw malformed(text, SEGMENT_TOKEN, offset, Messages.text("utility.jwt.reason.segments", parts.size.toString()))
        }
        parts.forEachIndexed { index, part ->
            val invalid = invalidBase64UrlIndex(part)
            if (invalid >= 0) {
                val reason = Messages.text("utility.jwt.reason.base64", segmentLabel(SEGMENT_NAMES[index]))
                throw malformed(text, SEGMENT_NAMES[index], starts[index] + invalid, reason)
            }
        }
        val decoding = when (val result = decoder.decode(token)) {
            is JoseDecodeResult.Success -> result.decoding
            is JoseDecodeResult.Malformed -> {
                val index = SEGMENT_NAMES.indexOf(result.segment)
                val segment = if (index >= 0) SEGMENT_NAMES[index] else SEGMENT_TOKEN
                val reason = Messages.text("utility.jwt.reason.segment", segmentLabel(segment), result.reason)
                throw malformed(text, segment, if (index >= 0) starts[index] else start, reason)
            }
        }
        val header = parseSegment(text, parts, starts, HEADER_INDEX)
        val payload = parseSegment(text, parts, starts, PAYLOAD_INDEX)
        val algorithm = header.get(HEADER_ALG)?.takeIf { it.isString }?.stringValue()?.takeIf { it.isNotBlank() }
            ?: throw malformed(text, SEGMENT_HEADER, starts[HEADER_INDEX], Messages.text("utility.jwt.reason.alg"))
        val hex = decoding.signatureHex.orEmpty()
        return JwtDecoded(header, payload, parts[SIGNATURE_INDEX], hex, hex.length / 2, algorithm)
    }

    private fun parseSegment(text: String, parts: List<String>, starts: List<Int>, index: Int): JsonNode {
        val name = SEGMENT_NAMES[index]
        val bytes = try {
            Base64.getUrlDecoder().decode(parts[index])
        } catch (invalid: IllegalArgumentException) {
            throw malformed(text, name, starts[index], Messages.text("utility.jwt.reason.base64", segmentLabel(name)))
        }
        val node = try {
            mapper.readTree(bytes)
        } catch (invalid: JacksonException) {
            null
        }
        if (node == null || !node.isObject) {
            throw malformed(text, name, starts[index], Messages.text("utility.jwt.reason.json", segmentLabel(name)))
        }
        return node
    }

    private fun parseClaims(text: String): ObjectNode {
        val node = try {
            mapper.readTree(text)
        } catch (invalid: JacksonException) {
            val location = invalid.location
            val charOffset = location?.charOffset ?: -1L
            val offset = if (charOffset in 0L..text.length.toLong()) charOffset.toInt() else text.length
            val position = if (location != null && location.lineNr > 0 && location.columnNr > 0) {
                TextPosition(location.lineNr, location.columnNr)
            } else {
                positionAt(text, offset)
            }
            val detail = invalid.originalMessage ?: invalid.message.orEmpty()
            throw JwtMalformedException(SEGMENT_CLAIMS, position, offset, Messages.text("utility.jwt.reason.claims", detail))
        }
        if (node == null || !node.isObject) {
            val offset = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            throw malformed(text, SEGMENT_CLAIMS, offset, Messages.text("utility.jwt.reason.claimsObject"))
        }
        return node as ObjectNode
    }

    private fun claimView(payload: JsonNode, now: Instant = clock.instant()): JwtClaimView {
        val rows = mutableListOf<Pair<String, String>>()
        val warnings = mutableListOf<String>()
        val timeProblems = mutableListOf<String>()
        var expired = false
        var notYetValid = false
        for (claim in STANDARD_CLAIMS) {
            val node = payload.get(claim) ?: continue
            val label = Messages.text("utility.jwt.claim.$claim")
            val instant = if (claim in TIME_CLAIMS) instantOf(node) else null
            if (claim !in TIME_CLAIMS || instant == null) {
                rows += label to textOf(node)
                if (claim in TIME_CLAIMS) warnings += Messages.text("utility.jwt.warning.timeClaim", claim, textOf(node))
                continue
            }
            val iso = DateTimeFormatter.ISO_INSTANT.format(instant)
            val relative = relative(instant, now)
            rows += label to Messages.text("utility.jwt.claim.time", iso, relative)
            if (claim == CLAIM_EXP && !now.isBefore(instant)) {
                expired = true
                warnings += Messages.text("utility.jwt.warning.expired", iso, relative)
                timeProblems += Messages.text("utility.jwt.verdict.expired", iso, relative)
            }
            if (claim == CLAIM_NBF && now.isBefore(instant)) {
                notYetValid = true
                warnings += Messages.text("utility.jwt.warning.notYetValid", iso, relative)
                timeProblems += Messages.text("utility.jwt.verdict.notYetValid", iso, relative)
            }
        }
        return JwtClaimView(rows, warnings, expired, notYetValid, timeProblems)
    }

    private fun instantOf(node: JsonNode): Instant? {
        if (!node.isNumber) return null
        return try {
            val decimal = node.decimalValue()
            val seconds = decimal.setScale(0, RoundingMode.FLOOR)
            val nanos = decimal.subtract(seconds).movePointRight(NANO_DIGITS).setScale(0, RoundingMode.FLOOR)
            Instant.ofEpochSecond(seconds.longValueExact(), nanos.longValueExact())
        } catch (overflow: ArithmeticException) {
            null
        } catch (outside: DateTimeException) {
            null
        }
    }

    private fun relative(instant: Instant, now: Instant): String {
        val delta = instant.epochSecond - now.epochSecond
        if (delta == 0L) return Messages.text("utility.jwt.relative.now")
        val seconds = abs(delta)
        val (count, unit) = when {
            seconds < SECONDS_PER_MINUTE -> seconds to UNIT_SECOND
            seconds < SECONDS_PER_HOUR -> seconds / SECONDS_PER_MINUTE to UNIT_MINUTE
            seconds < SECONDS_PER_DAY -> seconds / SECONDS_PER_HOUR to UNIT_HOUR
            else -> seconds / SECONDS_PER_DAY to UNIT_DAY
        }
        val plurality = if (count == 1L) "one" else "other"
        val amount = Messages.text("utility.jwt.unit.$unit.$plurality", count.toString())
        val direction = if (delta > 0) "future" else "past"
        return Messages.text("utility.jwt.relative.$direction", amount)
    }

    private fun textOf(node: JsonNode): String = when {
        node.isString -> node.stringValue()
        node.isArray -> (0 until node.size()).joinToString(", ") { textOf(node.get(it)) }
        else -> node.toString()
    }

    private fun headerText(header: JsonNode, name: String): String = header.get(name)?.let(::textOf).orEmpty()

    private fun detailsOf(
        mode: String,
        decoded: JwtDecoded,
        view: JwtClaimView,
        verified: String
    ): LinkedHashMap<String, String> = linkedMapOf(
        DETAIL_MODE to mode,
        DETAIL_ALG to decoded.algorithm,
        DETAIL_TYP to headerText(decoded.header, HEADER_TYP),
        DETAIL_KID to headerText(decoded.header, HEADER_KID),
        DETAIL_VERIFIED to verified,
        DETAIL_EXPIRED to view.expired.toString(),
        DETAIL_NOT_YET_VALID to view.notYetValid.toString(),
        DETAIL_SIGNATURE_BYTES to decoded.signatureBytes.toString()
    )

    private fun report(decoded: JwtDecoded, view: JwtClaimView, verdict: String): String {
        val lines = mutableListOf<String>()
        lines += Messages.text("utility.jwt.report.header")
        lines += pretty(decoded.header)
        lines += ""
        lines += Messages.text("utility.jwt.report.payload")
        lines += pretty(decoded.payload)
        lines += ""
        lines += Messages.text("utility.jwt.report.signature")
        lines += decoded.signature.ifEmpty { Messages.text("utility.jwt.report.signatureEmpty") }
        lines += Messages.text("utility.jwt.report.signatureHex", decoded.signatureHex.ifEmpty { EMPTY_MARK })
        lines += Messages.text("utility.jwt.report.signatureLength", decoded.signatureBytes.toString())
        lines += ""
        lines += Messages.text("utility.jwt.report.claims")
        if (view.rows.isEmpty()) {
            lines += Messages.text("utility.jwt.report.noClaims")
        } else {
            view.rows.mapTo(lines) { (label, value) -> Messages.text("utility.jwt.report.claim", label, value) }
        }
        lines += ""
        lines += verdict
        return lines.joinToString(LINE_FEED)
    }

    private fun pretty(node: JsonNode): String {
        val indenter = DefaultIndenter(INDENT, LINE_FEED)
        val separators = Separators.createDefaultInstance()
            .withObjectNameValueSpacing(Separators.Spacing.AFTER)
            .withObjectEmptySeparator("")
            .withArrayEmptySeparator("")
        val printer = DefaultPrettyPrinter(separators).withObjectIndenter(indenter).withArrayIndenter(indenter)
        return mapper.writer().with(printer).writeValueAsString(node)
    }

    private fun segmentStarts(parts: List<String>, start: Int): List<Int> {
        val starts = ArrayList<Int>(parts.size)
        var offset = start
        for (part in parts) {
            starts += offset
            offset += part.length + 1
        }
        return starts
    }

    private fun invalidBase64UrlIndex(part: String): Int {
        val body = part.trimEnd(PADDING).length
        for (index in 0 until body) {
            if (!isBase64UrlChar(part[index])) return index
        }
        return -1
    }

    private fun isBase64UrlChar(character: Char): Boolean =
        character in 'A'..'Z' || character in 'a'..'z' || character in '0'..'9' || character == '-' || character == '_'

    private fun segmentLabel(segment: String): String = Messages.text("utility.jwt.segment.$segment")

    private fun malformed(text: String, segment: String, offset: Int, reason: String): JwtMalformedException =
        JwtMalformedException(segment, positionAt(text, offset), offset, reason)

    private fun positionAt(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun optionFindings(options: Map<String, String>): List<UtilityFinding> {
        val building = options[OPTION_MODE]?.trim() == MODE_BUILD
        return descriptor.options.mapNotNull { option ->
            val value = options[option.key]?.trim().orEmpty()
            if (value.isEmpty()) return@mapNotNull null
            when (option) {
                is UtilityOption.Choice -> if (value in option.values) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.choice"), option.values, null)
                }
                is UtilityOption.Toggle -> if (!building || value == TRUE || value == FALSE) {
                    null
                } else {
                    UtilityFinding(option.key, Messages.text("option.invalid.toggle"), listOf(TRUE, FALSE), null)
                }
                is UtilityOption.IntRange -> if (!building || value.toIntOrNull()?.let { it in option.min..option.max } == true) {
                    null
                } else {
                    val min = option.min.toString()
                    val max = option.max.toString()
                    val allowed = listOf(Messages.text("option.allowed.range", min, max))
                    UtilityFinding(option.key, Messages.text("option.invalid.integer", min, max), allowed, null)
                }
                else -> null
            }
        }
    }

    private fun settingsOf(options: Map<String, String>): JwtSettings = JwtSettings(
        mode = options[OPTION_MODE]?.trim()?.ifEmpty { null } ?: MODE_DECODE,
        key = options[OPTION_KEY].orEmpty(),
        keyFormat = options[OPTION_KEY_FORMAT]?.trim()?.ifEmpty { null } ?: CryptoTextEncoding.AUTO.name,
        keyPassword = options[OPTION_KEY_PASSWORD].orEmpty(),
        expectedAlgorithm = options[OPTION_EXPECTED_ALGORITHM]?.trim().orEmpty(),
        algorithm = options[OPTION_ALGORITHM]?.trim()?.ifEmpty { null } ?: defaultAlgorithm,
        kid = options[OPTION_KID]?.trim().orEmpty(),
        typ = options[OPTION_TYP]?.trim() ?: DEFAULT_TYP,
        helpers = TimeHelpers(
            issuedAtNow = toggle(options, OPTION_ISSUED_AT_NOW, DEFAULT_ISSUED_AT_NOW),
            expiresIn = options[OPTION_EXPIRES_IN]?.trim()?.toIntOrNull() ?: DEFAULT_EXPIRES_IN,
            notBeforeOffset = options[OPTION_NOT_BEFORE_OFFSET]?.trim()?.toIntOrNull() ?: DEFAULT_NOT_BEFORE_OFFSET,
            generateJti = toggle(options, OPTION_GENERATE_JTI, DEFAULT_GENERATE_JTI)
        )
    )

    private fun toggle(options: Map<String, String>, key: String, default: Boolean): Boolean =
        when (options[key]?.trim()) {
            TRUE -> true
            FALSE -> false
            else -> default
        }

    private fun label(key: String): String = Messages.text("utility.jwt.option.$key")

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "jwt"
        const val OPTION_MODE = "mode"
        const val OPTION_KEY = "key"
        const val OPTION_KEY_FORMAT = "keyFormat"
        const val OPTION_KEY_PASSWORD = "keyPassword"
        const val OPTION_EXPECTED_ALGORITHM = "expectedAlgorithm"
        const val OPTION_ALGORITHM = "algorithm"
        const val OPTION_KID = "kid"
        const val OPTION_TYP = "typ"
        const val OPTION_ISSUED_AT_NOW = "issuedAtNow"
        const val OPTION_EXPIRES_IN = "expiresIn"
        const val OPTION_NOT_BEFORE_OFFSET = "notBeforeOffset"
        const val OPTION_GENERATE_JTI = "generateJti"
        const val DEFAULT_ISSUED_AT_NOW = true
        const val DEFAULT_EXPIRES_IN = 3_600
        const val DEFAULT_NOT_BEFORE_OFFSET = 0
        const val DEFAULT_GENERATE_JTI = false
        const val MAX_EXPIRES_IN = 31_536_000
        const val MAX_NOT_BEFORE_OFFSET = 86_400
        val KEY_FORMATS: List<String> = listOf(
            CryptoTextEncoding.AUTO,
            CryptoTextEncoding.RAW,
            CryptoTextEncoding.HEX,
            CryptoTextEncoding.BASE64,
            CryptoTextEncoding.BASE64URL
        ).map { it.name }
        const val MODE_DECODE = "DECODE"
        const val MODE_VERIFY = "VERIFY"
        const val MODE_BUILD = "BUILD"
        const val ALGORITHM_HEADER = "HEADER"
        const val ALG_NONE = "none"
        const val DEFAULT_ALGORITHM = "HS256"
        const val DEFAULT_TYP = "JWT"
        const val SEGMENT_TOKEN = "token"
        const val SEGMENT_HEADER = "header"
        const val SEGMENT_PAYLOAD = "payload"
        const val SEGMENT_SIGNATURE = "signature"
        const val SEGMENT_CLAIMS = "claims"
        const val DETAIL_MODE = "mode"
        const val DETAIL_ALG = "alg"
        const val DETAIL_TYP = "typ"
        const val DETAIL_KID = "kid"
        const val DETAIL_VERIFIED = "verified"
        const val DETAIL_EXPIRED = "expired"
        const val DETAIL_NOT_YET_VALID = "notYetValid"
        const val DETAIL_SIGNATURE_BYTES = "signatureBytes"
        const val DETAIL_REASON = "reason"
        const val DETAIL_HEADER = "header"
        const val DETAIL_CLAIMS = "claims"
        const val DETAIL_IAT_UTC = "iatUtc"
        const val DETAIL_IAT_LOCAL = "iatLocal"
        const val DETAIL_NBF_UTC = "nbfUtc"
        const val DETAIL_NBF_LOCAL = "nbfLocal"
        const val DETAIL_EXP_UTC = "expUtc"
        const val DETAIL_EXP_LOCAL = "expLocal"
        const val DETAIL_EXPIRES_IN = "expiresIn"
        const val VERIFIED_TRUE = "true"
        const val VERIFIED_FALSE = "false"
        const val VERIFIED_NOT_CHECKED = "notChecked"
        const val CLAIM_EXP = "exp"
        const val CLAIM_NBF = "nbf"
        const val CLAIM_IAT = "iat"
        const val CLAIM_JTI = "jti"
        val MODES: List<String> = listOf(MODE_DECODE, MODE_VERIFY, MODE_BUILD)
        val STANDARD_CLAIMS: List<String> = listOf("iss", "sub", "aud", CLAIM_EXP, CLAIM_NBF, CLAIM_IAT, CLAIM_JTI)
        val TIME_CLAIMS: Set<String> = setOf(CLAIM_EXP, CLAIM_NBF, CLAIM_IAT)
        private val TIME_DETAIL_KEYS: Map<String, Pair<String, String>> = linkedMapOf(
            CLAIM_IAT to (DETAIL_IAT_UTC to DETAIL_IAT_LOCAL),
            CLAIM_NBF to (DETAIL_NBF_UTC to DETAIL_NBF_LOCAL),
            CLAIM_EXP to (DETAIL_EXP_UTC to DETAIL_EXP_LOCAL)
        )
        private val DATE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
        private val ZONE_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("zzz", Locale.ENGLISH)
        private val OFFSET_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("xxx", Locale.ROOT)
        private val SEGMENT_NAMES: List<String> = listOf(SEGMENT_HEADER, SEGMENT_PAYLOAD, SEGMENT_SIGNATURE)
        private const val DETAIL_EXPECTED_ALGORITHM = "expectedAlgorithm"
        private const val KEY_ROWS = 6
        private const val ENCODING_LABEL_PREFIX = "crypto.encoding.value"
        private const val TRUE = "true"
        private const val FALSE = "false"
        private val DELEGATE_DETAIL_KEYS: Set<String> = setOf(
            CryptoResultMapper.DETAIL_ALGORITHM_ID,
            CryptoResultMapper.DETAIL_OUTPUT_ENCODING,
            CryptoResultMapper.DETAIL_VERIFIED
        )
        private const val HEADER_ALG = "alg"
        private const val HEADER_TYP = "typ"
        private const val HEADER_KID = "kid"
        private const val SEPARATOR = '.'
        private const val PADDING = '='
        private const val SEGMENT_COUNT = 3
        private const val HEADER_INDEX = 0
        private const val PAYLOAD_INDEX = 1
        private const val SIGNATURE_INDEX = 2
        private const val NANO_DIGITS = 9
        private const val SECONDS_PER_MINUTE = 60L
        private const val SECONDS_PER_HOUR = 3_600L
        private const val SECONDS_PER_DAY = 86_400L
        private const val UNIT_SECOND = "second"
        private const val UNIT_MINUTE = "minute"
        private const val UNIT_HOUR = "hour"
        private const val UNIT_DAY = "day"
        private const val INDENT = "  "
        private const val LINE_FEED = "\n"
        private const val EMPTY_MARK = "-"
    }
}
