package com.sk.devutils.util.http

import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class DigestChallenge(
    val realm: String,
    val nonce: String,
    val opaque: String?,
    val algorithm: String,
    val qopOptions: List<String>
)

object DigestAuth {
    private val PARAMETER = Regex("""(\w+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^,\s]+))""")
    private val random = SecureRandom()

    fun parseChallenge(headerValues: List<String>): DigestChallenge? {
        val value = headerValues.firstOrNull { it.trimStart().startsWith("Digest", ignoreCase = true) } ?: return null
        val parameters = PARAMETER.findAll(value.trimStart().substring(DIGEST_PREFIX.length)).associate { match ->
            val quoted = match.groups[2]?.value
            match.groupValues[1].lowercase(Locale.ROOT) to (quoted?.replace(Regex("""\\(.)"""), "$1") ?: match.groupValues[3])
        }
        val nonce = parameters["nonce"] ?: return null
        return DigestChallenge(
            realm = parameters["realm"].orEmpty(),
            nonce = nonce,
            opaque = parameters["opaque"],
            algorithm = parameters["algorithm"] ?: "MD5",
            qopOptions = parameters["qop"]?.split(',')?.map { it.trim().lowercase(Locale.ROOT) }.orEmpty()
        )
    }

    fun authorize(
        challenge: DigestChallenge,
        username: String,
        password: String,
        method: String,
        uri: URI,
        body: ByteArray? = null,
        nonceCount: Int = 1,
        clientNonce: String = newClientNonce()
    ): String {
        val algorithm = challenge.algorithm.uppercase(Locale.ROOT)
        val session = algorithm.endsWith("-SESS")
        val digestName = digestName(algorithm.removeSuffix("-SESS"))
        fun hash(text: String) = hex(MessageDigest.getInstance(digestName).digest(text.toByteArray(StandardCharsets.UTF_8)))
        val target = (uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
        val qop = when {
            "auth" in challenge.qopOptions -> "auth"
            "auth-int" in challenge.qopOptions -> "auth-int"
            else -> null
        }
        var ha1 = hash("$username:${challenge.realm}:$password")
        if (session) ha1 = hash("$ha1:${challenge.nonce}:$clientNonce")
        val ha2 = if (qop == "auth-int") {
            val bodyHash = hex(MessageDigest.getInstance(digestName).digest(body ?: ByteArray(0)))
            hash("${method.uppercase(Locale.ROOT)}:$target:$bodyHash")
        } else {
            hash("${method.uppercase(Locale.ROOT)}:$target")
        }
        val count = "%08x".format(nonceCount)
        val response = if (qop != null) {
            hash("$ha1:${challenge.nonce}:$count:$clientNonce:$qop:$ha2")
        } else {
            hash("$ha1:${challenge.nonce}:$ha2")
        }
        val parts = mutableListOf(
            "username=\"${quote(username)}\"",
            "realm=\"${quote(challenge.realm)}\"",
            "nonce=\"${challenge.nonce}\"",
            "uri=\"$target\"",
            "algorithm=${challenge.algorithm}",
            "response=\"$response\""
        )
        challenge.opaque?.let { parts += "opaque=\"$it\"" }
        if (qop != null) {
            parts += "qop=$qop"
            parts += "nc=$count"
            parts += "cnonce=\"$clientNonce\""
        }
        return "Digest " + parts.joinToString(", ")
    }

    private fun digestName(algorithm: String): String = when (algorithm) {
        "MD5" -> "MD5"
        "SHA-256" -> "SHA-256"
        "SHA-512-256" -> "SHA-512/256"
        else -> throw IllegalArgumentException("Unsupported Digest algorithm: $algorithm")
    }

    private fun quote(text: String) = text.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun newClientNonce(): String = ByteArray(CLIENT_NONCE_BYTES).also(random::nextBytes).let(::hex)

    private const val DIGEST_PREFIX = "Digest"
    private const val CLIENT_NONCE_BYTES = 8
}

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

object AwsSigV4Signer {
    const val UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD"
    private const val ALGORITHM = "AWS4-HMAC-SHA256"
    private val DATE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)

