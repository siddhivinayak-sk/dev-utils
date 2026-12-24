package com.sk.devutils.util.http

import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object EdgeGridSigner {
    private val timestampFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HH:mm:ss'+0000'").withZone(ZoneOffset.UTC)

    fun authorization(
        method: String,
        uri: URI,
        headers: Map<String, String>,
        bodyPrefix: ByteArray,
        auth: HttpAuth.EdgeGrid,
        instant: Instant,
        nonce: String
    ): String {
        require(auth.clientToken.isNotBlank() && auth.clientSecret.isNotEmpty() && auth.accessToken.isNotBlank()) {
            "EdgeGrid client token, client secret and access token are required"
        }
        require(listOf(auth.clientToken, auth.accessToken).all { value ->
            value.none { it == ';' || it.code < 33 || it.code == 127 }
        }) { "Invalid EdgeGrid token" }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("EdgeGrid URL has no scheme")
        val authority = uri.rawAuthority ?: throw IllegalArgumentException("EdgeGrid URL has no authority")
        require(uri.userInfo == null) { "EdgeGrid URL must not contain user information" }
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        val headerList = auth.headersToSign.mapNotNull { name ->
            val value = headers.entries.firstOrNull { it.key.equals(name, true) }?.value ?: return@mapNotNull null
            "${name.lowercase(Locale.ROOT)}:${value.trim().replace(Regex("\\s+"), " ")}"
        }.joinToString("\t")
        val timestamp = timestampFormat.format(instant)
        val unsigned = "EG1-HMAC-SHA256 client_token=${auth.clientToken};access_token=${auth.accessToken};timestamp=$timestamp;nonce=$nonce;"
        val bodyHash = if (method.equals("POST", true) && bodyPrefix.isNotEmpty()) {
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bodyPrefix))
        } else ""
        val data = listOf(method.uppercase(Locale.ROOT), scheme, authority, path, headerList, bodyHash, unsigned).joinToString("\t")
        val signingKey = hmac(timestamp, auth.clientSecret)
        return unsigned + "signature=" + hmac(data, signingKey)
    }

    private fun hmac(data: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }
}
