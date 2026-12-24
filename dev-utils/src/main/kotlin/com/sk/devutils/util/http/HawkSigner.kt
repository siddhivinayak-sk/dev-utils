package com.sk.devutils.util.http

import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object HawkSigner {
    fun authorization(
        method: String,
        uri: URI,
        auth: HttpAuth.Hawk,
        timestamp: Long,
        nonce: String,
        contentType: String?,
        payload: ByteArray?
    ): String {
        require(auth.id.isNotBlank() && auth.key.isNotEmpty()) { "Hawk ID and key are required" }
        require(auth.id.none { it == '"' || it == '\\' || it.code < 32 || it.code == 127 }) { "Invalid Hawk ID" }
        require(auth.extension.none { it == '\r' || it == '\n' || it.code < 32 || it.code == 127 }) {
            "Invalid Hawk extension"
        }
        val algorithm = when (auth.algorithm.lowercase(Locale.ROOT)) {
            "sha1" -> "SHA-1"
            "sha256" -> "SHA-256"
            else -> throw IllegalArgumentException("Unsupported Hawk algorithm: ${auth.algorithm}")
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: throw IllegalArgumentException("Hawk URL has no host")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val port = if (uri.port >= 0) uri.port else when (scheme) {
            "http" -> 80
            "https" -> 443
            else -> throw IllegalArgumentException("Unsupported Hawk URL scheme: $scheme")
        }
        val resource = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        val hash = if (auth.hashPayload) {
            requireNotNull(payload) { "Hawk payload must be available in memory for hashing" }
            val digest = MessageDigest.getInstance(algorithm)
            digest.update("hawk.1.payload\n${contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)}\n".toByteArray())
            digest.update(payload)
            digest.update('\n'.code.toByte())
            Base64.getEncoder().encodeToString(digest.digest())
        } else ""
        val ext = auth.extension.replace("\\", "\\\\")
        val normalized = "hawk.1.header\n$timestamp\n$nonce\n${method.uppercase(Locale.ROOT)}\n$resource\n$host\n$port\n$hash\n$ext\n"
        val macAlgorithm = if (algorithm == "SHA-1") "HmacSHA1" else "HmacSHA256"
        val mac = Mac.getInstance(macAlgorithm)
        mac.init(SecretKeySpec(auth.key.toByteArray(Charsets.UTF_8), macAlgorithm))
        val signature = Base64.getEncoder().encodeToString(mac.doFinal(normalized.toByteArray(Charsets.UTF_8)))
        return buildString {
            append("Hawk id=\"${auth.id}\", ts=\"$timestamp\", nonce=\"$nonce\"")
            if (hash.isNotEmpty()) append(", hash=\"$hash\"")
            if (auth.extension.isNotEmpty()) append(", ext=\"${auth.extension.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
            append(", mac=\"$signature\"")
        }
    }
}
