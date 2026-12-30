package com.sk.devutils.util.http

import com.sk.devutils.util.http.oauth.GatewaySessionManager
import com.sk.devutils.util.http.oauth.OAuthGatewaySession

import com.sk.cryptoutils.crypto.jose.JwtClaims
import com.sk.cryptoutils.crypto.jose.JwtCreateRequest
import com.sk.cryptoutils.crypto.jose.JwtMode
import com.sk.cryptoutils.crypto.jose.JwtService
import com.sk.cryptoutils.crypto.jose.JwtTimeMode
import com.sk.cryptoutils.crypto.jose.JwtTimeSpec
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64
import java.util.TreeMap
import javax.net.ssl.SSLException

enum class FailureStage { INVALID_REQUEST, DNS, CONNECT, TLS, TIMEOUT, REFUSED, REDIRECT, SIZE, CANCELLED, IO }

data class HttpFailure(val stage: FailureStage, val message: String, val cause: String? = null)

class BodyPreview(val bytes: ByteArray, val totalSize: Long, val truncated: Boolean)

class HttpResult(
    val status: Int,
    val headers: Map<String, List<String>>,
    val finalUri: URI,
    val redirects: List<RedirectHop>,
    val rawBody: ByteArray,
    val body: ByteArray,
    val undecodedEncodings: List<String>,
    val elapsedMillis: Long,
    val attempts: Int,
    val evaluation: ResponseEvaluation,
    val warnings: List<RequestWarning>,
    val tls: TlsDetails? = null
) {
    val reason: String get() = HttpStatusText.reason(status)
    val rawSize: Int get() = rawBody.size
    val decodedSize: Int get() = body.size

    fun header(name: String): List<String> = ResponseEvaluator.header(headers, name)

    fun bodyText(): String = String(body, ResponseEvaluator.charsetOf(headers))

    fun preview(limitBytes: Int): BodyPreview =
        if (body.size <= limitBytes) {
            BodyPreview(body, body.size.toLong(), false)
        } else {
            BodyPreview(body.copyOf(limitBytes), body.size.toLong(), true)
        }
}

sealed interface HttpOutcome {
    data class Success(val result: HttpResult) : HttpOutcome
    data class Failure(val failure: HttpFailure, val attempts: Int) : HttpOutcome
}

data class DownloadResult(
    val status: Int?,
    val file: Path,
    val bytesOnDisk: Long,
    val totalBytes: Long?,
    val completed: Boolean,
    val resumable: Boolean,
    val partialDeleted: Boolean,
    val validator: String?,
    val failure: HttpFailure?
)

object HttpStatusText {
    private val reasons = mapOf(
        100 to "Continue", 101 to "Switching Protocols", 200 to "OK", 201 to "Created", 202 to "Accepted",
        204 to "No Content", 206 to "Partial Content", 301 to "Moved Permanently", 302 to "Found",
        303 to "See Other", 304 to "Not Modified", 307 to "Temporary Redirect", 308 to "Permanent Redirect",
        400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found",
        405 to "Method Not Allowed", 408 to "Request Timeout", 409 to "Conflict", 410 to "Gone",
        413 to "Payload Too Large", 415 to "Unsupported Media Type", 416 to "Range Not Satisfiable",
        418 to "I'm a teapot", 422 to "Unprocessable Entity", 429 to "Too Many Requests",
        500 to "Internal Server Error", 501 to "Not Implemented", 502 to "Bad Gateway",
        503 to "Service Unavailable", 504 to "Gateway Timeout"
    )

    fun reason(status: Int): String = reasons[status] ?: ""
}

private class PreparedRequest(
    val uri: URI,
    val method: String,
    val headers: Map<String, String>,
    val body: PreparedBody?,
    val hasCredentials: Boolean
)

