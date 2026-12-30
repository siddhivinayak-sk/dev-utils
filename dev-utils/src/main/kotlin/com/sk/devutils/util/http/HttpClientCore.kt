package com.sk.devutils.util.http

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.net.http.WebSocket
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class HttpClientCore(
    private val settings: HttpClientSettings = HttpClientSettings(),
    private val guard: PrivateAddressGuard = PrivateAddressGuard()
) {
    private val client: HttpClient = buildClient(settings)

    fun fetch(request: CoreRequest, hook: HttpSafetyHook = HttpSafetyHook.DENY): BufferedResponse {
        val buffer = ByteArrayOutputStream()
        val response = execute(request, buffer, hook)
        return BufferedResponse(response, buffer.toByteArray())
    }

    fun execute(
        request: CoreRequest,
        sink: OutputStream,
        hook: HttpSafetyHook = HttpSafetyHook.DENY
    ): CoreResponse = execute(request, hook) { _, _ -> sink }

    fun execute(
        request: CoreRequest,
        hook: HttpSafetyHook,
        sinkFor: (Int, Map<String, List<String>>) -> OutputStream
    ): CoreResponse {
        val startedAt = System.nanoTime()
        val totalNanos = settings.totalTimeout.toNanos()
        val approvedHosts = mutableSetOf<String>()
        val hops = mutableListOf<RedirectHop>()
        var current = request

        while (true) {
            val hopStarted = java.time.Instant.now()
            val hopNanos = System.nanoTime()
            val response = try {
                screen(current, approvedHosts, hook)
                val remaining = totalNanos - (System.nanoTime() - startedAt)
                if (remaining <= 0) throw timeout()
                send(current, minOf(Duration.ofNanos(remaining), settings.requestTimeout))
            } catch (failure: HttpCoreException) {
                current.exchangeObserver?.invoke(HttpExchange(
                    startedAt = hopStarted, method = current.method, url = current.uri.toASCIIString(),
                    requestHeaders = current.headers.map { HttpField(it.key, it.value) },
                    requestBody = if (current.body == null) CappedBody.EMPTY else current.requestCapture,
                    failure = failure.message, durationMillis = (System.nanoTime() - hopNanos) / 1_000_000, hop = hops.size
                ))
                throw failure
            }
            val headersNanos = System.nanoTime()
            val status = response.statusCode()
            val location = response.headers().firstValue("Location").orElse(null)
            val follow = status in REDIRECT_STATUSES && location != null && settings.followRedirects && current.followRedirects
            val remainingForBody = totalNanos - (System.nanoTime() - startedAt)
            val sink = try {
                if (follow) OutputStream.nullOutputStream() else sinkFor(status, response.headers().map())
            } catch (e: IOException) {
                closeQuietly(response.body())
                throw HttpCoreException(HttpCoreException.Kind.IO, e.message ?: e.javaClass.simpleName, e)
            }
            val tls = tlsOf(response)
            val capture = current.exchangeObserver?.let { ExchangeOutputStream(sink) }
            val bytes = try {
                if (follow && capture == null) {
                    closeQuietly(response.body())
                    0L
                } else copyBody(response, capture ?: sink, remainingForBody, if (follow) Long.MAX_VALUE else settings.maxBodyBytes)
            } finally {
                if (capture != null) current.exchangeObserver.invoke(HttpExchange(
                    startedAt = hopStarted, method = current.method, url = current.uri.toASCIIString(),
                    httpVersion = if (response.version() == HttpClient.Version.HTTP_2) "HTTP/2" else "HTTP/1.1",
                    requestHeaders = current.headers.map { HttpField(it.key, it.value) },
                    requestBody = if (current.body == null) CappedBody.EMPTY else current.requestCapture,
                    status = status, statusText = HttpStatusText.reason(status),
                    responseHeaders = response.headers().map().flatMap { (name, values) -> values.map { HttpField(name, it) } },
                    responseBody = capture.body(), durationMillis = (System.nanoTime() - hopNanos) / 1_000_000,
                    hop = hops.size, redirect = status in REDIRECT_STATUSES && location != null, tls = tls,
                    timing = ExchangeTiming(firstByteMillis = (headersNanos - hopNanos) / 1_000_000,
                        downloadMillis = (System.nanoTime() - headersNanos) / 1_000_000),
                    contentEncodings = response.headers().allValues("Content-Encoding").flatMap { it.split(',') }
                        .map(String::trim).filter(String::isNotEmpty)
                ))
            }
            if (follow) {
                if (hops.size >= settings.maxRedirects) {
                    throw HttpCoreException(
                        HttpCoreException.Kind.REDIRECT,
                        "More than ${settings.maxRedirects} redirects"
                    )
                }
                val target = redirectTarget(current.uri, location)
                hops += RedirectHop(target, status)
                current = redirected(current, target, status)
                continue
            }
            return CoreResponse(status, response.headers().map(), current.uri, hops.toList(), bytes, tls)
        }
    }

    fun open(request: CoreRequest, hook: HttpSafetyHook = HttpSafetyHook.DENY): HttpResponse<InputStream> {
        screen(request, mutableSetOf(), hook)
        return send(request, settings.requestTimeout)
    }

    fun openWebSocket(
        request: CoreRequest,
        subprotocols: List<String>,
        listener: WebSocket.Listener,
        hook: HttpSafetyHook = HttpSafetyHook.DENY
    ): CompletableFuture<WebSocket> {
        val scheme = request.uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "ws" && scheme != "wss") {
            throw HttpCoreException(HttpCoreException.Kind.REFUSED, "Unsupported URL scheme: ${request.uri.scheme}")
        }
        val httpUri = URI(
            if (scheme == "ws") "http" else "https",
            request.uri.rawAuthority,
            request.uri.rawPath,
            request.uri.rawQuery,
            null
        )
        screen(request.copy(uri = httpUri), mutableSetOf(), hook)
        val builder = client.newWebSocketBuilder().connectTimeout(settings.requestTimeout)
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        if (subprotocols.isNotEmpty()) builder.subprotocols(subprotocols.first(), *subprotocols.drop(1).toTypedArray())
        return builder.buildAsync(request.uri, listener)
    }

    private fun screen(request: CoreRequest, approvedHosts: MutableSet<String>, hook: HttpSafetyHook) {
        val scheme = request.uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            throw HttpCoreException(HttpCoreException.Kind.REFUSED, "Unsupported URL scheme: ${request.uri.scheme}")
        }
        val host = request.uri.host
            ?: throw HttpCoreException(HttpCoreException.Kind.REFUSED, "The URL has no host")
        if (scheme == "http") {
            val warning = when {
                request.hasCredentials -> HttpWarning.PlainHttpCredentials(request.uri)
                settings.warnOnPlainHttp -> HttpWarning.PlainHttp(request.uri)
                else -> null
            }
            if (warning != null && !hook.confirm(warning)) {
                throw HttpCoreException(HttpCoreException.Kind.REFUSED, "Plain HTTP request was not confirmed")
            }
        }
        val key = host.lowercase(Locale.ROOT)
        if (settings.guardPrivateAddresses && key !in approvedHosts) {
            if (guard.isPrivateHost(host) && !hook.confirm(HttpWarning.PrivateAddress(request.uri, host))) {
                throw HttpCoreException(HttpCoreException.Kind.REFUSED, "Request to an internal address was not confirmed")
            }
            approvedHosts += key
        }
    }

    private fun send(request: CoreRequest, timeout: Duration): HttpResponse<InputStream> {
        val builder = HttpRequest.newBuilder(request.uri)
            .timeout(timeout)
            .version(settings.version)
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        builder.method(request.method.uppercase(Locale.ROOT), request.body ?: HttpRequest.BodyPublishers.noBody())
        return try {
            client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: HttpTimeoutException) {
            throw HttpCoreException(HttpCoreException.Kind.TIMEOUT, "The request timed out", e)
        } catch (e: IOException) {
            throw HttpCoreException(HttpCoreException.Kind.IO, e.message ?: e.javaClass.simpleName, e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw HttpCoreException(HttpCoreException.Kind.IO, "The request was interrupted", e)
        }
    }

    private fun tlsOf(response: HttpResponse<*>): TlsDetails? {
        val session = response.sslSession().orElse(null) ?: return null
        val alpn = if (response.version() == HttpClient.Version.HTTP_2) "h2" else "http/1.1"
        return TlsDetails.of(session, alpn)
    }

    private fun redirectTarget(from: URI, location: String): URI {
        val target = try {
            from.resolve(location)
        } catch (e: IllegalArgumentException) {
            throw HttpCoreException(HttpCoreException.Kind.REDIRECT, "Invalid redirect location", e)
        }
        val fromScheme = from.scheme.lowercase(Locale.ROOT)
        val toScheme = target.scheme?.lowercase(Locale.ROOT)
        if (toScheme != "https" && toScheme != "http") {
            throw HttpCoreException(HttpCoreException.Kind.REDIRECT, "Redirect to an unsupported scheme")
        }
        if (toScheme == "http" && (fromScheme == "https" || settings.httpsOnlyRedirects)) {
            throw HttpCoreException(HttpCoreException.Kind.REDIRECT, "Redirect to HTTP is refused")
        }
        return target
    }

    private fun redirected(previous: CoreRequest, target: URI, status: Int): CoreRequest {
        val method = previous.method.uppercase(Locale.ROOT)
        val switchToGet = status == HTTP_SEE_OTHER && method != "HEAD" ||
            (status == HTTP_MOVED_PERMANENTLY || status == HTTP_FOUND) && method == "POST"
        val sameOrigin = sameOrigin(previous.uri, target)
        val headers = previous.headers.filterKeys { name ->
            val lower = name.lowercase(Locale.ROOT)
            (sameOrigin || lower !in SENSITIVE_HEADERS) && (!switchToGet || lower !in BODY_HEADERS)
        }
        val redirected = previous.copy(
            uri = target,
            method = if (switchToGet) "GET" else previous.method,
            headers = headers,
            body = if (switchToGet) null else previous.body,
            hasCredentials = previous.hasCredentials && sameOrigin,
            redirectSigner = if (sameOrigin) previous.redirectSigner else null
        )
        return redirected.redirectSigner?.invoke(redirected) ?: redirected
    }

    private fun sameOrigin(a: URI, b: URI): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            effectivePort(a) == effectivePort(b)

    private fun effectivePort(uri: URI): Int =
        if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", ignoreCase = true)) HTTPS_PORT else HTTP_PORT

    private fun copyBody(response: HttpResponse<InputStream>, sink: OutputStream, remainingNanos: Long,
        max: Long = settings.maxBodyBytes): Long {
        val declared = response.headers().firstValueAsLong("Content-Length")
        if (declared.isPresent && declared.asLong > max) {
            closeQuietly(response.body())
            throw sizeExceeded(max)
        }

        if (remainingNanos <= 0) {
            closeQuietly(response.body())
            throw timeout()
        }
        val expired = AtomicBoolean(false)
        val stream = response.body()
        val watchdog = WATCHDOG.schedule(
            {
                expired.set(true)
                closeQuietly(stream)
            },
            remainingNanos,
            TimeUnit.NANOSECONDS
        )
        var total = 0L
        try {
            val chunk = ByteArray(CHUNK_SIZE)
            while (true) {
                val read = stream.read(chunk)
                if (read < 0) break
                total += read
                if (total > max) throw sizeExceeded(max)
                sink.write(chunk, 0, read)
            }
            return total
        } catch (e: IOException) {
            if (expired.get()) throw timeout()
            throw HttpCoreException(HttpCoreException.Kind.IO, e.message ?: e.javaClass.simpleName, e)
        } finally {
            watchdog.cancel(false)
            closeQuietly(stream)
        }
    }

    private fun sizeExceeded(max: Long) =
        HttpCoreException(HttpCoreException.Kind.SIZE, "The response is larger than $max bytes")

    private class ExchangeOutputStream(private val sink: OutputStream) : OutputStream() {
        private val buffer = ByteArrayOutputStream()
        private var total = 0L
        override fun write(value: Int) {
            sink.write(value)
            if (buffer.size() < HttpExchangeStore.BODY_CAP_BYTES) buffer.write(value)
            total++
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            sink.write(bytes, offset, length)
            buffer.write(bytes, offset, minOf(length, HttpExchangeStore.BODY_CAP_BYTES - buffer.size()))
            total += length
        }
        override fun flush() = sink.flush()
        fun body() = CappedBody(buffer.toByteArray(), total)
    }

    private fun timeout() = HttpCoreException(HttpCoreException.Kind.TIMEOUT, "The request timed out")

    private fun closeQuietly(stream: InputStream) {
        try {
            stream.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val HTTP_MOVED_PERMANENTLY = 301
        private const val HTTP_FOUND = 302
        private const val HTTP_SEE_OTHER = 303
        private const val HTTP_PORT = 80
        private const val HTTPS_PORT = 443
        private const val CHUNK_SIZE = 8192
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val SENSITIVE_HEADERS = setOf("authorization", "cookie", "proxy-authorization")
        private val BODY_HEADERS = setOf("content-type", "content-length", "content-encoding")

        private val WATCHDOG = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "http-core-watchdog").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

        private fun buildClient(settings: HttpClientSettings): HttpClient {
            val builder = HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(settings.version)
            settings.sslContext?.let { builder.sslContext(it) }
            when (val proxy = settings.proxy) {
                ProxySetting.None -> builder.proxy(NO_PROXY_SELECTOR)
                ProxySetting.System -> builder.proxy(ProxySelector.getDefault() ?: NO_PROXY_SELECTOR)
                is ProxySetting.Manual -> {
                    builder.proxy(ManualProxySelector(proxy))
                    val username = proxy.username
                    val password = proxy.password
                    if (username != null && password != null) {
                        builder.authenticator(object : Authenticator() {
                            override fun getPasswordAuthentication(): PasswordAuthentication? =
                                if (requestorType == RequestorType.PROXY) {
                                    PasswordAuthentication(username, password)
                                } else {
                                    null
                                }
                        })
                    }
                }
            }
            return builder.build()
        }

        private val NO_PROXY_SELECTOR = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
    }

    private class ManualProxySelector(private val proxy: ProxySetting.Manual) : ProxySelector() {
        private val address = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port))

        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host?.lowercase(Locale.ROOT)
            val bypass = host != null && proxy.noProxyHosts.any { matches(host, it) }
            return listOf(if (bypass) Proxy.NO_PROXY else address)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit

        private fun matches(host: String, pattern: String): Boolean {
            val entry = pattern.trim().lowercase(Locale.ROOT).removePrefix("*.").removePrefix(".")
            return entry.isNotEmpty() && (host == entry || host.endsWith(".$entry"))
        }
    }
}
