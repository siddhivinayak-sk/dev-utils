package com.sk.devutils.util.http

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.security.KeyStore
import java.time.Duration
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

sealed interface ProxySetting {
    data object None : ProxySetting
    data object System : ProxySetting
    class Manual(
        val host: String,
        val port: Int,
        val username: String? = null,
        val password: CharArray? = null,
        val noProxyHosts: List<String> = emptyList()
    ) : ProxySetting {
        override fun toString(): String = "Manual(host=$host, port=$port, noProxyHosts=$noProxyHosts)"
    }
}

data class HttpClientSettings(
    val connectTimeout: Duration = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS),
    val requestTimeout: Duration = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS),
    val totalTimeout: Duration = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS),
    val followRedirects: Boolean = true,
    val maxRedirects: Int = DEFAULT_MAX_REDIRECTS,
    val httpsOnlyRedirects: Boolean = false,
    val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
    val proxy: ProxySetting = ProxySetting.None,
    val sslContext: SSLContext? = null,
    val version: HttpClient.Version = HttpClient.Version.HTTP_2,
    val warnOnPlainHttp: Boolean = false,
    val guardPrivateAddresses: Boolean = true
) {
    init {
        require(maxRedirects >= 0) { "maxRedirects must not be negative" }
        require(maxBodyBytes >= 0) { "maxBodyBytes must not be negative" }
        require(!connectTimeout.isNegative && !requestTimeout.isNegative && !totalTimeout.isNegative) {
            "timeouts must not be negative"
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 10L
        const val DEFAULT_MAX_REDIRECTS = 3
        const val DEFAULT_MAX_BODY_BYTES = 5L * 1024 * 1024

        fun sslContextFor(trustStore: KeyStore): SSLContext {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(trustStore)
            val context = SSLContext.getInstance("TLS")
            context.init(null, factory.trustManagers, null)
            return context
        }
    }
}

data class CoreRequest(
    val uri: URI,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: HttpRequest.BodyPublisher? = null,
    val hasCredentials: Boolean = false,
    val redirectSigner: ((CoreRequest) -> CoreRequest)? = null,
    val followRedirects: Boolean = true,
    val exchangeObserver: ((HttpExchange) -> Unit)? = null,
    val requestCapture: CappedBody = CappedBody.EMPTY
)

data class RedirectHop(val uri: URI, val status: Int)

data class CoreResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val finalUri: URI,
    val redirects: List<RedirectHop>,
    val bytesRead: Long,
    val tls: TlsDetails? = null
)

class BufferedResponse(val response: CoreResponse, val body: ByteArray)

sealed interface HttpWarning {
    val uri: URI

    data class PlainHttpCredentials(override val uri: URI) : HttpWarning
    data class PlainHttp(override val uri: URI) : HttpWarning
    data class PrivateAddress(override val uri: URI, val host: String) : HttpWarning
}

fun interface HttpSafetyHook {
    fun confirm(warning: HttpWarning): Boolean

    companion object {
        val DENY = HttpSafetyHook { false }
        val ALLOW = HttpSafetyHook { true }
    }
}

class HttpCoreException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    enum class Kind { REFUSED, REDIRECT, SIZE, TIMEOUT, IO }
}
