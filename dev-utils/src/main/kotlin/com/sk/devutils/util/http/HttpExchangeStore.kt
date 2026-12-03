package com.sk.devutils.util.http

import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Locale
import javax.net.ssl.SSLSession

enum class ExchangeSource { HTTP_CLIENT, CAPTURE }

data class TlsCertificate(
    val subject: String,
    val issuer: String,
    val notBefore: String = "",
    val notAfter: String = "",
    val serial: String = ""
)

data class TlsDetails(
    val protocol: String,
    val cipherSuite: String,
    val alpn: String? = null,
    val certificates: List<TlsCertificate> = emptyList()
) {
    fun describe(): String = buildString {
        appendLine("$protocol $cipherSuite ${alpn.orEmpty()}".trimEnd())
        certificates.forEach { appendLine("${it.subject} <- ${it.issuer} (${it.notBefore} - ${it.notAfter})") }
    }.trimEnd()

    companion object {
        private const val HEX_RADIX = 16

        fun of(session: SSLSession, alpn: String?): TlsDetails {
            val peers = runCatching { session.peerCertificates.filterIsInstance<X509Certificate>() }.getOrDefault(emptyList())
            return TlsDetails(
                protocol = session.protocol,
                cipherSuite = session.cipherSuite,
                alpn = alpn?.takeIf { it.isNotEmpty() },
                certificates = peers.map {
                    TlsCertificate(
                        it.subjectX500Principal.name,
                        it.issuerX500Principal.name,
                        it.notBefore.toInstant().toString(),
                        it.notAfter.toInstant().toString(),
                        it.serialNumber.toString(HEX_RADIX)
                    )
                }
            )
        }
    }
}

data class ExchangeTiming(
    val dnsMillis: Long? = null,
    val connectMillis: Long? = null,
    val tlsMillis: Long? = null,
    val firstByteMillis: Long? = null,
    val downloadMillis: Long? = null
)

class CappedBody(val bytes: ByteArray, val totalSize: Long) {
    val truncated: Boolean get() = totalSize > bytes.size

    override fun equals(other: Any?): Boolean =
        other is CappedBody && totalSize == other.totalSize && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + totalSize.hashCode()

    fun capped(limit: Int): CappedBody =
        if (bytes.size <= limit) this else CappedBody(bytes.copyOf(limit), maxOf(totalSize, bytes.size.toLong()))

    fun asText(): String? {
        val trim = if (truncated) 0..MAX_PARTIAL_CHAR_BYTES else 0..0
        for (cut in trim) {
            if (cut > bytes.size) break
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                return decoder.decode(ByteBuffer.wrap(bytes, 0, bytes.size - cut)).toString()
            } catch (_: CharacterCodingException) {
            }
        }
        return null
    }

    companion object {
        private const val MAX_PARTIAL_CHAR_BYTES = 3
        val EMPTY = CappedBody(ByteArray(0), 0)

        fun of(bytes: ByteArray, limit: Int = HttpExchangeStore.BODY_CAP_BYTES): CappedBody =
            CappedBody(bytes, bytes.size.toLong()).capped(limit)
    }
}

data class HttpExchange(
    val id: Long = 0,
    val startedAt: Instant,
    val source: ExchangeSource = ExchangeSource.HTTP_CLIENT,
    val method: String,
    val url: String,
    val httpVersion: String = "HTTP/1.1",
    val requestHeaders: List<HttpField> = emptyList(),
    val requestBody: CappedBody = CappedBody.EMPTY,
    val status: Int? = null,
    val statusText: String = "",
    val responseHeaders: List<HttpField> = emptyList(),
    val responseBody: CappedBody = CappedBody.EMPTY,
    val failure: String? = null,
    val durationMillis: Long = 0,
    val hop: Int = 0,
    val redirect: Boolean = false,
    val tls: TlsDetails? = null,
    val timing: ExchangeTiming = ExchangeTiming(),
    val encodedSize: Long = responseBody.totalSize,
    val decodedSize: Long = responseBody.totalSize,
    val contentEncodings: List<String> = emptyList(),
    val clientAddress: String? = null
) {
    val compressed: Boolean get() = contentEncodings.any { !it.equals("identity", ignoreCase = true) }

    val host: String get() = runCatching { URI(url).host }.getOrNull().orEmpty()

    fun header(headers: List<HttpField>, name: String): List<String> =
        headers.filter { it.name.equals(name, ignoreCase = true) }.map { it.value }

    override fun toString(): String = "HttpExchange(id=$id, $method, status=$status, hop=$hop)"
}

