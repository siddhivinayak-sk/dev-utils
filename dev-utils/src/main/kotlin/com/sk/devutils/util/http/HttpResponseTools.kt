package com.sk.devutils.util.http

import com.fasterxml.jackson.databind.ObjectMapper
import com.jayway.jsonpath.JsonPath
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

object ContentDecoder {
    class Decoded(val bytes: ByteArray, val undecoded: List<String>)

    fun decode(raw: ByteArray, contentEncoding: List<String>, maxBytes: Long): Decoded {
        var current = raw
        try {
            for (index in contentEncoding.indices.reversed()) {
                current = when (contentEncoding[index].trim().lowercase(Locale.ROOT)) {
                    "", "identity" -> current
                    "gzip", "x-gzip" -> inflate(current, maxBytes) { GZIPInputStream(it) }
                    "deflate" -> inflateDeflate(current, maxBytes)
                    "br" -> inflate(current, maxBytes) { BrotliInputStream(it) }
                    else -> return Decoded(current, contentEncoding.take(index + 1).map { it.trim() })
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw HttpCoreException(HttpCoreException.Kind.IO, "The response body could not be decoded: ${e.message}", e)
        }
        return Decoded(current, emptyList())
    }

    fun compress(data: ByteArray, method: RequestCompression): ByteArray {
        val out = ByteArrayOutputStream()
        when (method) {
            RequestCompression.NONE -> return data
            RequestCompression.GZIP -> java.util.zip.GZIPOutputStream(out).use { it.write(data) }
            RequestCompression.DEFLATE -> java.util.zip.DeflaterOutputStream(out).use { it.write(data) }
        }
        return out.toByteArray()
    }

    private fun inflateDeflate(data: ByteArray, maxBytes: Long): ByteArray = try {
        inflate(data, maxBytes) { InflaterInputStream(it) }
    } catch (e: java.util.zip.ZipException) {
        inflate(data, maxBytes) { InflaterInputStream(it, Inflater(true)) }
    }

    private fun inflate(data: ByteArray, maxBytes: Long, open: (InputStream) -> InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        try {
            open(ByteArrayInputStream(data)).use { stream ->
                val chunk = ByteArray(CHUNK)
                var total = 0L
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw HttpCoreException(HttpCoreException.Kind.SIZE, "The decoded response is larger than $maxBytes bytes")
                    }
                    out.write(chunk, 0, read)
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw e
        } catch (e: IOException) {
            throw HttpCoreException(HttpCoreException.Kind.IO, "The response body could not be decoded: ${e.message}", e)
        }
        return out.toByteArray()
    }

    private const val CHUNK = 8192
}

data class AssertionResult(val description: String, val passed: Boolean, val actual: String? = null)

class ResponseEvaluation(
    val assertions: List<AssertionResult>,
    val extracted: Map<String, String>,
    val extractionErrors: Map<String, String>
)

object ResponseEvaluator {
    private val mapper = ObjectMapper()
    private const val REGEX_TIMEOUT_MILLIS = 5000L

    fun evaluate(
        assertions: List<HttpAssertion>,
        extractions: List<ExtractionRule>,
        status: Int,
        headers: Map<String, List<String>>,
        body: ByteArray
    ): ResponseEvaluation {
        val text = String(body, charsetOf(headers))
        val results = assertions.map { assertion(it, status, headers, text) }
        val extracted = linkedMapOf<String, String>()
        val errors = linkedMapOf<String, String>()
        for (rule in extractions) {
            try {
                extracted[rule.variable] = extract(rule.source, headers, text)
            } catch (e: IllegalArgumentException) {
                errors[rule.variable] = e.message ?: "Extraction failed"
            }
        }
        return ResponseEvaluation(results, extracted, errors)
    }

    fun header(headers: Map<String, List<String>>, name: String): List<String> =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()

    fun charsetOf(headers: Map<String, List<String>>): Charset {
        val type = header(headers, "Content-Type").firstOrNull() ?: return StandardCharsets.UTF_8
        val name = Regex("""charset\s*=\s*"?([^";\s]+)""", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)
        return try {
            if (name != null) Charset.forName(name) else StandardCharsets.UTF_8
        } catch (_: IllegalArgumentException) {
            StandardCharsets.UTF_8
        }
    }

    private fun assertion(assertion: HttpAssertion, status: Int, headers: Map<String, List<String>>, text: String) =
        when (assertion) {
            is HttpAssertion.StatusEquals ->
                AssertionResult("Status equals ${assertion.expected}", status == assertion.expected, status.toString())
            is HttpAssertion.HeaderEquals -> {
                val values = header(headers, assertion.name)
                AssertionResult(
                    "Header ${assertion.name} equals ${assertion.expected}",
                    values.any { it == assertion.expected },
                    values.firstOrNull()
                )
            }
            is HttpAssertion.BodyContains ->
                AssertionResult("Body contains ${assertion.text}", text.contains(assertion.text))
            is HttpAssertion.JsonPathEquals -> {
                val actual = try {
                    jsonPath(text, assertion.path)
                } catch (e: IllegalArgumentException) {
                    null
                }
                AssertionResult("${assertion.path} equals ${assertion.expected}", actual == assertion.expected, actual)
            }
        }

    private fun extract(source: ExtractionSource, headers: Map<String, List<String>>, text: String): String =
        when (source) {
            is ExtractionSource.JsonPathSource -> jsonPath(text, source.expression)
            is ExtractionSource.HeaderSource -> header(headers, source.name).firstOrNull()
                ?: throw IllegalArgumentException("Header ${source.name} is not present")
            is ExtractionSource.RegexSource -> regex(source, text)
        }

    private fun jsonPath(text: String, path: String): String {
        val value: Any? = try {
            JsonPath.parse(text).read<Any?>(path)
        } catch (e: Exception) {
            throw IllegalArgumentException("JSONPath $path did not match: ${e.message}", e)
        }
        return when (value) {
            null -> "null"
            is String -> value
            is Number, is Boolean -> value.toString()
            else -> mapper.writeValueAsString(value)
        }
    }

    private fun regex(source: ExtractionSource.RegexSource, text: String): String {
        val pattern = try {
            Regex(source.pattern)
        } catch (e: java.util.regex.PatternSyntaxException) {
            throw IllegalArgumentException("Invalid regular expression: ${e.description}", e)
        }
        val deadline = System.nanoTime() + REGEX_TIMEOUT_MILLIS * 1_000_000
        val guarded = object : CharSequence {
            override val length get() = text.length
            override fun get(index: Int): Char {
                if (System.nanoTime() > deadline) throw IllegalArgumentException("The regular expression timed out")
                return text[index]
            }
            override fun subSequence(startIndex: Int, endIndex: Int) = text.subSequence(startIndex, endIndex)
            override fun toString() = text
        }
        val match = pattern.find(guarded) ?: throw IllegalArgumentException("The regular expression did not match")
        val group = match.groups.getOrNull(source.group)
            ?: throw IllegalArgumentException("The regular expression has no group ${source.group}")
        return group.value
    }

    private fun MatchGroupCollection.getOrNull(index: Int): MatchGroup? = if (index in 0 until size) get(index) else null
}
