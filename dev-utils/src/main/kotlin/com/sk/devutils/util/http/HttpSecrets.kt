package com.sk.devutils.util.http

import java.util.Locale

object SecretMasker {
    const val MASK = "********"

    private val SECRET_HEADERS = setOf(
        "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key", "api-key", "x-auth-token"
    )
    private val SECRET_NAME_HINTS = listOf("token", "key", "secret", "password", "passwd", "signature", "auth")
    private val ALLOWED_PREFIXES = setOf("", "bearer", "basic", "digest", "token")
    private val URL_USER_INFO = Regex("(://[^/@:\\s]+:)[^/@\\s]*@")

    fun mask(value: String): String =
        if (value.isEmpty() || isReferenceOnly(value)) value else MASK

    fun isSecretHeader(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in SECRET_HEADERS

    fun maskHeaders(headers: List<HttpField>): List<HttpField> =
        headers.map { if (isSecretHeader(it.name)) it.copy(value = mask(it.value)) else it }

    fun maskUrl(url: String, extraSecretNames: Set<String> = emptySet()): String {
        val withoutUser = URL_USER_INFO.replace(url, "$1$MASK@")
        val queryStart = withoutUser.indexOf('?')
        if (queryStart < 0) return withoutUser
        val fragmentStart = withoutUser.indexOf('#', queryStart).let { if (it < 0) withoutUser.length else it }
        val extra = extraSecretNames.map { it.lowercase(Locale.ROOT) }.toSet()
        val query = withoutUser.substring(queryStart + 1, fragmentStart).split('&').joinToString("&") { part ->
            val eq = part.indexOf('=')
            if (eq < 0) return@joinToString part
            val rawName = part.substring(0, eq)
            val name = runCatching { java.net.URLDecoder.decode(rawName, Charsets.UTF_8) }.getOrDefault(rawName)
            val value = part.substring(eq + 1)
            if ((looksSecret(name) || name.lowercase(Locale.ROOT) in extra) && value.isNotEmpty()) {
                part.substring(0, eq + 1) + MASK
            } else {
                part
            }
        }
        return withoutUser.substring(0, queryStart + 1) + query + withoutUser.substring(fragmentStart)
    }

    fun mask(model: HttpRequestModel): HttpRequestModel = model.copy(
        url = URL_USER_INFO.replace(model.url, "$1$MASK@"),
        query = model.query.map { if (looksSecret(it.name)) it.copy(value = mask(it.value)) else it },
        headers = maskHeaders(model.headers),
        cookies = model.cookies.map { it.copy(value = mask(it.value)) },
        auth = mask(model.auth),
        body = mask(model.body),
        options = model.options.copy(proxy = mask(model.options.proxy))
    )

    fun mask(auth: HttpAuth): HttpAuth = when (auth) {
        HttpAuth.None -> auth
        is HttpAuth.OAuth2 -> auth
        is HttpAuth.BrowserCookie -> auth.copy(checkUrl = maskUrl(auth.checkUrl))
        is HttpAuth.Basic -> auth.copy(password = mask(auth.password))
        is HttpAuth.Bearer -> auth.copy(token = mask(auth.token))
        is HttpAuth.ApiKey -> auth.copy(value = mask(auth.value))
        is HttpAuth.CustomHeader -> auth.copy(value = mask(auth.value))
        is HttpAuth.Digest -> auth.copy(password = mask(auth.password))
        is HttpAuth.OAuth1 -> auth.copy(
            consumerSecret = mask(auth.consumerSecret), token = mask(auth.token), tokenSecret = mask(auth.tokenSecret)
        )
        is HttpAuth.Hawk -> auth.copy(key = mask(auth.key))
        is HttpAuth.EdgeGrid -> auth.copy(
            clientToken = mask(auth.clientToken), clientSecret = mask(auth.clientSecret), accessToken = mask(auth.accessToken)
        )
        is HttpAuth.AwsSigV4 -> auth.copy(
            secretKey = mask(auth.secretKey),
            sessionToken = auth.sessionToken?.let(::mask)
        )
        is HttpAuth.JwtBearer -> auth.copy(key = null)
        is HttpAuth.Asap -> auth.copy(jwt = auth.jwt.copy(key = null))
    }

    fun mask(environment: HttpEnvironment): HttpEnvironment =
        environment.copy(variables = environment.variables.map { if (it.secret) it.copy(value = mask(it.value)) else it })

    fun mask(set: EnvironmentSet): EnvironmentSet = set.copy(environments = set.environments.map(::mask))

    private fun mask(body: HttpBody): HttpBody = when (body) {
        is HttpBody.Form -> body.copy(fields = body.fields.map { if (looksSecret(it.name)) it.copy(value = mask(it.value)) else it })
        else -> body
    }

    private fun mask(proxy: ProxySetting): ProxySetting =
        if (proxy is ProxySetting.Manual && proxy.password != null) {
            ProxySetting.Manual(proxy.host, proxy.port, proxy.username, MASK.toCharArray(), proxy.noProxyHosts)
        } else {
            proxy
        }

    private fun looksSecret(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return SECRET_NAME_HINTS.any { lower.contains(it) }
    }

    private fun isReferenceOnly(value: String): Boolean {
        if (!value.contains("{{")) return false
        val rest = VariableResolver.REFERENCE.replace(value, "").trim().lowercase(Locale.ROOT)
        return rest in ALLOWED_PREFIXES
    }
}