class HttpExchangeStore(
    val capacity: Int = DEFAULT_CAPACITY,
    val bodyCapBytes: Int = BODY_CAP_BYTES,
    val maxTotalBytes: Long = Long.MAX_VALUE
) {
    private val items = ArrayDeque<HttpExchange>()
    private var nextId = 1L
    private var totalBytes = 0L

    init {
        require(capacity > 0) { "The capacity must be positive" }
        require(bodyCapBytes >= 0) { "The body cap must not be negative" }
        require(maxTotalBytes > 0) { "The total size limit must be positive" }
    }

    @Synchronized
    fun add(exchange: HttpExchange): HttpExchange {
        val stored = exchange.copy(
            id = nextId++,
            requestBody = exchange.requestBody.capped(bodyCapBytes),
            responseBody = exchange.responseBody.capped(bodyCapBytes)
        )
        items.addLast(stored)
        totalBytes += storedSize(stored)
        while (items.size > capacity || (items.size > 1 && totalBytes > maxTotalBytes)) {
            totalBytes -= storedSize(items.removeFirst())
        }
        return stored
    }

    @Synchronized
    fun addAll(exchanges: List<HttpExchange>): List<HttpExchange> = exchanges.map(::add)

    @Synchronized
    fun snapshot(): List<HttpExchange> = items.toList()

    @Synchronized
    fun get(id: Long): HttpExchange? = items.firstOrNull { it.id == id }

    @Synchronized
    fun clear() {
        items.clear()
        totalBytes = 0
    }

    @Synchronized
    fun storedBytes(): Long = totalBytes

    private fun storedSize(exchange: HttpExchange): Long =
        exchange.requestBody.bytes.size.toLong() + exchange.responseBody.bytes.size +
            exchange.requestHeaders.sumOf { it.name.length + it.value.length } +
            exchange.responseHeaders.sumOf { it.name.length + it.value.length } + exchange.url.length

    @Synchronized
    fun size(): Int = items.size

    fun record(
        model: HttpRequestModel,
        outcome: HttpOutcome,
        variables: Map<String, String> = emptyMap(),
        startedAt: Instant = Instant.now(),
        source: ExchangeSource = ExchangeSource.HTTP_CLIENT,
        tls: TlsDetails? = null,
        timing: ExchangeTiming = ExchangeTiming()
    ): List<HttpExchange> =
        addAll(ExchangeFactory.build(model, outcome, variables, startedAt, source, tls, timing))

    companion object {
        const val DEFAULT_CAPACITY = 500
        const val BODY_CAP_BYTES = 2 * 1024 * 1024
    }
}

object ExchangeFactory {
    fun build(
        model: HttpRequestModel,
        outcome: HttpOutcome,
        variables: Map<String, String>,
        startedAt: Instant,
        source: ExchangeSource,
        tls: TlsDetails?,
        timing: ExchangeTiming
    ): List<HttpExchange> {
        val resolved = model.resolveWith(variables)
        val requestUrl = requestUrl(resolved)
        val headers = requestHeaders(resolved)
        val body = requestBody(resolved)
        val version = if (resolved.version == HttpVersionChoice.HTTP_2) "HTTP/2" else "HTTP/1.1"
        val base = HttpExchange(
            startedAt = startedAt,
            source = source,
            method = resolved.method,
            url = requestUrl,
            httpVersion = version,
            requestHeaders = headers,
            requestBody = body
        )
        return when (outcome) {
            is HttpOutcome.Failure -> listOf(
                base.copy(failure = "${outcome.failure.stage}: ${outcome.failure.message}")
            )
            is HttpOutcome.Success -> successChain(base, outcome.result, tls, timing)
        }
    }

