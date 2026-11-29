package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.analysis.JwtAnalysisRequest
import com.sk.cryptoutils.crypto.analysis.JwtAnalyzer
import com.sk.cryptoutils.crypto.analysis.JwtWordlistResult
import com.sk.cryptoutils.crypto.jose.JoseDecodeResult
import com.sk.cryptoutils.crypto.jose.JoseDecoder
import com.sk.cryptoutils.crypto.jose.JoseDecoding
import com.sk.cryptoutils.crypto.jose.JoseKind
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.mac.MacOperationProvider
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.inspect.JwtMalformedException
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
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
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CancellationException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class JwtInspectorTool(
    private val clock: Clock = Clock.systemUTC(),
    private val analyzer: JwtAnalyzer = JwtAnalyzer(),
    private val decoder: JoseDecoder = JoseDecoder(),
    maxWordlistCandidates: Int = DEFAULT_MAX_WORDLIST_CANDIDATES,
    private val keyLoader: KeyLoader = KeyLoader(),
    private val macProvider: MacOperationProvider = MacOperationProvider()
) : Utility {

    val wordlistLimit: Int = maxWordlistCandidates.coerceIn(1, HARD_WORDLIST_CEILING)

    private data class WordlistCandidate(val line: Int, val secret: String)

    private val mapper: JsonMapper = JsonMapper.builder().build()

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.jwt-inspector.name"),
        category = UtilityCategory.SECURITY,
        summary = Messages.text("utility.jwt-inspector.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = listOf(
            UtilityOption.TextField(OPTION_PUBLIC_KEY, label(OPTION_PUBLIC_KEY), "", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        inputCaptions = InputCaptions.forUtility(ID),
        secondaryInputOptional = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val findings = mutableListOf<UtilityFinding>()
        try {
            decodeOrThrow(tokenOf(request))
        } catch (malformed: JwtMalformedException) {
            findings += UtilityFinding(null, malformed.reason, emptyList(), malformed.position)
            return findings
        }
        val keyText = publicKeySource(request)
        if (keyText != null && loadPublicKey(keyText) == null) {
            findings += UtilityFinding(
                OPTION_PUBLIC_KEY,
                Messages.text("utility.jwt-inspector.finding.keyInvalid"),
                emptyList(),
                null
            )
        }
        return findings
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request.cancellation)
        request.progress.report(0)
        val token = tokenOf(request)
        val decoding = decodeOrThrow(token)
        checkCancelled(request.cancellation)
        val algorithm = decoding.algorithm
        val payload = parsePayload(decoding.payloadText)

        val claimRows = standardClaimRows(decoding, payload)
        val warnings = mutableListOf<String>()
        val findings = mutableListOf<String>()
        val details = linkedMapOf<String, String>()
        details[DETAIL_ALGORITHM] = algorithm ?: ALG_NONE

        appendAlgorithmFindings(request, decoding, algorithm, warnings, findings, details)
        appendTimeClaimFindings(decoding, payload, warnings, findings, details)
        appendHardeningFindings(token, warnings, findings, details)
        val wordlist = inspectWordlist(request, token, algorithm, warnings, findings, details)

        request.progress.report(100)
        val report = render(decoding, algorithm, findings, claimRows, wordlist)
        return UtilityResult(
            output = report.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warnings,
            preview = PreviewModel.KeyValueTable(claimRows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun tokenOf(request: UtilityRequest): String = String(request.input, request.charset)

    private fun decodeOrThrow(text: String): JoseDecoding {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) {
            throw malformed(text, SEGMENT_TOKEN, text.length, Messages.text("utility.jwt-inspector.reason.empty"))
        }
        val end = text.indexOfLast { !it.isWhitespace() } + 1
        val token = text.substring(start, end)
        val starts = segmentStarts(token.split(SEPARATOR), start)
        return when (val result = decoder.decode(token)) {
            is JoseDecodeResult.Malformed -> {
                val offset = starts.getOrNull(segmentIndex(result.segment)) ?: start
                throw malformed(text, result.segment, offset, result.reason)
            }
            is JoseDecodeResult.Success -> {
                val decoding = result.decoding
                if (decoding.kind == JoseKind.JWE || decoding.rawSegments.size != COMPACT_SEGMENTS) {
                    throw malformed(text, SEGMENT_TOKEN, start, Messages.text("utility.jwt-inspector.reason.notJwt"))
                }
                decoding
            }
        }
    }

    private fun appendAlgorithmFindings(
        request: UtilityRequest,
        decoding: JoseDecoding,
        algorithm: String?,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ) {
        val unsecured = algorithm == null || algorithm.equals(ALG_NONE, ignoreCase = true)
        details[DETAIL_ALG_NONE] = unsecured.toString()
        if (unsecured) {
            add(Messages.text("utility.jwt-inspector.finding.algNone"), warnings, findings)
        }
        val asymmetric = algorithm != null && !unsecured && isAsymmetric(algorithm)
        details[DETAIL_CONFUSION] = asymmetric.toString()
        if (asymmetric) {
            add(Messages.text("utility.jwt-inspector.finding.confusion", algorithm), warnings, findings)
        }
        appendKeyConfusion(request, decoding, algorithm, unsecured, asymmetric, warnings, findings, details)
    }

    private fun appendKeyConfusion(
        request: UtilityRequest,
        decoding: JoseDecoding,
        algorithm: String?,
        unsecured: Boolean,
        asymmetric: Boolean,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ) {
        details[DETAIL_KEY_STATUS] = KEY_ABSENT
        details[DETAIL_CONFUSION_CONFIRMED] = false.toString()
        val keyText = publicKeySource(request) ?: return
        if (unsecured || algorithm == null) return
        val loaded = loadPublicKey(keyText)
        if (loaded == null) {
            details[DETAIL_KEY_STATUS] = KEY_INVALID
            add(Messages.text("utility.jwt-inspector.finding.keyInvalid"), warnings, findings)
            return
        }
        details[DETAIL_KEY_STATUS] = KEY_VALID
        if (isHmac(algorithm)) {
            val formKey = matchedConfusionForm(decoding, algorithm, keyText, loaded.der)
            if (formKey != null) {
                details[DETAIL_CONFUSION_CONFIRMED] = true.toString()
                details[DETAIL_CONFUSION_FORM] = formKey
                add(
                    Messages.text(
                        "utility.jwt-inspector.finding.confusionConfirmed",
                        Messages.text("utility.jwt-inspector.keyForm.$formKey")
                    ),
                    warnings,
                    findings
                )
            }
        } else if (asymmetric) {
            add(Messages.text("utility.jwt-inspector.finding.confusionKey", algorithm), warnings, findings)
        }
    }

    private fun isAsymmetric(algorithm: String): Boolean {
        val normalized = algorithm.uppercase(Locale.ROOT)
        return ASYMMETRIC_PREFIXES.any { normalized.startsWith(it) }
    }

    private fun publicKeySource(request: UtilityRequest): String? =
        request.options[OPTION_PUBLIC_KEY]?.takeIf { it.isNotBlank() }

    private fun loadPublicKey(text: String): LoadedKey? {
        val result = try {
            keyLoader.load(KeySource.Text(text))
        } catch (failure: Exception) {
            return null
        }
        if (!result.succeeded || result.requiredInteraction != null) return null
        val der = when (val material = result.material) {
            is KeyMaterial.PublicOnly -> material.publicKey.encoded
            is KeyMaterial.Pair -> material.publicKey.encoded
            is KeyMaterial.Symmetric, is KeyMaterial.Password -> return null
            else -> null
        }
        return LoadedKey(der)
    }

    private fun matchedConfusionForm(
        decoding: JoseDecoding,
        algorithm: String,
        keyText: String,
        der: ByteArray?
    ): String? {
        val macId = HMAC_MAC_IDS[algorithm.uppercase(Locale.ROOT)] ?: return null
        if (decoding.rawSegments.size != COMPACT_SEGMENTS) return null
        val signingInput =
            "${decoding.rawSegments[HEADER_INDEX]}.${decoding.rawSegments[PAYLOAD_INDEX]}"
                .toByteArray(StandardCharsets.US_ASCII)
        val signature = urlDecode(decoding.rawSegments[SIGNATURE_INDEX]) ?: return null
        for ((formKey, secret) in confusionCandidates(keyText, der)) {
            if (verifiesHmac(macId, signingInput, signature, secret)) return formKey
        }
        return null
    }

    private fun confusionCandidates(keyText: String, der: ByteArray?): List<Pair<String, ByteArray>> {
        val forms = linkedMapOf<String, ByteArray>()
        forms[KEY_FORM_PEM] = keyText.toByteArray(StandardCharsets.UTF_8)
        val stripped = keyText.trimEnd('\r', '\n')
        forms[KEY_FORM_PEM_NO_NEWLINE] = stripped.toByteArray(StandardCharsets.UTF_8)
        forms[KEY_FORM_PEM_NEWLINE] = (stripped + LINE_FEED).toByteArray(StandardCharsets.UTF_8)
        if (der != null) forms[KEY_FORM_DER] = der
        val seen = mutableListOf<ByteArray>()
        val result = mutableListOf<Pair<String, ByteArray>>()
        for ((formKey, bytes) in forms) {
            if (seen.none { it.contentEquals(bytes) }) {
                seen += bytes
                result += formKey to bytes
            }
        }
        return result
    }

    private fun verifiesHmac(
        macId: String,
        signingInput: ByteArray,
        signature: ByteArray,
        secret: ByteArray
    ): Boolean {
        if (secret.isEmpty()) return false
        val request = OperationRequest(
            algorithmId = macId,
            direction = OperationDirection.REVERSE,
            parameters = ParameterValues.EMPTY,
            keyMaterial = KeyMaterial.Symmetric(SecretMaterial(secret, KeyFormat.RAW_BASE64), secret.size * 8),
            input = signingInput,
            expectedValue = signature
        )
        return macProvider.execute(request).outcome == Outcome.SUCCEEDED
    }

    private fun urlDecode(segment: String): ByteArray? =
        try {
            Base64.getUrlDecoder().decode(segment)
        } catch (invalid: IllegalArgumentException) {
            null
        }

    private data class LoadedKey(val der: ByteArray?)

    private fun appendTimeClaimFindings(
        decoding: JoseDecoding,
        payload: JsonNode?,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ) {
        val times = decoding.claimTimes.associateBy { it.claim }
        val nowSeconds = clock.instant().epochSecond
        var expired = false
        var notYetValid = false
        val missing = mutableListOf<String>()
        for (claim in TIME_CLAIMS) {
            val present = payload?.takeIf { it.isObject }?.get(claim) != null
            if (!present) {
                missing += claim
                add(Messages.text("utility.jwt-inspector.finding.missing", claimLabel(claim)), warnings, findings)
                continue
            }
            val time = times[claim]
            if (time == null) {
                add(
                    Messages.text("utility.jwt-inspector.finding.timeClaim", claimLabel(claim)),
                    warnings,
                    findings
                )
                continue
            }
            if (claim == CLAIM_EXP && nowSeconds >= time.epochSeconds) {
                expired = true
                add(
                    Messages.text("utility.jwt-inspector.finding.expired", time.isoTimestamp, time.relative),
                    warnings,
                    findings
                )
            }
            if (claim == CLAIM_NBF && nowSeconds < time.epochSeconds) {
                notYetValid = true
                add(
                    Messages.text("utility.jwt-inspector.finding.notYetValid", time.isoTimestamp, time.relative),
                    warnings,
                    findings
                )
            }
        }
        details[DETAIL_EXPIRED] = expired.toString()
        details[DETAIL_NOT_YET_VALID] = notYetValid.toString()
        details[DETAIL_MISSING_CLAIMS] = missing.joinToString(",")
    }

    private fun appendHardeningFindings(
        token: String,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ) {
        val expired = details[DETAIL_EXPIRED].toBoolean()
        val analysis = analyzer.analyze(JwtAnalysisRequest(token.trim()))
        val ids = LinkedHashSet<String>()
        analysis.findings.forEach { finding ->
            val id = finding.id
            if (id == FINDING_EXP_EXPIRED) return@forEach
            ids += id
            hardeningMessage(id, analysis.algorithm)?.let { add(it, warnings, findings) }
        }
        if (expired) ids += FINDING_EXP_EXPIRED
        details[DETAIL_FINDING_IDS] = ids.joinToString(ID_SEPARATOR)
    }

    private fun hardeningMessage(id: String, algorithm: String?): String? = when {
        id == FINDING_ALG_DEPRECATED -> Messages.text("utility.jwt-inspector.finding.algDeprecated", algorithm.orEmpty())
        id == FINDING_ALG_HMAC -> Messages.text("utility.jwt-inspector.finding.hmacSecret", algorithm.orEmpty())
        id == FINDING_HEADER_KID -> Messages.text("utility.jwt-inspector.finding.kid")
        id.startsWith(FINDING_HEADER_PREFIX) ->
            Messages.text("utility.jwt-inspector.finding.headerRisky", id.removePrefix(FINDING_HEADER_PREFIX))
        id == FINDING_EXP_LONG -> Messages.text("utility.jwt-inspector.finding.expLong")
        id.startsWith(FINDING_CLAIM_PREFIX) ->
            Messages.text("utility.jwt-inspector.finding.sensitiveClaim", id.removePrefix(FINDING_CLAIM_PREFIX))
        else -> null
    }

    private fun inspectWordlist(
        request: UtilityRequest,
        token: String,
        algorithm: String?,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ): WordlistReport {
        val source = wordlistSource(request)
        if (source == null) {
            details[DETAIL_WORDLIST] = WORDLIST_ABSENT
            return WordlistReport.Absent
        }
        val candidates = candidatesOf(source)
        val truncated = candidates.size > wordlistLimit
        val bounded = if (truncated) candidates.take(wordlistLimit) else candidates
        if (algorithm == null || !isHmac(algorithm)) {
            details[DETAIL_WORDLIST] = WORDLIST_SKIPPED
            return WordlistReport.Skipped
        }
        val result = analyzer.analyze(
            JwtAnalysisRequest(token.trim(), wordlist = bounded.map { it.secret }),
            request.progress,
            request.cancellation
        ).wordlist ?: JwtWordlistResult(0, request.cancellation.cancelled, null)
        return summarizeWordlist(result, bounded, truncated, warnings, findings, details)
    }

    private fun summarizeWordlist(
        result: JwtWordlistResult,
        candidates: List<WordlistCandidate>,
        truncated: Boolean,
        warnings: MutableList<String>,
        findings: MutableList<String>,
        details: MutableMap<String, String>
    ): WordlistReport {
        details[DETAIL_WORDLIST] = WORDLIST_TESTED
        details[DETAIL_WORDLIST_TESTED] = result.tested.toString()
        details[DETAIL_WORDLIST_TRUNCATED] = truncated.toString()
        val secret = result.secret
        if (secret != null) {
            val line = candidates.getOrNull(result.tested - 1)?.line ?: result.tested
            details[DETAIL_SECRET_FOUND] = true.toString()
            details[DETAIL_SECRET_LINE] = line.toString()
            add(Messages.text("utility.jwt-inspector.finding.secret", line.toString(), secret), warnings, findings)
            return WordlistReport.Found(result.tested, line, secret, truncated)
        }
        details[DETAIL_SECRET_FOUND] = false.toString()
        return WordlistReport.Miss(result.tested, result.cancelled, truncated)
    }

    private fun wordlistSource(request: UtilityRequest): String? =
        request.secondaryInput?.let { String(it, request.charset) }?.takeIf { it.isNotBlank() }

    private fun candidatesOf(text: String): List<WordlistCandidate> {
        val candidates = mutableListOf<WordlistCandidate>()
        text.split(LINE_FEED).forEachIndexed { index, raw ->
            val secret = raw.trimEnd(CARRIAGE_RETURN).trim()
            if (secret.isNotEmpty()) candidates += WordlistCandidate(index + 1, secret)
        }
        return candidates
    }

    private fun isHmac(algorithm: String): Boolean = algorithm.uppercase(Locale.ROOT) in HMAC_ALGORITHMS

    private fun parsePayload(payloadText: String?): JsonNode? {
        if (payloadText.isNullOrEmpty()) return null
        return try {
            mapper.readTree(payloadText)
        } catch (invalid: JacksonException) {
            null
        }
    }

    private fun standardClaimRows(decoding: JoseDecoding, payload: JsonNode?): List<Pair<String, String>> {
        if (payload == null || !payload.isObject) return emptyList()
        val times = decoding.claimTimes.associateBy { it.claim }
        val rows = mutableListOf<Pair<String, String>>()
        for (claim in STANDARD_CLAIMS) {
            val node = payload.get(claim) ?: continue
            val label = claimLabel(claim)
            val time = times[claim]
            rows += if (time != null) {
                label to Messages.text("utility.jwt.claim.time", time.isoTimestamp, time.relative)
            } else {
                label to textOf(node)
            }
        }
        return rows
    }

    private fun render(
        decoding: JoseDecoding,
        algorithm: String?,
        findings: List<String>,
        claimRows: List<Pair<String, String>>,
        wordlist: WordlistReport
    ): String {
        val lines = mutableListOf<String>()
        lines += Messages.text("utility.jwt-inspector.authorized")
        lines += ""
        lines += Messages.text("utility.jwt-inspector.report.header")
        lines += decoding.headerJson
        lines += ""
        lines += Messages.text("utility.jwt-inspector.report.payload")
        lines += decoding.payloadText.orEmpty().ifEmpty { Messages.text("utility.jwt-inspector.report.noClaims") }
        lines += ""
        lines += Messages.text("utility.jwt-inspector.report.algorithm", algorithm ?: ALG_NONE)
        lines += ""
        lines += Messages.text("utility.jwt-inspector.report.signature")
        lines += decoding.signatureBase64Url?.ifEmpty { EMPTY_MARK } ?: EMPTY_MARK
        lines += Messages.text("utility.jwt-inspector.report.signatureHex", decoding.signatureHex?.ifEmpty { EMPTY_MARK } ?: EMPTY_MARK)
        lines += ""
        lines += if (findings.isEmpty()) {
            Messages.text("utility.jwt-inspector.report.noFindings")
        } else {
            Messages.text("utility.jwt-inspector.report.findings", findings.size.toString())
        }
        findings.forEach { lines += Messages.text("utility.jwt-inspector.report.finding", it) }
        lines += ""
        lines += Messages.text("utility.jwt-inspector.report.claims")
        if (claimRows.isEmpty()) {
            lines += Messages.text("utility.jwt-inspector.report.noClaims")
        } else {
            claimRows.forEach { (label, value) -> lines += Messages.text("utility.jwt-inspector.report.claim", label, value) }
        }
        lines += ""
        lines += renderWordlist(wordlist)
        return lines.joinToString(LINE_FEED)
    }

    private fun renderWordlist(report: WordlistReport): String = when (report) {
        WordlistReport.Absent -> Messages.text("utility.jwt-inspector.report.wordlist.absent")
        WordlistReport.Skipped -> Messages.text("utility.jwt-inspector.report.wordlist.skipped")
        is WordlistReport.Found -> buildWordlistReport(
            report.tested,
            report.truncated,
            Messages.text("utility.jwt-inspector.report.wordlist.found", report.line.toString(), report.secret)
        )
        is WordlistReport.Miss -> buildWordlistReport(
            report.tested,
            report.truncated,
            if (report.cancelled) {
                Messages.text("utility.jwt-inspector.report.wordlist.cancelled")
            } else {
                Messages.text("utility.jwt-inspector.report.wordlist.none")
            }
        )
    }

    private fun buildWordlistReport(tested: Int, truncated: Boolean, outcome: String): String {
        val lines = mutableListOf(Messages.text("utility.jwt-inspector.report.wordlist.header", tested.toString()))
        if (truncated) lines += Messages.text("utility.jwt-inspector.report.wordlist.truncated", wordlistLimit.toString())
        lines += outcome
        return lines.joinToString(LINE_FEED)
    }

    private fun textOf(node: JsonNode): String = when {
        node.isString -> node.stringValue()
        node.isArray -> (0 until node.size()).joinToString(", ") { textOf(node.get(it)) }
        else -> node.toString()
    }

    private fun add(message: String, warnings: MutableList<String>, findings: MutableList<String>) {
        warnings += message
        findings += message
    }

    private fun claimLabel(claim: String): String = Messages.text("utility.jwt.claim.$claim")

    private fun malformed(text: String, segment: String, offset: Int, reason: String): JwtMalformedException =
        JwtMalformedException(segment, positionAt(text, offset), offset, reason)

    private fun segmentStarts(parts: List<String>, start: Int): List<Int> {
        val starts = ArrayList<Int>(parts.size)
        var offset = start
        for (part in parts) {
            starts += offset
            offset += part.length + 1
        }
        return starts
    }

    private fun segmentIndex(segment: String): Int = when (segment) {
        SEGMENT_HEADER, SEGMENT_PROTECTED_HEADER -> HEADER_INDEX
        SEGMENT_PAYLOAD -> PAYLOAD_INDEX
        SEGMENT_SIGNATURE -> SIGNATURE_INDEX
        else -> 0
    }

    private fun positionAt(text: String, index: Int): TextPosition {
        val end = index.coerceIn(0, text.length)
        val line = 1 + text.take(end).count { it == '\n' }
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return TextPosition(line, end - lineStart + 1)
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    private sealed interface WordlistReport {
        data object Absent : WordlistReport
        data object Skipped : WordlistReport
        data class Found(val tested: Int, val line: Int, val secret: String, val truncated: Boolean) : WordlistReport
        data class Miss(val tested: Int, val cancelled: Boolean, val truncated: Boolean) : WordlistReport
    }

    private fun label(key: String): String = Messages.text("utility.jwt-inspector.option.$key")

    companion object {
        const val ID = "jwt-inspector"
        const val OPTION_PUBLIC_KEY = "publicKey"
        const val DEFAULT_MAX_WORDLIST_CANDIDATES = 10_000
        const val ALG_NONE = "none"
        const val CLAIM_EXP = "exp"
        const val CLAIM_NBF = "nbf"
        const val CLAIM_IAT = "iat"

        const val DETAIL_ALGORITHM = "algorithm"
        const val DETAIL_ALG_NONE = "algNone"
        const val DETAIL_CONFUSION = "algorithmConfusion"
        const val DETAIL_CONFUSION_CONFIRMED = "algorithmConfusionConfirmed"
        const val DETAIL_CONFUSION_FORM = "algorithmConfusionForm"
        const val DETAIL_KEY_STATUS = "publicKeyStatus"
        const val DETAIL_EXPIRED = "expired"
        const val DETAIL_NOT_YET_VALID = "notYetValid"
        const val DETAIL_MISSING_CLAIMS = "missingClaims"
        const val DETAIL_FINDING_IDS = "findingIds"
        const val ID_SEPARATOR = ","
        private const val FINDING_EXP_EXPIRED = "exp-expired"
        private const val FINDING_EXP_LONG = "exp-long"
        private const val FINDING_ALG_DEPRECATED = "alg-deprecated"
        private const val FINDING_ALG_HMAC = "alg-hmac-secret"
        private const val FINDING_HEADER_KID = "header-kid"
        private const val FINDING_HEADER_PREFIX = "header-"
        private const val FINDING_CLAIM_PREFIX = "claim-"
        const val DETAIL_WORDLIST = "wordlist"
        const val DETAIL_WORDLIST_TESTED = "wordlistTested"
        const val DETAIL_WORDLIST_TRUNCATED = "wordlistTruncated"
        const val DETAIL_SECRET_FOUND = "secretFound"
        const val DETAIL_SECRET_LINE = "secretLine"

        private const val WORDLIST_ABSENT = "absent"
        private const val WORDLIST_SKIPPED = "skipped"
        private const val WORDLIST_TESTED = "tested"

        private const val KEY_ABSENT = "absent"
        private const val KEY_VALID = "valid"
        private const val KEY_INVALID = "invalid"
        private const val KEY_FORM_PEM = "pem"
        private const val KEY_FORM_PEM_NEWLINE = "pemNewline"
        private const val KEY_FORM_PEM_NO_NEWLINE = "pemNoNewline"
        private const val KEY_FORM_DER = "der"

        private const val HARD_WORDLIST_CEILING = 1_000_000
        private const val SEPARATOR = '.'
        private const val LINE_FEED = "\n"
        private const val CARRIAGE_RETURN = '\r'
        private const val EMPTY_MARK = "-"
        private const val COMPACT_SEGMENTS = 3
        private const val HEADER_INDEX = 0
        private const val PAYLOAD_INDEX = 1
        private const val SIGNATURE_INDEX = 2
        private const val SEGMENT_TOKEN = "token"
        private const val SEGMENT_HEADER = "header"
        private const val SEGMENT_PROTECTED_HEADER = "protected header"
        private const val SEGMENT_PAYLOAD = "payload"
        private const val SEGMENT_SIGNATURE = "signature"

        val STANDARD_CLAIMS: List<String> = listOf("iss", "sub", "aud", CLAIM_EXP, CLAIM_NBF, CLAIM_IAT, "jti")
        val TIME_CLAIMS: List<String> = listOf(CLAIM_EXP, CLAIM_NBF, CLAIM_IAT)
        private val HMAC_ALGORITHMS: Set<String> = setOf("HS256", "HS384", "HS512")
        private val HMAC_MAC_IDS: Map<String, String> = mapOf(
            "HS256" to "HmacSHA256",
            "HS384" to "HmacSHA384",
            "HS512" to "HmacSHA512"
        )
        private val ASYMMETRIC_PREFIXES: List<String> = listOf("RS", "PS", "ES", "ED")
    }
}
