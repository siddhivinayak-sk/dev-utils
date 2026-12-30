package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.net.http.HttpClient
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.time.Duration

enum class HttpVersionChoice(val version: HttpClient.Version) {
    HTTP_1_1(HttpClient.Version.HTTP_1_1),
    HTTP_2(HttpClient.Version.HTTP_2)
}

object HttpMethods {
    val STANDARD: List<String> = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE")
    private const val TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~"

    fun isValid(method: String): Boolean =
        method.isNotEmpty() && method.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in TOKEN_SYMBOLS }
}

data class HttpField(val name: String, val value: String = "", val enabled: Boolean = true)

data class MultipartPart(
    val name: String,
    val text: String? = null,
    val file: Path? = null,
    val fileName: String? = null,
    val contentType: String? = null
)

sealed interface HttpBody {
    data object None : HttpBody
    data class Raw(val text: String, val contentType: String = "text/plain") : HttpBody
    data class Form(val fields: List<HttpField>) : HttpBody
    data class Multipart(val parts: List<MultipartPart>) : HttpBody
    data class Binary(val file: Path, val contentType: String = "application/octet-stream") : HttpBody
    data class GraphQl(
        val query: String,
        val variables: String = "",
        val operationName: String? = null
    ) : HttpBody
}

sealed interface HttpAuth {
    data object None : HttpAuth
    data class OAuth2(val profileId: String) : HttpAuth
    data class BrowserCookie(val checkUrl: String = "") : HttpAuth

    data class Basic(val username: String, val password: String) : HttpAuth {
        override fun toString(): String = "Basic(username=$username)"
    }

    data class Bearer(val token: String) : HttpAuth {
        override fun toString(): String = "Bearer"
    }

    data class ApiKey(val name: String, val value: String, val inQuery: Boolean = false) : HttpAuth {
        override fun toString(): String = "ApiKey(name=$name, inQuery=$inQuery)"
    }

    data class CustomHeader(val name: String, val value: String) : HttpAuth {
        override fun toString(): String = "CustomHeader(name=$name)"
    }

    data class Digest(val username: String, val password: String) : HttpAuth {
        override fun toString(): String = "Digest(username=$username)"
    }

    data class OAuth1(
        val consumerKey: String,
        val consumerSecret: String,
        val token: String = "",
        val tokenSecret: String = "",
        val signatureMethod: String = "HMAC-SHA1"
    ) : HttpAuth {
        override fun toString(): String = "OAuth1(signatureMethod=$signatureMethod)"
    }

    data class Hawk(
        val id: String,
        val key: String,
        val algorithm: String = "sha256",
        val extension: String = "",
        val hashPayload: Boolean = false
    ) : HttpAuth {
        override fun toString(): String = "Hawk(algorithm=$algorithm)"
    }

    data class EdgeGrid(
        val clientToken: String,
        val clientSecret: String,
        val accessToken: String,
        val headersToSign: List<String> = emptyList(),
        val maxBodyBytes: Int = 131072
    ) : HttpAuth {
        override fun toString(): String = "EdgeGrid(headersToSign=$headersToSign, maxBodyBytes=$maxBodyBytes)"
    }

    data class AwsSigV4(
        val accessKey: String,
        val secretKey: String,
        val region: String,
        val service: String,
        val sessionToken: String? = null
    ) : HttpAuth {
        override fun toString(): String = "AwsSigV4(region=$region, service=$service)"
    }

    data class JwtBearer(
        val signAlgorithm: String = "HS256",
        val issuer: String? = null,
        val subject: String? = null,
        val audience: List<String> = emptyList(),
        val expiresInSeconds: Long? = null,
        val customClaimsJson: String? = null,
        val keyId: String? = null,
        val key: KeyMaterial? = null
    ) : HttpAuth {
        override fun toString(): String = "JwtBearer(signAlgorithm=$signAlgorithm, issuer=$issuer)"
    }

    data class Asap(val jwt: JwtBearer) : HttpAuth {
        override fun toString(): String = "Asap(signAlgorithm=${jwt.signAlgorithm}, issuer=${jwt.issuer})"
    }
}

