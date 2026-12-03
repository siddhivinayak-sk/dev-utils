package com.sk.devutils.util.http

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.http.stream.HexView
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.net.URI

class HttpClientUtility(private val executor: () -> HttpRequestExecutor = { HttpRequestExecutor() }) : Utility {

    enum class BodyView { PRETTY, RAW, HEX }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.http-client.name"),
        category = UtilityCategory.NETWORK,
        summary = Messages.text("utility.http-client.summary"),
        inputKind = InputKind.DUAL_TEXT,
        options = listOf(
            UtilityOption.Choice(OPTION_METHOD, label(OPTION_METHOD), HttpMethods.STANDARD, "GET", rawLabels = true),
            UtilityOption.TextField(OPTION_URL, label(OPTION_URL), "", true),
            UtilityOption.TextField(OPTION_CONTENT_TYPE, label(OPTION_CONTENT_TYPE), "", false),
            UtilityOption.TextField(OPTION_BEARER, label(OPTION_BEARER), "", false, secret = true),
            UtilityOption.TextField(OPTION_VARIABLES, label(OPTION_VARIABLES), "", false, secret = true, rows = 3),
            UtilityOption.Toggle(OPTION_FOLLOW_REDIRECTS, label(OPTION_FOLLOW_REDIRECTS), true),
            UtilityOption.IntRange(OPTION_TIMEOUT, label(OPTION_TIMEOUT), 1, MAX_TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS),
            UtilityOption.Choice(OPTION_VIEW, label(OPTION_VIEW), BodyView.entries.map { it.name }, BodyView.PRETTY.name),
            UtilityOption.Toggle(OPTION_ALLOW_PLAIN_HTTP, label(OPTION_ALLOW_PLAIN_HTTP), false),
            UtilityOption.Toggle(OPTION_ALLOW_PRIVATE, label(OPTION_ALLOW_PRIVATE), false)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = true,
        inputCaptions = InputCaptions.forUtility(ID),
        listed = true,
        secondaryInputOptional = true
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        val findings = ArrayList<UtilityFinding>()
        val method = options[OPTION_METHOD] ?: "GET"
        if (!HttpMethods.isValid(method)) {
            findings += UtilityFinding(OPTION_METHOD, Messages.text("option.invalid.choice"), HttpMethods.STANDARD, null)
        }
        val url = options[OPTION_URL].orEmpty().trim()
        if (url.isEmpty()) {
            findings += UtilityFinding(OPTION_URL, Messages.text("option.invalid.required"), emptyList(), null)
        } else if (!urlIsHttp(url)) {
            findings += UtilityFinding(OPTION_URL, Messages.text("utility.http-client.reason.scheme"), emptyList(), null)
        }
        val view = options[OPTION_VIEW].orEmpty()
        if (view.isNotEmpty() && BodyView.entries.none { it.name == view }) {
            findings += UtilityFinding(OPTION_VIEW, Messages.text("option.invalid.choice"), BodyView.entries.map { it.name }, null)
        }
        try {
            parseHeaders(request.secondaryInput?.toString(request.charset).orEmpty())
        } catch (e: IllegalArgumentException) {
            findings += UtilityFinding(null, e.message.orEmpty(), emptyList(), null)
        }
        try {
            parseVariables(options[OPTION_VARIABLES].orEmpty())
        } catch (e: IllegalArgumentException) {
            findings += UtilityFinding(OPTION_VARIABLES, e.message.orEmpty(), emptyList(), null)
        }
        return findings
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { "${it.optionKey}: ${it.reason}" } }
        val options = request.options
        val model = buildModel(request)
        val variables = parseVariables(options[OPTION_VARIABLES].orEmpty())
        val missing = model.unresolvedNames(variables)
        check(missing.isEmpty()) { Messages.text("utility.http-client.reason.unresolved", missing.joinToString(", ")) }
        val allowPlain = options[OPTION_ALLOW_PLAIN_HTTP] == "true"
        val allowPrivate = options[OPTION_ALLOW_PRIVATE] == "true"
        val hook = HttpSafetyHook { warning ->
            when (warning) {
                is HttpWarning.PlainHttp, is HttpWarning.PlainHttpCredentials -> allowPlain
                is HttpWarning.PrivateAddress -> allowPrivate
            }
        }
        val outcome = executor().execute(model, variables, hook, request.cancellation)
        return when (outcome) {
            is HttpOutcome.Failure -> throw IllegalStateException(failureText(outcome.failure))
            is HttpOutcome.Success -> describe(outcome.result, BodyView.valueOf(options[OPTION_VIEW]?.ifEmpty { null } ?: BodyView.PRETTY.name), request)
        }
    }

    override fun supportsStreaming(): Boolean = false

    private fun describe(result: HttpResult, view: BodyView, request: UtilityRequest): UtilityResult {
        val text = when (view) {
            BodyView.RAW -> result.bodyText()
            BodyView.HEX -> HexView.render(result.body)
            BodyView.PRETTY -> prettyText(result)
        }
        val details = linkedMapOf(
            DETAIL_STATUS to result.status.toString(),
            DETAIL_REASON to result.reason,
            DETAIL_ELAPSED to result.elapsedMillis.toString(),
            DETAIL_URL to SecretMasker.maskUrl(result.finalUri.toString()),
            DETAIL_SIZE to result.decodedSize.toString(),
            DETAIL_HEADERS to result.headers.entries
                .filter { it.key != null }
                .joinToString("\n") { (name, values) -> values.joinToString("\n") { "$name: ${maskHeader(name, it)}" } }
        )
        val warnings = result.warnings.map { Messages.text("utility.http-client.warning.${it.name}") }.toMutableList()
        if (result.undecodedEncodings.isNotEmpty()) {
            warnings += Messages.text("utility.http-client.warning.encoding", result.undecodedEncodings.joinToString(", "))
        }
        val syntax = if (view == BodyView.PRETTY && looksJson(result)) SyntaxStyle.JSON else SyntaxStyle.NONE
        return UtilityResult(text.toByteArray(request.charset), syntax, details, warnings, null)
    }

    private fun prettyText(result: HttpResult): String {
        val raw = result.bodyText()
        if (!looksJson(result)) return raw
        return runCatching {
            HttpModelJson.mapper.writerWithDefaultPrettyPrinter().writeValueAsString(HttpModelJson.mapper.readTree(raw))
        }.getOrDefault(raw)
    }

    private fun looksJson(result: HttpResult): Boolean {
        val type = result.header("Content-Type").firstOrNull().orEmpty().lowercase()
        return type.contains("json") || result.bodyText().trimStart().let { it.startsWith("{") || it.startsWith("[") }
    }

    private fun maskHeader(name: String, value: String): String =
        if (SecretMasker.isSecretHeader(name)) SecretMasker.mask(value) else value

    private fun failureText(failure: HttpFailure): String =
        "${failure.stage}: ${failure.message}" + (failure.cause?.let { " ($it)" } ?: "")

    private fun buildModel(request: UtilityRequest): HttpRequestModel {
        val options = request.options
        val bodyText = String(request.input, request.charset)
        val method = options[OPTION_METHOD]?.ifEmpty { null } ?: "GET"
        val contentType = options[OPTION_CONTENT_TYPE].orEmpty().trim()
        val headers = parseHeaders(request.secondaryInput?.toString(request.charset).orEmpty())
        val body = if (bodyText.isEmpty()) {
            HttpBody.None
        } else {
            HttpBody.Raw(bodyText, contentType.ifEmpty { guessType(bodyText) })
        }
        val bearer = options[OPTION_BEARER].orEmpty()
        val timeout = (options[OPTION_TIMEOUT]?.toLongOrNull() ?: DEFAULT_TIMEOUT_SECONDS.toLong()).coerceIn(1, MAX_TIMEOUT_SECONDS.toLong())
        return HttpRequestModel(
            method = method,
            url = options.getValue(OPTION_URL).trim(),
            headers = headers,
            auth = if (bearer.isEmpty()) HttpAuth.None else HttpAuth.Bearer(bearer),
            body = body,
            options = HttpRequestOptions(
                followRedirects = options[OPTION_FOLLOW_REDIRECTS] != "false",
                connectTimeoutSeconds = timeout,
                readTimeoutSeconds = timeout,
                totalTimeoutSeconds = timeout,
                guardPrivateAddresses = true
            )
        )
    }

    private fun guessType(text: String): String {
        val trimmed = text.trimStart()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) "application/json" else "text/plain"
    }

    private fun urlIsHttp(url: String): Boolean {
        val resolvedLess = VariableResolver.REFERENCE.replace(url, "x")
        val scheme = runCatching { URI(resolvedLess.substringBefore('#')).scheme }.getOrNull()
            ?: resolvedLess.substringBefore("://", "")
        return scheme.equals("http", true) || scheme.equals("https", true)
    }

    private fun label(key: String): String = Messages.text("utility.http-client.option.$key")

    companion object {
        const val ID = "http-client"
        const val OPTION_METHOD = "method"
        const val OPTION_URL = "url"
        const val OPTION_CONTENT_TYPE = "contentType"
        const val OPTION_BEARER = "bearer"
        const val OPTION_VARIABLES = "variables"
        const val OPTION_FOLLOW_REDIRECTS = "followRedirects"
        const val OPTION_TIMEOUT = "timeoutSeconds"
        const val OPTION_VIEW = "view"
        const val OPTION_ALLOW_PLAIN_HTTP = "allowPlainHttp"
        const val OPTION_ALLOW_PRIVATE = "allowPrivateAddress"
        const val DETAIL_STATUS = "status"
        const val DETAIL_REASON = "reason"
        const val DETAIL_ELAPSED = "elapsedMillis"
        const val DETAIL_URL = "finalUrl"
        const val DETAIL_SIZE = "sizeBytes"
        const val DETAIL_HEADERS = "headers"
        const val DEFAULT_TIMEOUT_SECONDS = 30
        const val MAX_TIMEOUT_SECONDS = 300

        fun parseHeaders(text: String): List<HttpField> =
            text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
                val colon = line.indexOf(':')
                require(colon > 0) { Messages.text("utility.http-client.reason.header", line) }
                HttpField(line.substring(0, colon).trim(), line.substring(colon + 1).trim())
            }

        fun parseVariables(text: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                val eq = line.indexOf('=')
                require(eq > 0) { Messages.text("utility.http-client.reason.variable") }
                map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
            return map
        }
    }
}
