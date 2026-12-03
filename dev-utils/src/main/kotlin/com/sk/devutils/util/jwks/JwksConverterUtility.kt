package com.sk.devutils.util.jwks

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpWarning
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.net.URI
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

class JwksConverterUtility(
    private val fetcher: JwksFetcher = JwksFetcher(),
    private val writer: JwksPemWriter = JwksPemWriter(),
    private val clock: Clock = Clock.systemUTC()
) : Utility {

    private val snapshots = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile
    private var lastEntries: List<JwksKeyEntry> = emptyList()

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.jwks.name"),
        category = UtilityCategory.CRYPTO,
        summary = Messages.text("utility.jwks.summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Toggle(OPTION_INCLUDE_PRIVATE, label(OPTION_INCLUDE_PRIVATE), false),
            UtilityOption.Toggle(OPTION_CONFIRM_HTTP, label(OPTION_CONFIRM_HTTP), false),
            UtilityOption.Toggle(OPTION_CONFIRM_PRIVATE, label(OPTION_CONFIRM_PRIVATE), false),
            UtilityOption.TextField(OPTION_FILTER_KID, label(OPTION_FILTER_KID), "", false),
            UtilityOption.TextField(OPTION_FILTER_KTY, label(OPTION_FILTER_KTY), "", false),
            UtilityOption.TextField(OPTION_FILTER_USE, label(OPTION_FILTER_USE), "", false),
            UtilityOption.TextField(OPTION_FILTER_ALG, label(OPTION_FILTER_ALG), "", false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = true,
        sensitiveInput = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val text = inputOf(request)
        if (text.isEmpty()) {
            return listOf(UtilityFinding(null, Messages.text("utility.jwks.invalid.empty"), emptyList(), null))
        }
        if (isPasted(text)) return emptyList()
        val uri = try {
            URI(text)
        } catch (e: java.net.URISyntaxException) {
            return listOf(UtilityFinding(null, Messages.text("utility.jwks.error.url.invalid", text), emptyList(), null))
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https" || uri.host.isNullOrEmpty()) {
            return listOf(UtilityFinding(null, Messages.text("utility.jwks.error.url.invalid", text), emptyList(), null))
        }
        if (scheme == "http" && !flag(request, OPTION_CONFIRM_HTTP)) {
            return listOf(
                UtilityFinding(OPTION_CONFIRM_HTTP, Messages.text("utility.jwks.warning.http.confirm"), emptyList(), null)
            )
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        checkCancelled(request)
        val text = inputOf(request)
        val includePrivate = flag(request, OPTION_INCLUDE_PRIVATE)
        val warnings = ArrayList<String>()
        val sourceKey: String
        val json: String
        var resolved: URI? = null
        var discovery: URI? = null
        if (isPasted(text)) {
            sourceKey = PASTED_SOURCE
            json = text
        } else {
            val document = fetcher.fetch(text, hookOf(request, warnings))
            checkCancelled(request)
            sourceKey = document.resolvedUrl.toString()
            json = document.json
            resolved = document.resolvedUrl
            discovery = document.discoveryUrl
        }
        val conversion = writer.convert(json, includePrivate, Instant.now(clock))
        checkCancelled(request)
        val filter = JwksFilter(
            request.options[OPTION_FILTER_KID].orEmpty(),
            request.options[OPTION_FILTER_KTY].orEmpty(),
            request.options[OPTION_FILTER_USE].orEmpty(),
            request.options[OPTION_FILTER_ALG].orEmpty()
        )
        val entries = conversion.entries.filter { filter.accepts(it) }
        val current = JwksDiff.snapshotOf(conversion.entries)
        val previous = snapshots.put(sourceKey, current)
        val diff = previous?.let { JwksDiff.between(it, current) }
        lastEntries = entries
        warnings += warningsOf(entries, includePrivate, diff)
        val output = writer.combined(entries)
        return UtilityResult(
            output = output.toByteArray(request.charset),
            outputSyntax = SyntaxStyle.NONE,
            details = detailsOf(entries, conversion.entries.size, resolved, discovery, diff, sourceKey),
            warnings = warnings,
            preview = previewOf(entries, diff),
            fileExtension = "pem"
        )
    }

    override fun supportsStreaming(): Boolean = false

    fun save(layout: JwksSaveLayout, target: Path, overwrite: Boolean = false): List<Path> =
        writer.save(lastEntries, layout, target, overwrite)

    fun lastEntries(): List<JwksKeyEntry> = lastEntries

    private fun hookOf(request: UtilityRequest, warnings: MutableList<String>): HttpSafetyHook =
        HttpSafetyHook { warning ->
            when (warning) {
                is HttpWarning.PrivateAddress -> {
                    val allowed = flag(request, OPTION_CONFIRM_PRIVATE)
                    if (allowed) warnings += Messages.text("utility.jwks.warning.private.used", warning.host)
                    allowed
                }
                is HttpWarning.PlainHttp, is HttpWarning.PlainHttpCredentials -> {
                    val allowed = flag(request, OPTION_CONFIRM_HTTP)
                    if (allowed) warnings += Messages.text("utility.jwks.warning.http.used", warning.uri.toString())
                    allowed
                }
            }
        }

    private fun warningsOf(entries: List<JwksKeyEntry>, includePrivate: Boolean, diff: JwksDiff?): List<String> {
        val warnings = ArrayList<String>()
        entries.forEach { entry ->
            val label = entry.kid ?: "#${entry.index + 1}"
            entry.skipReason?.let { warnings += Messages.text("utility.jwks.warning.skipped", label, it) }
            entry.findings.forEach { warnings += Messages.text("utility.jwks.warning.finding", label, it) }
            if (entry.isPrivate && !entry.skipped) {
                warnings += if (includePrivate) {
                    Messages.text("utility.jwks.warning.private.included", label)
                } else {
                    Messages.text("utility.jwks.warning.private.excluded", label)
                }
            }
        }
        if (diff != null && diff.changes.isNotEmpty()) {
            warnings += Messages.text(
                "utility.jwks.warning.refresh",
                diff.added.size.toString(),
                diff.removed.size.toString(),
                diff.changed.size.toString()
            )
        }
        return warnings
    }

    private fun detailsOf(
        entries: List<JwksKeyEntry>,
        total: Int,
        resolved: URI?,
        discovery: URI?,
        diff: JwksDiff?,
        sourceKey: String
    ): Map<String, String> {
        val details = LinkedHashMap<String, String>()
        details["source"] = sourceKey
        resolved?.let { details["resolvedUrl"] = it.toString() }
        discovery?.let { details["discoveryUrl"] = it.toString() }
        details["keyCount"] = total.toString()
        details["shownCount"] = entries.size.toString()
        details["convertedCount"] = entries.count { !it.skipped }.toString()
        details["skippedCount"] = entries.count { it.skipped }.toString()
        diff?.let {
            details["diff.added"] = it.added.joinToString(", ")
            details["diff.removed"] = it.removed.joinToString(", ")
            details["diff.changed"] = it.changed.joinToString(", ")
        }
        entries.forEach { entry ->
            val prefix = "key.${entry.index + 1}."
            entry.kid?.let { details[prefix + "kid"] = it }
            entry.kty?.let { details[prefix + "kty"] = it }
            entry.alg?.let { details[prefix + "alg"] = it }
            entry.use?.let { details[prefix + "use"] = it }
            entry.crv?.let { details[prefix + "crv"] = it }
            entry.thumbprint?.let { details[prefix + "thumbprint"] = it }
            details[prefix + "private"] = entry.isPrivate.toString()
            entry.skipReason?.let { details[prefix + "skipped"] = it }
            entry.publicPem?.let { details[prefix + "publicPem"] = it }
            entry.certificate?.let { certificate ->
                details[prefix + "certificatePem"] = certificate.pem
                details[prefix + "certificate.subject"] = certificate.subject
                details[prefix + "certificate.issuer"] = certificate.issuer
                details[prefix + "certificate.notBefore"] = certificate.notBefore.toString()
                details[prefix + "certificate.notAfter"] = certificate.notAfter.toString()
                details[prefix + "certificate.state"] = certificate.state.name
                details[prefix + "certificate.keyMatches"] = certificate.keyMatches.toString()
                certificate.x5tMatches?.let { details[prefix + "certificate.x5t"] = it.toString() }
                certificate.x5tS256Matches?.let { details[prefix + "certificate.x5tS256"] = it.toString() }
            }
            entry.privatePem?.let { details[prefix + "privatePem"] = it }
        }
        return details
    }

    private fun previewOf(entries: List<JwksKeyEntry>, diff: JwksDiff?): PreviewModel {
        val headers = PREVIEW_COLUMNS.map { Messages.text("utility.jwks.column.$it") }
        val rows = ArrayList<List<String>>()
        entries.forEach { entry ->
            val certificate = entry.certificate
            rows += listOf(
                entry.kid.orEmpty(),
                entry.kty.orEmpty(),
                entry.alg.orEmpty(),
                entry.use.orEmpty(),
                entry.crv.orEmpty(),
                entry.thumbprint.orEmpty(),
                certificate?.let { Messages.text("utility.jwks.certificate.state.${it.state.name}") }.orEmpty(),
                certificate?.subject.orEmpty(),
                if (entry.skipped) Messages.text("utility.jwks.status.skipped", entry.skipReason.orEmpty())
                else statusOf(entry),
                diff?.changes?.get(entry.identity)?.let { changeText(it) }.orEmpty()
            )
        }
        diff?.removed?.forEach { id ->
            rows += listOf(id, "", "", "", "", "", "", "", "", changeText(JwksChange.REMOVED))
        }
        return PreviewModel.Table(headers, rows)
    }

    private fun statusOf(entry: JwksKeyEntry): String {
        val parts = ArrayList<String>()
        parts += Messages.text(if (entry.isPrivate) "utility.jwks.status.private" else "utility.jwks.status.public")
        if (entry.findings.isNotEmpty()) parts += Messages.text("utility.jwks.status.findings", entry.findings.size.toString())
        return parts.joinToString(", ")
    }

    private fun changeText(change: JwksChange): String = Messages.text("utility.jwks.change.${change.name}")

    private fun inputOf(request: UtilityRequest): String =
        String(request.input, request.charset).removePrefix(BYTE_ORDER_MARK).trim()

    private fun isPasted(text: String): Boolean = text.startsWith("{") || text.startsWith("[")

    private fun flag(request: UtilityRequest, key: String): Boolean =
        request.options[key]?.trim()?.equals("true", ignoreCase = true) == true

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "jwks-convert"
        const val OPTION_INCLUDE_PRIVATE = "includePrivate"
        const val OPTION_CONFIRM_HTTP = "confirmHttp"
        const val OPTION_CONFIRM_PRIVATE = "confirmPrivate"
        const val OPTION_FILTER_KID = "filterKid"
        const val OPTION_FILTER_KTY = "filterKty"
        const val OPTION_FILTER_USE = "filterUse"
        const val OPTION_FILTER_ALG = "filterAlg"
        private const val PASTED_SOURCE = "pasted"
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private val PREVIEW_COLUMNS = listOf(
            "kid", "kty", "alg", "use", "crv", "thumbprint", "certificate", "subject", "status", "change"
        )

        private fun label(optionKey: String): String = Messages.text("utility.jwks.option.$optionKey")
    }
}