    private fun successChain(base: HttpExchange, result: HttpResult, tls: TlsDetails?, timing: ExchangeTiming): List<HttpExchange> {
        val chain = mutableListOf<HttpExchange>()
        var url = base.url
        var method = base.method
        var bodyKept = true
        result.redirects.forEachIndexed { index, hop ->
            chain += base.copy(
                method = method,
                url = url,
                requestBody = if (bodyKept) base.requestBody else CappedBody.EMPTY,
                status = hop.status,
                statusText = HttpStatusText.reason(hop.status),
                responseHeaders = listOf(HttpField("Location", hop.uri.toString())),
                hop = index,
                redirect = true
            )
            url = hop.uri.toString()
            val switch = hop.status == SEE_OTHER && method != "HEAD" ||
                (hop.status == MOVED || hop.status == FOUND) && method == "POST"
            if (switch) {
                method = "GET"
                bodyKept = false
            }
        }
        val encodings = result.header("Content-Encoding").flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        chain += base.copy(
            method = method,
            url = if (result.redirects.isEmpty()) base.url else result.finalUri.toString(),
            requestBody = if (bodyKept) base.requestBody else CappedBody.EMPTY,
            status = result.status,
            statusText = result.reason,
            responseHeaders = result.headers.flatMap { (name, values) -> values.map { HttpField(name, it) } },
            responseBody = CappedBody.of(result.body),
            durationMillis = result.elapsedMillis,
            hop = result.redirects.size,
            tls = tls ?: result.tls,
            timing = timing,
            encodedSize = result.rawSize.toLong(),
            decodedSize = result.decodedSize.toLong(),
            contentEncodings = encodings
        )
        return chain
    }

    private fun requestUrl(model: HttpRequestModel): String {
        val params = model.query.filter { it.enabled && it.name.isNotBlank() }.map { it.name to it.value }.toMutableList()
        val auth = model.auth
        if (auth is HttpAuth.ApiKey && auth.inQuery && auth.name.isNotBlank()) params += auth.name to auth.value
        val query = params.joinToString("&") { (name, value) ->
            URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)
        }
        val url = model.url.trim()
        if (query.isEmpty()) return url
        val separator = when {
            !url.contains('?') -> "?"
            url.endsWith("?") || url.endsWith("&") -> ""
            else -> "&"
        }
        return url + separator + query
    }

    private fun requestHeaders(model: HttpRequestModel): List<HttpField> {
        val list = model.headers.filter { it.enabled && it.name.isNotBlank() }
            .map { HttpField(it.name.trim(), it.value) }.toMutableList()
        val cookies = model.cookies.filter { it.enabled && it.name.isNotBlank() }
        if (cookies.isNotEmpty()) list += HttpField("Cookie", cookies.joinToString("; ") { "${it.name}=${it.value}" })
        when (val auth = model.auth) {
            is HttpAuth.Basic -> list += HttpField(
                "Authorization",
                "Basic " + java.util.Base64.getEncoder().encodeToString("${auth.username}:${auth.password}".toByteArray())
            )
            is HttpAuth.Bearer -> list += HttpField("Authorization", "Bearer ${auth.token}")
            is HttpAuth.ApiKey -> if (!auth.inQuery) list += HttpField(auth.name, auth.value)
            is HttpAuth.CustomHeader -> list += HttpField(auth.name, auth.value)
            else -> Unit
        }
        return list
    }

    private fun requestBody(model: HttpRequestModel): CappedBody = when (val body = model.body) {
        is HttpBody.Raw -> CappedBody.of(body.text.toByteArray(StandardCharsets.UTF_8))
        is HttpBody.Form -> CappedBody.of(
            body.fields.filter { it.enabled && it.name.isNotBlank() }.joinToString("&") {
                URLEncoder.encode(it.name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
            }.toByteArray(StandardCharsets.UTF_8)
        )
        is HttpBody.GraphQl -> {
            val node = HttpModelJson.mapper.createObjectNode()
            node.put("query", body.query)
            if (body.variables.isNotBlank()) node.put("variables", body.variables)
            body.operationName?.let { node.put("operationName", it) }
            CappedBody.of(node.toString().toByteArray(StandardCharsets.UTF_8))
        }
        else -> CappedBody.EMPTY
    }

    private const val SEE_OTHER = 303
    private const val MOVED = 301
    private const val FOUND = 302
}

internal fun String.lower(): String = lowercase(Locale.ROOT)
