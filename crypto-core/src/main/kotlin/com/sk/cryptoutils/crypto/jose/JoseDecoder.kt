package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.util.JSONObjectUtils
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.math.abs

enum class JoseKind { JWS, JWE, UNSECURED_JWT }

enum class JoseSerializationKind { COMPACT, JSON }

data class JoseSegmentInfo(val name: String, val value: String, val byteLength: Int)

data class JoseClaimTime(
    val claim: String,
    val epochSeconds: Long,
    val isoTimestamp: String,
    val relative: String
)

data class JoseDecoding(
    val kind: JoseKind,
    val serialization: JoseSerializationKind,
    val algorithm: String?,
    val encryption: String?,
    val keyId: String?,
    val headerJson: String,
    val payloadText: String?,
    val signatureBase64Url: String?,
    val signatureHex: String?,
    val segments: List<JoseSegmentInfo>,
    val claimTimes: List<JoseClaimTime>,
    val rawSegments: List<String>
)

sealed interface JoseDecodeResult {
    data class Success(val decoding: JoseDecoding) : JoseDecodeResult
    data class Malformed(val segment: String, val reason: String) : JoseDecodeResult
}

class JoseDecoder {

    fun decode(input: String): JoseDecodeResult {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            return JoseDecodeResult.Malformed("input", "The input is empty")
        }
        return try {
            if (trimmed.startsWith("{")) decodeJson(trimmed) else decodeCompact(trimmed)
        } catch (error: SegmentError) {
            JoseDecodeResult.Malformed(error.segment, error.reason)
        }
    }

    fun reEncode(decoding: JoseDecoding): String = when (decoding.serialization) {
        JoseSerializationKind.COMPACT -> decoding.rawSegments.joinToString(".")
        JoseSerializationKind.JSON -> decoding.rawSegments.firstOrNull().orEmpty()
    }

    private fun decodeCompact(input: String): JoseDecodeResult {
        val parts = input.split(".")
        return when (parts.size) {
            5 -> decodeJweCompact(parts)
            3 -> decodeThreePartCompact(parts)
            else -> JoseDecodeResult.Malformed(
                "serialization",
                "Expected 3 segments for a JWS or 5 for a JWE but found ${parts.size}"
            )
        }
    }

    private fun decodeThreePartCompact(parts: List<String>): JoseDecodeResult {
        val header = parseObject("header", decodeBytes("header", parts[0]))
        val algorithm = stringValue(header["alg"])
        val payloadBytes = decodeBytes("payload", parts[1])
        val payloadText = renderPayload(payloadBytes)
        val claimTimes = claimTimesOf(payloadBytes)
        val signatureBytes = decodeBytes("signature", parts[2])
        val unsecured = algorithm == "none"
        val decoding = JoseDecoding(
            kind = if (unsecured) JoseKind.UNSECURED_JWT else JoseKind.JWS,
            serialization = JoseSerializationKind.COMPACT,
            algorithm = algorithm,
            encryption = null,
            keyId = stringValue(header["kid"]),
            headerJson = prettyJson(header),
            payloadText = payloadText,
            signatureBase64Url = parts[2],
            signatureHex = toHex(signatureBytes),
            segments = emptyList(),
            claimTimes = claimTimes,
            rawSegments = parts
        )
        return JoseDecodeResult.Success(decoding)
    }

    private fun decodeJweCompact(parts: List<String>): JoseDecodeResult {
        val header = parseObject("protected header", decodeBytes("protected header", parts[0]))
        val segments = listOf(
            segment("Encrypted Key", parts[1]),
            segment("Initialization Vector", parts[2]),
            segment("Ciphertext", parts[3]),
            segment("Authentication Tag", parts[4])
        )
        val decoding = JoseDecoding(
            kind = JoseKind.JWE,
            serialization = JoseSerializationKind.COMPACT,
            algorithm = stringValue(header["alg"]),
            encryption = stringValue(header["enc"]),
            keyId = stringValue(header["kid"]),
            headerJson = prettyJson(header),
            payloadText = null,
            signatureBase64Url = null,
            signatureHex = null,
            segments = segments,
            claimTimes = emptyList(),
            rawSegments = parts
        )
        return JoseDecodeResult.Success(decoding)
    }

    private fun decodeJson(input: String): JoseDecodeResult {
        val top = parseObject("document", input.toByteArray(StandardCharsets.UTF_8))
        return when {
            top.containsKey("ciphertext") -> decodeJweJson(input, top)
            top.containsKey("payload") -> decodeJwsJson(input, top)
            else -> JoseDecodeResult.Malformed(
                "document",
                "The JSON object is neither a JWS nor a JWE serialization"
            )
        }
    }

    private fun decodeJwsJson(input: String, top: Map<String, Any?>): JoseDecodeResult {
        val entry = firstRecipient(top, "signatures")
        val protectedValue = stringValue(entry["protected"] ?: top["protected"])
            ?: throw SegmentError("protected header", "Missing protected header")
        val header = parseObject("protected header", decodeBytes("protected header", protectedValue))
        val algorithm = stringValue(header["alg"])
        val payloadValue = stringValue(top["payload"])
            ?: throw SegmentError("payload", "Missing payload")
        val payloadBytes = decodeBytes("payload", payloadValue)
        val signatureValue = stringValue(entry["signature"] ?: top["signature"])
            ?: throw SegmentError("signature", "Missing signature")
        val signatureBytes = decodeBytes("signature", signatureValue)
        val decoding = JoseDecoding(
            kind = if (algorithm == "none") JoseKind.UNSECURED_JWT else JoseKind.JWS,
            serialization = JoseSerializationKind.JSON,
            algorithm = algorithm,
            encryption = null,
            keyId = stringValue(header["kid"]),
            headerJson = prettyJson(header),
            payloadText = renderPayload(payloadBytes),
            signatureBase64Url = signatureValue,
            signatureHex = toHex(signatureBytes),
            segments = emptyList(),
            claimTimes = claimTimesOf(payloadBytes),
            rawSegments = listOf(input)
        )
        return JoseDecodeResult.Success(decoding)
    }

    private fun decodeJweJson(input: String, top: Map<String, Any?>): JoseDecodeResult {
        val recipient = firstRecipient(top, "recipients")
        val protectedValue = stringValue(top["protected"])
            ?: throw SegmentError("protected header", "Missing protected header")
        val header = parseObject("protected header", decodeBytes("protected header", protectedValue))
        val encryptedKey = stringValue(recipient["encrypted_key"] ?: top["encrypted_key"]).orEmpty()
        val segments = listOf(
            segment("Encrypted Key", encryptedKey),
            segment("Initialization Vector", stringValue(top["iv"]).orEmpty()),
            segment("Ciphertext", stringValue(top["ciphertext"]).orEmpty()),
            segment("Authentication Tag", stringValue(top["tag"]).orEmpty())
        )
        val decoding = JoseDecoding(
            kind = JoseKind.JWE,
            serialization = JoseSerializationKind.JSON,
            algorithm = stringValue(header["alg"]),
            encryption = stringValue(header["enc"]),
            keyId = stringValue(header["kid"]),
            headerJson = prettyJson(header),
            payloadText = null,
            signatureBase64Url = null,
            signatureHex = null,
            segments = segments,
            claimTimes = emptyList(),
            rawSegments = listOf(input)
        )
        return JoseDecodeResult.Success(decoding)
    }

    private fun firstRecipient(top: Map<String, Any?>, field: String): Map<String, Any?> {
        val list = top[field] as? List<*> ?: return emptyMap()
        val first = list.firstOrNull() as? Map<*, *> ?: return emptyMap()
        return first.entries.associate { (key, value) -> key.toString() to value }
    }

    private fun segment(name: String, value: String): JoseSegmentInfo =
        JoseSegmentInfo(name, value, decodeBytes(name, value).size)

    private fun renderPayload(bytes: ByteArray): String {
        if (bytes.isEmpty()) {
            return ""
        }
        val text = String(bytes, StandardCharsets.UTF_8)
        return runCatching { prettyJson(JSONObjectUtils.parse(text)) }.getOrDefault(text)
    }

    private fun claimTimesOf(bytes: ByteArray): List<JoseClaimTime> {
        if (bytes.isEmpty()) {
            return emptyList()
        }
        val claims = runCatching { JSONObjectUtils.parse(String(bytes, StandardCharsets.UTF_8)) }
            .getOrNull() ?: return emptyList()
        val now = Instant.now().epochSecond
        return TIME_CLAIMS.mapNotNull { name ->
            val seconds = longValue(claims[name])
                ?.takeIf { it in Instant.MIN.epochSecond..Instant.MAX.epochSecond }
                ?: return@mapNotNull null
            JoseClaimTime(name, seconds, isoOf(seconds), relativeOf(name, seconds, now))
        }
    }

    private fun isoOf(seconds: Long): String =
        DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(seconds))

    private fun relativeOf(claim: String, seconds: Long, now: Long): String {
        val delta = seconds - now
        val duration = humanize(delta)
        return when (claim) {
            "exp" -> if (delta < 0) "expired $duration ago" else "expires in $duration"
            "nbf" -> if (delta > 0) "not valid for another $duration" else "valid since $duration ago"
            else -> if (delta > 0) "issued in $duration" else "issued $duration ago"
        }
    }

    private fun humanize(delta: Long): String {
        val seconds = abs(delta)
        return when {
            seconds < 60 -> amount(seconds, "second")
            seconds < 3600 -> amount(seconds / 60, "minute")
            seconds < 86400 -> amount(seconds / 3600, "hour")
            else -> amount(seconds / 86400, "day")
        }
    }

    private fun amount(value: Long, unit: String): String =
        if (value == 1L) "1 $unit" else "$value ${unit}s"

    private fun decodeBytes(name: String, value: String): ByteArray = try {
        BASE64_URL.decode(value)
    } catch (error: IllegalArgumentException) {
        throw SegmentError(name, "The $name is not valid Base64URL")
    }

    private fun parseObject(name: String, bytes: ByteArray): Map<String, Any?> = try {
        JSONObjectUtils.parse(String(bytes, StandardCharsets.UTF_8))
    } catch (error: Exception) {
        throw SegmentError(name, "The $name is not valid JSON")
    }

    private fun prettyJson(value: Any?): String = render(value, 0)

    private fun render(value: Any?, depth: Int): String {
        val pad = INDENT.repeat(depth)
        val childPad = INDENT.repeat(depth + 1)
        return when (value) {
            null -> "null"
            is Map<*, *> -> renderMap(value, pad, childPad, depth)
            is List<*> -> renderList(value, pad, childPad, depth)
            is String -> quote(value)
            is Boolean -> value.toString()
            is Number -> value.toString()
            else -> quote(value.toString())
        }
    }

    private fun renderMap(value: Map<*, *>, pad: String, childPad: String, depth: Int): String {
        if (value.isEmpty()) {
            return "{}"
        }
        return value.entries.joinToString(",\n", "{\n", "\n$pad}") { (key, child) ->
            "$childPad${quote(key.toString())}: ${render(child, depth + 1)}"
        }
    }

    private fun renderList(value: List<*>, pad: String, childPad: String, depth: Int): String {
        if (value.isEmpty()) {
            return "[]"
        }
        return value.joinToString(",\n", "[\n", "\n$pad]") { child ->
            "$childPad${render(child, depth + 1)}"
        }
    }

    private fun quote(value: String): String {
        val builder = StringBuilder(value.length + 2)
        builder.append('"')
        for (character in value) {
            when (character) {
                '"' -> builder.append("\\\"")
                '\\' -> builder.append("\\\\")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                else -> if (character < ' ') builder.append("\\u%04x".format(character.code))
                else builder.append(character)
            }
        }
        builder.append('"')
        return builder.toString()
    }

    private fun toHex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (value in bytes) {
            builder.append(HEX[(value.toInt() shr 4) and 0xF])
            builder.append(HEX[value.toInt() and 0xF])
        }
        return builder.toString()
    }

    private fun stringValue(value: Any?): String? = (value as? String)

    private fun longValue(value: Any?): Long? = (value as? Number)?.toLong()

    private class SegmentError(val segment: String, val reason: String) : Exception()

    companion object {
        private const val INDENT = "  "
        private val HEX = "0123456789abcdef".toCharArray()
        private val BASE64_URL = Base64.getUrlDecoder()
        private val TIME_CLAIMS = listOf("exp", "nbf", "iat")
    }
}