class HttpRequestExecutor(
    val cookieJar: CookieJar = CookieJar(),
    val history: HttpHistory = HttpHistory(),
    private val clock: Clock = Clock.systemUTC(),
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val guard: PrivateAddressGuard = PrivateAddressGuard()
) {
    private val oauth1Random = SecureRandom()

    fun execute(
        model: HttpRequestModel,
        variables: Map<String, String> = emptyMap(),
        hook: HttpSafetyHook = HttpSafetyHook.DENY,
        cancel: CancellationToken = CancellationToken.NEVER,
        listener: TransferListener = TransferListener.NONE,
        gatewaySession: OAuthGatewaySession? = null,
        exchangeObserver: ((HttpExchange) -> Unit)? = null,
        historyModel: HttpRequestModel = model
    ): HttpOutcome {
        val resolved = model.resolveWith(variables)
        val started = System.nanoTime()
        val outcome = run(resolved, hook, cancel, listener, gatewaySession, exchangeObserver)
        val elapsed = (System.nanoTime() - started) / NANOS_PER_MILLI
        when (outcome) {
            is HttpOutcome.Success -> history.record(historyModel, outcome.result.status, null, elapsed)
            is HttpOutcome.Failure -> history.record(historyModel, null, outcome.failure, elapsed)
        }
        return outcome
    }

    fun download(
        model: HttpRequestModel,
        target: Path,
        variables: Map<String, String> = emptyMap(),
        resume: Boolean = false,
        validator: String? = null,
        hook: HttpSafetyHook = HttpSafetyHook.DENY,
        cancel: CancellationToken = CancellationToken.NEVER,
        listener: TransferListener = TransferListener.NONE,
        confirmDeletePartial: () -> Boolean = { false }
    ): DownloadResult {
        val resolved = model.resolveWith(variables)
        val started = System.nanoTime()
        val result = runDownload(resolved, target, resume, validator, hook, cancel, listener, confirmDeletePartial)
        val elapsed = (System.nanoTime() - started) / NANOS_PER_MILLI
        history.record(model, result.status, result.failure, elapsed)
        return result
    }

    private fun run(
        resolved: HttpRequestModel,
        hook: HttpSafetyHook,
        cancel: CancellationToken,
        listener: TransferListener,
        gatewaySession: OAuthGatewaySession?,
        exchangeObserver: ((HttpExchange) -> Unit)?
    ): HttpOutcome {
        invalidReason(resolved)?.let { return HttpOutcome.Failure(HttpFailure(FailureStage.INVALID_REQUEST, it), 0) }
        val policy = resolved.options.retry
        var attempt = 0
        while (true) {
            attempt++
            try {
                if (cancel.cancelled) return HttpOutcome.Failure(HttpFailure(FailureStage.CANCELLED, "Cancelled"), attempt)
                val result = attemptOnce(resolved, hook, cancel, listener, attempt, gatewaySession, exchangeObserver)
                if (result.status in RETRY_STATUSES && attempt <= policy.count) {
                    pause(policy)
                    continue
                }
                return HttpOutcome.Success(result)
            } catch (e: HttpCoreException) {
                val failure = classify(e, cancel)
                if (failure.stage in RETRYABLE_STAGES && attempt <= policy.count && !cancel.cancelled) {
                    pause(policy)
                    continue
                }
                return HttpOutcome.Failure(failure, attempt)
            } catch (e: IllegalArgumentException) {
                return HttpOutcome.Failure(HttpFailure(FailureStage.INVALID_REQUEST, e.message ?: "Invalid request"), attempt)
            } catch (e: IOException) {
                return HttpOutcome.Failure(HttpFailure(FailureStage.IO, e.message ?: e.javaClass.simpleName), attempt)
            }
        }
    }

    private fun pause(policy: RetryPolicy) {
        if (policy.delayMillis > 0) sleeper(policy.delayMillis)
    }

    private fun attemptOnce(
        resolved: HttpRequestModel,
        hook: HttpSafetyHook,
        cancel: CancellationToken,
        listener: TransferListener,
        attempt: Int,
        gatewaySession: OAuthGatewaySession?,
        exchangeObserver: ((HttpExchange) -> Unit)?
    ): HttpResult {
        val started = System.nanoTime()
        val prepared = prepare(resolved, cancel, listener, emptyMap(), download = false, gatewaySession = gatewaySession)
        val gateway = gatewaySession?.takeIf { it.appliesTo(prepared.uri) }
        val core = HttpClientCore(resolved.options.toSettings(resolved.version, resolved.tls), guard)
        var buffer = ByteArrayOutputStream()
        val response = send(core, prepared, resolved, hook, gateway, exchangeObserver) { _, _ ->
            buffer = ByteArrayOutputStream()
            CancellableOutputStream(buffer, cancel)
        }
        val headers = gateway?.withoutSessionCookies(response.headers) ?: response.headers
        if (resolved.options.useCookieJar) {
            cookieJar.store(response.finalUri, ResponseEvaluator.header(headers, "Set-Cookie"))
        }
        val raw = buffer.toByteArray()
        val encodings = ResponseEvaluator.header(response.headers, "Content-Encoding")
            .flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        val decoded = if (resolved.options.decompressResponse && encodings.isNotEmpty()) {
            ContentDecoder.decode(raw, encodings, resolved.options.maxBodyBytes)
        } else {
            ContentDecoder.Decoded(raw, encodings)
        }
        val redirectedToLogin = gateway != null && resolved.auth is HttpAuth.BrowserCookie && (response.status == 401 ||
            response.finalUri != prepared.uri && (GatewaySessionManager.LOGIN_PATH.containsMatchIn(response.finalUri.rawPath.orEmpty()) ||
                response.finalUri.host.orEmpty().contains("login", true)))
        if (redirectedToLogin ||
            gateway?.loginRequired(response.status, response.headers, decoded.bytes.toString(Charsets.UTF_8), expectsJson = false) == true) {
            throw HttpCoreException(HttpCoreException.Kind.REFUSED, "gateway_login_required: ${OAuthGatewaySession.LOGIN_REQUIRED_MESSAGE}")
        }
        val evaluation = ResponseEvaluator.evaluate(
            resolved.assertions, resolved.extractions, response.status, headers, decoded.bytes
        )
        return HttpResult(
            status = response.status,
            headers = headers,
            finalUri = response.finalUri,
            redirects = response.redirects,
            rawBody = raw,
            body = decoded.bytes,
            undecodedEncodings = decoded.undecoded,
            elapsedMillis = (System.nanoTime() - started) / NANOS_PER_MILLI,
            attempts = attempt,
            evaluation = evaluation,
            warnings = resolved.warnings(),
            tls = response.tls
        )
    }

    private fun send(
        core: HttpClientCore,
        prepared: PreparedRequest,
        resolved: HttpRequestModel,
        hook: HttpSafetyHook,
        gatewaySession: OAuthGatewaySession? = null,
        exchangeObserver: ((HttpExchange) -> Unit)? = null,
        sinkFor: (Int, Map<String, List<String>>) -> OutputStream
    ): CoreResponse {
        val auth = resolved.auth
        fun observed(request: CoreRequest): CoreRequest = request.copy(
            requestCapture = CappedBody(prepared.body?.inMemory?.let { it.copyOf(minOf(it.size, HttpExchangeStore.BODY_CAP_BYTES)) } ?: ByteArray(0),
                prepared.body?.length ?: 0),
            exchangeObserver = exchangeObserver?.let { observer -> { exchange ->
                val safeHeaders = gatewaySession?.withoutSessionCookies(exchange.responseHeaders.groupBy({ it.name }, { it.value }))
                    ?.flatMap { (name, values) -> values.map { HttpField(name, it) } } ?: exchange.responseHeaders
                observer(exchange.copy(responseHeaders = safeHeaders, requestHeaders = exchange.requestHeaders.map {
                    if (gatewaySession != null && it.name.equals("Cookie", true)) it.copy(value = SecretMasker.MASK) else it
                }))
            } }
        )
        val initial = observed(coreRequest(prepared, emptyMap(), prepared.uri, gatewaySession))
        val request = if (auth is HttpAuth.OAuth1 || auth is HttpAuth.Hawk || auth is HttpAuth.EdgeGrid) {
            initial.copy(redirectSigner = { redirected ->
                val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { putAll(redirected.headers) }
                val body = if (redirected.body == null) null else prepared.body
                headers["Authorization"] = when (auth) {
                    is HttpAuth.OAuth1 -> oauth1Authorization(auth, redirected.method, redirected.uri, headers, body)
                    is HttpAuth.Hawk -> hawkAuthorization(auth, redirected.method, redirected.uri, headers, body)
                    is HttpAuth.EdgeGrid -> edgeGridAuthorization(auth, redirected.method, redirected.uri, headers, body)
                }
                redirected.copy(headers = headers)
            })
        } else if (auth is HttpAuth.BrowserCookie && gatewaySession != null) {
            initial.copy(followRedirects = resolved.options.followRedirects, redirectSigner = { redirected ->
                val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply {
                    putAll(redirected.headers)
                    remove("Cookie")
                }
                applyCookies(resolved, redirected.uri, headers, gatewaySession.takeIf { it.hasMatchingCookies(redirected.uri) })
                redirected.copy(headers = headers)
            })
        } else initial
        val first = core.execute(request, hook, sinkFor)
        if (auth is HttpAuth.Digest && first.status == HTTP_UNAUTHORIZED) {
            val challenge = DigestAuth.parseChallenge(ResponseEvaluator.header(first.headers, "WWW-Authenticate"))
            if (challenge != null) {
                val authorization = DigestAuth.authorize(
                    challenge, auth.username, auth.password, prepared.method, first.finalUri, prepared.body?.inMemory
                )
                return core.execute(
                    observed(coreRequest(prepared, mapOf("Authorization" to authorization), first.finalUri, gatewaySession)),
                    hook,
                    sinkFor
                )
            }
        }
        return first
    }

    private fun coreRequest(
        prepared: PreparedRequest,
        extra: Map<String, String>,
        uri: URI,
        gatewaySession: OAuthGatewaySession? = null
    ) = CoreRequest(
        uri = uri,
        method = prepared.method,
        headers = prepared.headers + extra,
        body = prepared.body?.publisher(),
        hasCredentials = prepared.hasCredentials,
        followRedirects = gatewaySession == null
    )

    private fun invalidReason(model: HttpRequestModel): String? = when {
        !HttpMethods.isValid(model.method) -> "The HTTP method is not valid"
        model.url.isBlank() -> "The URL is empty"
        else -> null
    }

    private fun prepare(
        resolved: HttpRequestModel,
        cancel: CancellationToken,
        listener: TransferListener,
        extraHeaders: Map<String, String>,
        download: Boolean,
        gatewaySession: OAuthGatewaySession? = null
    ): PreparedRequest {
        val auth = resolved.auth
        var uri = buildUri(resolved)
        if (auth is HttpAuth.BrowserCookie) require(gatewaySession?.hasMatchingCookies(uri) == true) {
            "Browser cookie authentication requires a verified browser session for this endpoint."
        }
        if (auth is HttpAuth.ApiKey && auth.inQuery) uri = appendQuery(uri, auth.name, auth.value)
        var body = HttpBodyFactory.prepare(resolved.body, cancel, listener)
        val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        for (field in resolved.headers.filter { it.enabled && it.name.isNotBlank() }) {
            headers.merge(field.name.trim(), field.value) { old, new -> "$old, $new" }
        }
        extraHeaders.forEach { (name, value) -> headers[name] = value }
        val compression = resolved.options.requestCompression
        if (body != null && compression != RequestCompression.NONE && body.length > 0) {
            val compressed = ContentDecoder.compress(body.bytes(), compression)
            val type = body.contentType
            body = PreparedBody(type, compressed.size.toLong(), compressed) { compressed.inputStream() }
            headers["Content-Encoding"] = compression.token!!
        }
        if (body?.contentType != null && "Content-Type" !in headers) headers["Content-Type"] = body.contentType!!
        if ("Accept-Encoding" !in headers) {
            if (download) {
                headers["Accept-Encoding"] = "identity"
            } else if (resolved.options.decompressResponse) {
                headers["Accept-Encoding"] = "gzip, deflate, br"
            }
        }
        applyAuthHeaders(auth, headers)
        applyCookies(resolved, uri, headers, gatewaySession)
        if (auth is HttpAuth.AwsSigV4) {
            val payload = AwsSigV4Signer.payloadHash(body?.inMemory ?: if (body == null) ByteArray(0) else null)
            headers.putAll(AwsSigV4Signer.sign(resolved.method, uri, headers, payload, auth, clock.instant()))
        }
        if (auth is HttpAuth.OAuth1) {
            headers["Authorization"] = oauth1Authorization(auth, resolved.method, uri, headers, body)
        }
        if (auth is HttpAuth.Hawk) {
            headers["Authorization"] = hawkAuthorization(auth, resolved.method, uri, headers, body)
        }
        if (auth is HttpAuth.EdgeGrid) {
            headers["Authorization"] = edgeGridAuthorization(auth, resolved.method, uri, headers, body)
        }
        return PreparedRequest(uri, resolved.method, headers, body,
            resolved.carriesCredentials() || gatewaySession?.appliesTo(uri) == true)
    }

    private fun applyAuthHeaders(auth: HttpAuth, headers: MutableMap<String, String>) {
        when (auth) {
            is HttpAuth.Basic -> headers["Authorization"] = "Basic " + Base64.getEncoder()
                .encodeToString("${auth.username}:${auth.password}".toByteArray(StandardCharsets.UTF_8))
            is HttpAuth.Bearer -> headers["Authorization"] = "Bearer ${auth.token}"
            is HttpAuth.ApiKey -> if (!auth.inQuery) headers[auth.name] = auth.value
            is HttpAuth.CustomHeader -> headers[auth.name] = auth.value
            is HttpAuth.JwtBearer -> headers["Authorization"] = "Bearer ${jwt(auth)}"
            is HttpAuth.Asap -> headers["Authorization"] = "Bearer ${jwt(auth.jwt, asap = true)}"
            is HttpAuth.OAuth2 -> throw IllegalArgumentException("Resolve the global OAuth profile before executing this request.")
            is HttpAuth.BrowserCookie -> Unit
            HttpAuth.None, is HttpAuth.Digest, is HttpAuth.AwsSigV4, is HttpAuth.OAuth1, is HttpAuth.Hawk,
            is HttpAuth.EdgeGrid -> Unit
        }
    }

    private fun edgeGridAuthorization(
        auth: HttpAuth.EdgeGrid,
        method: String,
        uri: URI,
        headers: Map<String, String>,
        body: PreparedBody?
    ): String {
        require(auth.maxBodyBytes >= 0) { "EdgeGrid maximum body size must not be negative" }
        val prefix = if (method.equals("POST", true) && body != null) {
            body.open().use { it.readNBytes(auth.maxBodyBytes) }
        } else ByteArray(0)
        return EdgeGridSigner.authorization(method, uri, headers, prefix, auth, clock.instant(), java.util.UUID.randomUUID().toString())
    }

    private fun hawkAuthorization(
        auth: HttpAuth.Hawk,
        method: String,
        uri: URI,
        headers: Map<String, String>,
        body: PreparedBody?
    ): String {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        if (auth.hashPayload && body != null) {
            require(header("Content-Encoding").isNullOrEmpty()) { "Hawk cannot hash a compressed payload" }
            require(body.inMemory != null) { "Hawk payload must be available in memory for hashing" }
        }
        val nonceBytes = ByteArray(18).also(oauth1Random::nextBytes)
        return HawkSigner.authorization(
            method, uri, auth, clock.instant().epochSecond,
            Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes), header("Content-Type"),
            if (body == null) ByteArray(0) else body.inMemory
        )
    }

    private fun oauth1Authorization(
        auth: HttpAuth.OAuth1,
        method: String,
        uri: URI,
        headers: Map<String, String>,
        body: PreparedBody?
    ): String {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        val contentType = header("Content-Type")
        val form = contentType?.substringBefore(';')?.trim()?.equals("application/x-www-form-urlencoded", true) == true
        if (form && body != null) {
            require(header("Content-Encoding").isNullOrEmpty()) { "OAuth 1 cannot sign a compressed form body" }
            require(body.inMemory != null) { "OAuth 1 form body must be available in memory for signing" }
        }
        val nonceBytes = ByteArray(18).also(oauth1Random::nextBytes)
        return OAuth1Signer.authorization(
            method, uri, contentType, body?.inMemory, auth.consumerKey, auth.consumerSecret, auth.token, auth.tokenSecret,
            auth.signatureMethod, clock.instant().epochSecond, Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)
        )
    }

    private fun jwt(auth: HttpAuth.JwtBearer, asap: Boolean = false): String {
        val key = requireNotNull(auth.key) { "A signing key is required for the JWT bearer" }
        if (asap) validateAsap(auth, key)
        val claims = JwtClaims(
            issuer = auth.issuer,
            subject = auth.subject,
            audience = auth.audience,
            expiration = auth.expiresInSeconds?.let { JwtTimeSpec(JwtTimeMode.OFFSET, it) },
            issuedAt = JwtTimeSpec(JwtTimeMode.OFFSET, 0),
            jwtId = if (asap) java.util.UUID.randomUUID().toString() else null,
            customJson = auth.customClaimsJson
        )
        val request = JwtCreateRequest(
            mode = JwtMode.SIGNED,
            claims = claims,
            signAlgorithm = auth.signAlgorithm,
            keyId = auth.keyId,
            nowEpochSeconds = clock.instant().epochSecond
        )
        return try {
            JwtService().create(request, key, null)
        } catch (e: Exception) {
            throw IllegalArgumentException("The JWT bearer could not be generated: ${e.message}", e)
        }
    }

    private fun validateAsap(auth: HttpAuth.JwtBearer, key: KeyMaterial) {
        require(auth.signAlgorithm in setOf("RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES256K", "ES384", "ES512", "EdDSA")) {
            "ASAP requires an asymmetric signing algorithm"
        }
        require(key is KeyMaterial.PrivateOnly || key is KeyMaterial.Pair || key is KeyMaterial.Certificate && key.privateKey != null) {
            "ASAP requires a private signing key"
        }
        val issuer = auth.issuer?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("ASAP issuer is required")
        val kid = auth.keyId.orEmpty()
        require(kid.startsWith("$issuer/") && kid.matches(Regex("^[A-Za-z0-9_.+/-]+$")) &&
            kid.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "ASAP key ID must start with the issuer and contain valid path segments" }
        require(auth.audience.isNotEmpty() && auth.audience.all { it.isNotBlank() }) { "ASAP audience is required" }
        require(auth.expiresInSeconds != null && auth.expiresInSeconds in 1..3600) { "ASAP expiry must be between 1 and 3600 seconds" }
        auth.customClaimsJson?.takeIf { it.isNotBlank() }?.let { text ->
            val claims = try {
                HttpModelJson.mapper.readTree(text)
            } catch (e: com.fasterxml.jackson.core.JsonProcessingException) {
                throw IllegalArgumentException("ASAP custom claims must be a JSON object", e)
            }
            require(claims != null && claims.isObject) { "ASAP custom claims must be a JSON object" }
            require(listOf("iss", "aud", "sub", "iat", "exp", "jti").none(claims::has)) {
                "ASAP standard claims must be set using the dedicated fields"
            }
        }
    }

    private fun applyCookies(
        resolved: HttpRequestModel,
        uri: URI,
        headers: MutableMap<String, String>,
        gatewaySession: OAuthGatewaySession?
    ) {
        val merged = linkedMapOf<String, String>()
        headers["Cookie"]?.let { merged.putAll(parseCookieHeader(it)) }
        if (resolved.options.useCookieJar) {
            cookieJar.headerFor(uri)?.let { merged.putAll(parseCookieHeader(it)) }
        }
        resolved.cookies.filter { it.enabled && it.name.isNotBlank() }.forEach { merged[it.name] = it.value }
        if (gatewaySession?.appliesTo(uri) == true) merged.putAll(parseCookieHeader(gatewaySession.headerFor(uri)))
        if (merged.isNotEmpty()) headers["Cookie"] = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun parseCookieHeader(value: String): Map<String, String> =
        value.split(';').map { it.trim() }.filter { it.contains('=') }
            .associate { it.substringBefore('=') to it.substringAfter('=') }

    fun buildUri(model: HttpRequestModel): URI {
        val query = model.query.filter { it.enabled && it.name.isNotBlank() }.joinToString("&") {
            URLEncoder.encode(it.name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
        }
        val url = model.url.trim()
        if (query.isEmpty()) return URI.create(url)
        val fragmentAt = url.indexOf('#')
        val base = if (fragmentAt >= 0) url.substring(0, fragmentAt) else url
        val fragment = if (fragmentAt >= 0) url.substring(fragmentAt) else ""
        val separator = when {
            !base.contains('?') -> "?"
            base.endsWith("?") || base.endsWith("&") -> ""
            else -> "&"
        }
        return URI.create(base + separator + query + fragment)
    }

    private fun appendQuery(uri: URI, name: String, value: String): URI {
        val pair = URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)
        val text = uri.toString()
        val fragmentAt = text.indexOf('#')
        val base = if (fragmentAt >= 0) text.substring(0, fragmentAt) else text
        val fragment = if (fragmentAt >= 0) text.substring(fragmentAt) else ""
        val separator = when {
            !base.contains('?') -> "?"
            base.endsWith("?") || base.endsWith("&") -> ""
            else -> "&"
        }
        return URI.create(base + separator + pair + fragment)
    }

    private fun classify(e: HttpCoreException, cancel: CancellationToken): HttpFailure {
        val chain = generateSequence<Throwable>(e) { it.cause }.toList()
        val stage = when {
            cancel.cancelled || chain.any { it is TransferCancelledException } -> FailureStage.CANCELLED
            e.kind == HttpCoreException.Kind.REFUSED -> FailureStage.REFUSED
            e.kind == HttpCoreException.Kind.REDIRECT -> FailureStage.REDIRECT
            e.kind == HttpCoreException.Kind.SIZE -> FailureStage.SIZE
            e.kind == HttpCoreException.Kind.TIMEOUT -> FailureStage.TIMEOUT
            chain.any { it is UnknownHostException || it is java.nio.channels.UnresolvedAddressException } -> FailureStage.DNS
            chain.any { it is SSLException } -> FailureStage.TLS
            chain.any { it is ConnectException || it is NoRouteToHostException } -> FailureStage.CONNECT
            else -> FailureStage.IO
        }
        val root = chain.last()
        val cause = if (root !== e) "${root.javaClass.simpleName}: ${root.message.orEmpty()}" else null
        return HttpFailure(stage, e.message.orEmpty(), cause)
    }

    private fun runDownload(
        resolved: HttpRequestModel,
        target: Path,
        resume: Boolean,
        validator: String?,
        hook: HttpSafetyHook,
        cancel: CancellationToken,
        listener: TransferListener,
        confirmDeletePartial: () -> Boolean
    ): DownloadResult {
        invalidReason(resolved)?.let {
            return DownloadResult(null, target, 0, null, false, false, false, null, HttpFailure(FailureStage.INVALID_REQUEST, it))
        }
        val offset = if (resume && Files.isRegularFile(target)) Files.size(target) else 0L
        val extra = linkedMapOf<String, String>()
        if (offset > 0) {
            extra["Range"] = "bytes=$offset-"
            validator?.let { extra["If-Range"] = it }
        }
        var status: Int? = null
        var responseHeaders: Map<String, List<String>> = emptyMap()
        var total: Long? = null
        var written = offset
        var fileStream: OutputStream? = null
        val label = target.displayName()
        try {
            val prepared = prepare(resolved, cancel, listener, extra, download = true)
            val core = HttpClientCore(resolved.options.toSettings(resolved.version, resolved.tls, unlimitedBody = true), guard)
            val response = send(core, prepared, resolved, hook) { code, headers ->
                fileStream?.close()
                fileStream = null
                status = code
                responseHeaders = headers
                val contentLength = ResponseEvaluator.header(headers, "Content-Length").firstOrNull()?.toLongOrNull()
                val range = ResponseEvaluator.header(headers, "Content-Range").firstOrNull()?.let(::parseContentRange)
                when {
                    code == HTTP_PARTIAL && offset > 0 -> {
                        if (range == null || range.start != offset) throw IOException("The server returned an unexpected range")
                        total = range.total ?: contentLength?.plus(offset)
                        written = offset
                        openFile(target, append = true, cancel, listener, label, { total }) { written += it }
                    }
                    code in HTTP_OK..HTTP_LAST_SUCCESS -> {
                        total = contentLength
                        written = 0
                        openFile(target, append = false, cancel, listener, label, { total }) { written += it }
                    }
                    else -> OutputStream.nullOutputStream()
                }.also { fileStream = it }
            }
            fileStream?.close()
            fileStream = null
            val code = response.status
            val rangeTotal = ResponseEvaluator.header(response.headers, "Content-Range").firstOrNull()?.let(::parseContentRange)
            val alreadyComplete = code == HTTP_RANGE_NOT_SATISFIABLE && offset > 0 && rangeTotal?.total == offset
            val ok = code in HTTP_OK..HTTP_LAST_SUCCESS || alreadyComplete
            return DownloadResult(
                status = code,
                file = target,
                bytesOnDisk = sizeOf(target),
                totalBytes = total ?: if (alreadyComplete) offset else null,
                completed = ok,
                resumable = false,
                partialDeleted = false,
                validator = validatorOf(response.headers),
                failure = null
            )
        } catch (e: HttpCoreException) {
            closeQuietly(fileStream)
            val failure = classify(e, cancel)
            return interrupted(target, status, total, responseHeaders, failure, confirmDeletePartial)
        } catch (e: IOException) {
            closeQuietly(fileStream)
            val failure = HttpFailure(
                if (cancel.cancelled) FailureStage.CANCELLED else FailureStage.IO,
                e.message ?: e.javaClass.simpleName
            )
            return interrupted(target, status, total, responseHeaders, failure, confirmDeletePartial)
        } catch (e: IllegalArgumentException) {
            closeQuietly(fileStream)
            val failure = HttpFailure(FailureStage.INVALID_REQUEST, e.message ?: "Invalid request")
            return DownloadResult(status, target, sizeOf(target), total, false, false, false, null, failure)
        }
    }

    private fun interrupted(
        target: Path,
        status: Int?,
        total: Long?,
        headers: Map<String, List<String>>,
        failure: HttpFailure,
        confirmDeletePartial: () -> Boolean
    ): DownloadResult {
        val exists = Files.isRegularFile(target)
        val supportsRanges = ResponseEvaluator.header(headers, "Accept-Ranges").any { it.equals("bytes", ignoreCase = true) }
        var deleted = false
        if (failure.stage == FailureStage.CANCELLED && exists && (sizeOf(target) == 0L || confirmDeletePartial())) {
            Files.deleteIfExists(target)
            deleted = true
        }
        val remaining = !deleted && Files.isRegularFile(target)
        return DownloadResult(
            status = status,
            file = target,
            bytesOnDisk = sizeOf(target),
            totalBytes = total,
            completed = false,
            resumable = remaining && supportsRanges,
            partialDeleted = deleted,
            validator = validatorOf(headers),
            failure = failure
        )
    }

    private fun openFile(
        target: Path,
        append: Boolean,
        cancel: CancellationToken,
        listener: TransferListener,
        label: String,
        total: () -> Long?,
        onBytes: (Int) -> Unit
    ): OutputStream {
        target.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val options = if (append) {
            arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)
        } else {
            arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
        }
        val stream = java.io.BufferedOutputStream(Files.newOutputStream(target, *options))
        var done = if (append) Files.size(target) else 0L
        return CancellableOutputStream(stream, cancel) { count ->
            onBytes(count)
            done += count
            listener.onProgress(TransferProgress(TransferDirection.DOWNLOAD, label, done, total() ?: -1))
        }
    }

    private class ContentRange(val start: Long, val total: Long?)

    private fun parseContentRange(value: String): ContentRange? {
        val match = Regex("""bytes\s+(\d+)-(\d+)?/(\d+|\*)""", RegexOption.IGNORE_CASE).find(value)
        if (match != null) return ContentRange(match.groupValues[1].toLong(), match.groupValues[3].toLongOrNull())
        val unsatisfied = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE).find(value) ?: return null
        return ContentRange(0, unsatisfied.groupValues[1].toLong())
    }

    private fun validatorOf(headers: Map<String, List<String>>): String? =
        ResponseEvaluator.header(headers, "ETag").firstOrNull()
            ?: ResponseEvaluator.header(headers, "Last-Modified").firstOrNull()

    private fun sizeOf(path: Path): Long = if (Files.isRegularFile(path)) Files.size(path) else 0L

    private fun closeQuietly(stream: OutputStream?) {
        try {
            stream?.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_OK = 200
        private const val HTTP_PARTIAL = 206
        private const val HTTP_LAST_SUCCESS = 299
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private val RETRY_STATUSES = setOf(502, 503, 504)
        private val RETRYABLE_STAGES = setOf(FailureStage.DNS, FailureStage.CONNECT, FailureStage.TIMEOUT, FailureStage.IO)
    }
}