    fun payloadHash(body: ByteArray?): String =
        if (body == null) UNSIGNED_PAYLOAD else hex(MessageDigest.getInstance("SHA-256").digest(body))

    fun sign(
        method: String,
        uri: URI,
        headers: Map<String, String>,
        payloadHash: String,
        auth: HttpAuth.AwsSigV4,
        now: Instant
    ): Map<String, String> {
        val amzDate = DATE_TIME.format(now)
        val dateStamp = DATE.format(now)
        val signed = sortedMapOf<String, String>()
        signed["host"] = hostHeader(uri)
        signed["x-amz-date"] = amzDate
        signed["x-amz-content-sha256"] = payloadHash
        auth.sessionToken?.takeIf { it.isNotEmpty() }?.let { signed["x-amz-security-token"] = it }
        headers.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.let {
            signed["content-type"] = it.value
        }
        val canonicalHeaders = signed.entries.joinToString("") { "${it.key}:${it.value.trim().replace(Regex("\\s+"), " ")}\n" }
        val signedHeaders = signed.keys.joinToString(";")
        val canonicalRequest = listOf(
            method.uppercase(Locale.ROOT),
            canonicalPath(uri, auth.service),
            canonicalQuery(uri),
            canonicalHeaders,
            signedHeaders,
            payloadHash
        ).joinToString("\n")
        val scope = "$dateStamp/${auth.region}/${auth.service}/aws4_request"
        val stringToSign = listOf(ALGORITHM, amzDate, scope, sha256Hex(canonicalRequest)).joinToString("\n")
        var key = hmac("AWS4${auth.secretKey}".toByteArray(StandardCharsets.UTF_8), dateStamp)
        key = hmac(key, auth.region)
        key = hmac(key, auth.service)
        key = hmac(key, "aws4_request")
        val signature = hex(hmac(key, stringToSign))
        val result = linkedMapOf(
            "Authorization" to "$ALGORITHM Credential=${auth.accessKey}/$scope, SignedHeaders=$signedHeaders, Signature=$signature",
            "X-Amz-Date" to amzDate,
            "X-Amz-Content-Sha256" to payloadHash
        )
        signed["x-amz-security-token"]?.let { result["X-Amz-Security-Token"] = it }
        return result
    }

    private fun hostHeader(uri: URI): String {
        val host = uri.host.lowercase(Locale.ROOT)
        val https = uri.scheme.equals("https", ignoreCase = true)
        val defaultPort = if (https) 443 else 80
        return if (uri.port < 0 || uri.port == defaultPort) host else "$host:${uri.port}"
    }

    private fun canonicalPath(uri: URI, service: String): String {
        val raw = uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/"
        if (service == "s3") return raw
        return raw.split("/").joinToString("/") { segment -> encode(java.net.URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8)) }
    }

    private fun canonicalQuery(uri: URI): String {
        val raw = uri.rawQuery ?: return ""
        return raw.split("&").filter { it.isNotEmpty() }.map { pair ->
            val index = pair.indexOf('=')
            val name = if (index < 0) pair else pair.substring(0, index)
            val value = if (index < 0) "" else pair.substring(index + 1)
            encode(java.net.URLDecoder.decode(name, StandardCharsets.UTF_8)) to
                encode(java.net.URLDecoder.decode(value, StandardCharsets.UTF_8))
        }.sortedWith(compareBy({ it.first }, { it.second })).joinToString("&") { "${it.first}=${it.second}" }
    }

    private fun encode(text: String): String {
        val builder = StringBuilder()
        for (byte in text.toByteArray(StandardCharsets.UTF_8)) {
            val c = byte.toInt().toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') {
                builder.append(c)
            } else {
                builder.append("%%%02X".format(byte))
            }
        }
        return builder.toString()
    }

    private fun sha256Hex(text: String) =
        hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8)))

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
    }
}