data class TlsOptions(
    val trustStore: KeyStore? = null,
    val clientCertificate: KeyStore? = null,
    val clientCertificatePassword: CharArray? = null,
    val trustAll: Boolean = false
) {
    override fun equals(other: Any?): Boolean =
        other is TlsOptions && trustStore === other.trustStore && clientCertificate === other.clientCertificate &&
            trustAll == other.trustAll &&
            (clientCertificatePassword?.contentEquals(other.clientCertificatePassword ?: CharArray(0))
                ?: (other.clientCertificatePassword == null))

    override fun hashCode(): Int = 31 * trustAll.hashCode() + (trustStore?.hashCode() ?: 0)

    override fun toString(): String =
        "TlsOptions(trustStore=${trustStore != null}, clientCertificate=${clientCertificate != null}, trustAll=$trustAll)"
}

enum class RequestWarning { TRUST_ALL_CERTIFICATES }

enum class RequestCompression(val token: String?) { NONE(null), GZIP("gzip"), DEFLATE("deflate") }

data class RetryPolicy(val count: Int = 0, val delayMillis: Long = 0) {
    init {
        require(count >= 0) { "retry count must not be negative" }
        require(delayMillis >= 0) { "retry delay must not be negative" }
    }
}

data class HttpRequestOptions(
    val followRedirects: Boolean = true,
    val maxRedirects: Int = HttpClientSettings.DEFAULT_MAX_REDIRECTS,
    val httpsOnlyRedirects: Boolean = false,
    val connectTimeoutSeconds: Long = HttpClientSettings.DEFAULT_TIMEOUT_SECONDS,
    val readTimeoutSeconds: Long = HttpClientSettings.DEFAULT_TIMEOUT_SECONDS,
    val totalTimeoutSeconds: Long = DEFAULT_TOTAL_TIMEOUT_SECONDS,
    val proxy: ProxySetting = ProxySetting.None,
    val useCookieJar: Boolean = true,
    val requestCompression: RequestCompression = RequestCompression.NONE,
    val decompressResponse: Boolean = true,
    val retry: RetryPolicy = RetryPolicy(),
    val maxBodyBytes: Long = HttpClientSettings.DEFAULT_MAX_BODY_BYTES,
    val guardPrivateAddresses: Boolean = true
) {
    fun toSettings(version: HttpVersionChoice, tls: TlsOptions, unlimitedBody: Boolean = false): HttpClientSettings =
        HttpClientSettings(
            connectTimeout = Duration.ofSeconds(connectTimeoutSeconds),
            requestTimeout = Duration.ofSeconds(readTimeoutSeconds),
            totalTimeout = Duration.ofSeconds(totalTimeoutSeconds),
            followRedirects = followRedirects,
            maxRedirects = maxRedirects,
            httpsOnlyRedirects = httpsOnlyRedirects,
            maxBodyBytes = if (unlimitedBody) Long.MAX_VALUE else maxBodyBytes,
            proxy = proxy,
            sslContext = TlsContextFactory.build(tls),
            version = version.version,
            guardPrivateAddresses = guardPrivateAddresses
        )

    companion object {
        const val DEFAULT_TOTAL_TIMEOUT_SECONDS = 60L
    }
}

sealed interface ExtractionSource {
    data class JsonPathSource(val expression: String) : ExtractionSource
    data class RegexSource(val pattern: String, val group: Int = 1) : ExtractionSource
    data class HeaderSource(val name: String) : ExtractionSource
}

data class ExtractionRule(val variable: String, val source: ExtractionSource)

sealed interface HttpAssertion {
    data class StatusEquals(val expected: Int) : HttpAssertion
    data class HeaderEquals(val name: String, val expected: String) : HttpAssertion
    data class BodyContains(val text: String) : HttpAssertion
    data class JsonPathEquals(val path: String, val expected: String) : HttpAssertion
}

