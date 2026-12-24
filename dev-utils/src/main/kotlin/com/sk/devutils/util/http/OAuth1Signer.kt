package com.sk.devutils.util.http

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object OAuth1Signer {
    fun authorization(
        method: String,
        uri: URI,
        contentType: String?,
        body: ByteArray?,
        consumerKey: String,
        consumerSecret: String,
        token: String,
        tokenSecret: String,
        signatureMethod: String,
        timestamp: Long,
        nonce: String
    ): String {
        require(consumerKey.isNotBlank()) { "OAuth 1 consumer key is required" }
        val oauth = mutableListOf(
            "oauth_consumer_key" to consumerKey,
            "oauth_nonce" to nonce,
            "oauth_signature_method" to signatureMethod,
            "oauth_timestamp" to timestamp.toString()
        )
        if (token.isNotEmpty()) oauth += "oauth_token" to token
        val params = parseForm(uri.rawQuery.orEmpty()) + if (
            contentType?.substringBefore(';')?.trim()?.equals("application/x-www-form-urlencoded", true) == true && body != null
        ) parseForm(body.toString(StandardCharsets.UTF_8)) else emptyList()
        require(params.none { it.first.startsWith("oauth_") }) { "OAuth 1 protocol parameters must not be repeated in the query or body" }
        val key = "${encode(consumerSecret)}&${encode(tokenSecret)}"
        val signature = when (signatureMethod) {
            "PLAINTEXT" -> key
            "HMAC-SHA1", "HMAC-SHA256" -> {
                val normalized = (params + oauth).map { encode(it.first) to encode(it.second) }
                    .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
                    .joinToString("&") { "${it.first}=${it.second}" }
                val base = listOf(method.uppercase(Locale.ROOT), baseUri(uri), normalized).joinToString("&", transform = ::encode)
                val algorithm = if (signatureMethod == "HMAC-SHA1") "HmacSHA1" else "HmacSHA256"
                val mac = Mac.getInstance(algorithm)
                mac.init(SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), algorithm))
                Base64.getEncoder().encodeToString(mac.doFinal(base.toByteArray(StandardCharsets.UTF_8)))
            }
            else -> throw IllegalArgumentException("Unsupported OAuth 1 signature method: $signatureMethod")
        }
        oauth += "oauth_signature" to signature
        return "OAuth " + oauth.sortedBy { it.first }.joinToString(", ") { "${encode(it.first)}=\"${encode(it.second)}\"" }
    }

    private fun baseUri(uri: URI): String {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("OAuth 1 URL has no scheme")
        val host = uri.host?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("OAuth 1 URL has no host")
        val normalizedHost = if (':' in host && !host.startsWith("[")) "[$host]" else host
        val port = uri.port.takeIf { it >= 0 && !(scheme == "http" && it == 80) && !(scheme == "https" && it == 443) }
        return "$scheme://$normalizedHost${port?.let { ":$it" }.orEmpty()}${uri.rawPath.ifEmpty { "/" }}"
    }

    private fun parseForm(text: String): List<Pair<String, String>> {
        if (text.isEmpty()) return emptyList()
        return text.split('&').map { item ->
            val parts = item.split('=', limit = 2)
            URLDecoder.decode(parts[0], StandardCharsets.UTF_8) to
                URLDecoder.decode(parts.getOrElse(1) { "" }, StandardCharsets.UTF_8)
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
        .replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
}