data class HttpRequestModel(
    val name: String = "",
    val method: String = "GET",
    val url: String = "",
    val query: List<HttpField> = emptyList(),
    val headers: List<HttpField> = emptyList(),
    val auth: HttpAuth = HttpAuth.None,
    val cookies: List<HttpField> = emptyList(),
    val body: HttpBody = HttpBody.None,
    val version: HttpVersionChoice = HttpVersionChoice.HTTP_2,
    val options: HttpRequestOptions = HttpRequestOptions(),
    val tls: TlsOptions = TlsOptions(),
    val extractions: List<ExtractionRule> = emptyList(),
    val assertions: List<HttpAssertion> = emptyList()
) {
    fun warnings(): List<RequestWarning> =
        if (tls.trustAll) listOf(RequestWarning.TRUST_ALL_CERTIFICATES) else emptyList()

    fun carriesCredentials(): Boolean =
        auth !is HttpAuth.None || headers.any { it.enabled && it.name.lowercase() in CREDENTIAL_HEADERS }

    fun transformStrings(f: (String) -> String): HttpRequestModel = copy(
        url = f(url),
        query = query.map { it.transform(f) },
        headers = headers.map { it.transform(f) },
        cookies = cookies.map { it.transform(f) },
        auth = transformAuth(auth, f),
        body = transformBody(body, f),
        assertions = assertions.map { transformAssertion(it, f) }
    )

    private fun HttpField.transform(f: (String) -> String): HttpField =
        if (enabled) copy(name = f(name), value = f(value)) else this

    private fun transformAuth(auth: HttpAuth, f: (String) -> String): HttpAuth = when (auth) {
        HttpAuth.None -> auth
        is HttpAuth.OAuth2 -> auth
        is HttpAuth.BrowserCookie -> auth.copy(checkUrl = f(auth.checkUrl))
        is HttpAuth.Basic -> auth.copy(username = f(auth.username), password = f(auth.password))
        is HttpAuth.Bearer -> auth.copy(token = f(auth.token))
        is HttpAuth.ApiKey -> auth.copy(name = f(auth.name), value = f(auth.value))
        is HttpAuth.CustomHeader -> auth.copy(name = f(auth.name), value = f(auth.value))
        is HttpAuth.Digest -> auth.copy(username = f(auth.username), password = f(auth.password))
        is HttpAuth.OAuth1 -> auth.copy(
            consumerKey = f(auth.consumerKey), consumerSecret = f(auth.consumerSecret),
            token = f(auth.token), tokenSecret = f(auth.tokenSecret)
        )
        is HttpAuth.Hawk -> auth.copy(id = f(auth.id), key = f(auth.key), extension = f(auth.extension))
        is HttpAuth.EdgeGrid -> auth.copy(
            clientToken = f(auth.clientToken), clientSecret = f(auth.clientSecret), accessToken = f(auth.accessToken),
            headersToSign = auth.headersToSign.map(f)
        )
        is HttpAuth.Asap -> auth.copy(jwt = transformJwt(auth.jwt, f))
        is HttpAuth.AwsSigV4 -> auth.copy(
            accessKey = f(auth.accessKey),
            secretKey = f(auth.secretKey),
            region = f(auth.region),
            service = f(auth.service),
            sessionToken = auth.sessionToken?.let(f)
        )
        is HttpAuth.JwtBearer -> transformJwt(auth, f)
    }

    private fun transformJwt(auth: HttpAuth.JwtBearer, f: (String) -> String): HttpAuth.JwtBearer = auth.copy(
        issuer = auth.issuer?.let(f),
        subject = auth.subject?.let(f),
        audience = auth.audience.map(f),
        customClaimsJson = auth.customClaimsJson?.let(f)
    )

    private fun transformBody(body: HttpBody, f: (String) -> String): HttpBody = when (body) {
        HttpBody.None -> body
        is HttpBody.Raw -> body.copy(text = f(body.text))
        is HttpBody.Form -> body.copy(fields = body.fields.map { it.transform(f) })
        is HttpBody.Multipart -> body.copy(
            parts = body.parts.map { part ->
                part.copy(
                    name = f(part.name),
                    text = part.text?.let(f),
                    file = part.file?.let { Paths.get(f(it.toString())) },
                    fileName = part.fileName?.let(f)
                )
            }
        )
        is HttpBody.Binary -> body.copy(file = Paths.get(f(body.file.toString())))
        is HttpBody.GraphQl -> body.copy(query = f(body.query), variables = f(body.variables))
    }

    private fun transformAssertion(assertion: HttpAssertion, f: (String) -> String): HttpAssertion = when (assertion) {
        is HttpAssertion.StatusEquals -> assertion
        is HttpAssertion.HeaderEquals -> assertion.copy(expected = f(assertion.expected))
        is HttpAssertion.BodyContains -> assertion.copy(text = f(assertion.text))
        is HttpAssertion.JsonPathEquals -> assertion.copy(expected = f(assertion.expected))
    }

    companion object {
        val CREDENTIAL_HEADERS = setOf("authorization", "proxy-authorization")
    }
}
