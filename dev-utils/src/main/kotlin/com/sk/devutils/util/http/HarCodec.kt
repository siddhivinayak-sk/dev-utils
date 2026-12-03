package com.sk.devutils.util.http

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64

class HarFormatException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

object HarCodec {
    private val mapper = HttpModelJson.mapper
    private const val VERSION = "1.2"
    private const val UNKNOWN = -1L

    fun export(exchanges: List<HttpExchange>, includeSecrets: Boolean = false): String {
        val root = mapper.createObjectNode()
        val log = root.putObject("log")
        log.put("version", VERSION)
        log.putObject("creator").put("name", "Dev Utils").put("version", "1.1")
        val entries = log.putArray("entries")
        exchanges.forEach { entries.add(entry(it, includeSecrets)) }
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root)
    }

    fun import(text: String): List<HttpExchange> {
        val root = try {
            mapper.readTree(text)
        } catch (e: JsonProcessingException) {
            throw HarFormatException("The file is not valid JSON: ${e.originalMessage}", e)
        }
        val log = root?.get("log") ?: throw HarFormatException("The file has no \"log\" object")
        val entries = log.get("entries") as? ArrayNode ?: throw HarFormatException("The HAR log has no \"entries\" array")
        return entries.mapIndexed { index, node -> readEntry(node, index) }
    }

    private fun entry(ex: HttpExchange, includeSecrets: Boolean): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("startedDateTime", ex.startedAt.toString())
        node.put("time", ex.durationMillis)
        val requestHeaders = visible(ex.requestHeaders, includeSecrets)
        val responseHeaders = visible(ex.responseHeaders, includeSecrets)
        val request = node.putObject("request")
        request.put("method", ex.method)
        request.put("url", if (includeSecrets) ex.url else SecretMasker.maskUrl(ex.url))
        request.put("httpVersion", ex.httpVersion)
        request.set<JsonNode>("cookies", cookies(requestHeaders, "Cookie"))
        request.set<JsonNode>("headers", headerArray(requestHeaders))
        request.putArray("queryString")
        request.put("headersSize", UNKNOWN)
        request.put("bodySize", ex.requestBody.totalSize)
        if (ex.requestBody.totalSize > 0 || ex.requestBody.bytes.isNotEmpty()) {
            val post = request.putObject("postData")
            post.put("mimeType", ex.header(ex.requestHeaders, "Content-Type").firstOrNull().orEmpty())
            writeBody(post, ex.requestBody, "_encoding")
        }
        val response = node.putObject("response")
        response.put("status", ex.status ?: 0)
        response.put("statusText", ex.statusText)
        response.put("httpVersion", ex.httpVersion)
        response.set<JsonNode>("cookies", cookies(responseHeaders, "Set-Cookie"))
        response.set<JsonNode>("headers", headerArray(responseHeaders))
        val content = response.putObject("content")
        content.put("size", ex.decodedSize)
        content.put("mimeType", ex.header(ex.responseHeaders, "Content-Type").firstOrNull().orEmpty())
        writeBody(content, ex.responseBody, "encoding")
        response.put("redirectURL", ex.header(ex.responseHeaders, "Location").firstOrNull().orEmpty())
        response.put("headersSize", UNKNOWN)
        response.put("bodySize", ex.encodedSize)
        node.putObject("cache")
        val timings = node.putObject("timings")
        timings.put("blocked", UNKNOWN)
        timings.put("dns", ex.timing.dnsMillis ?: UNKNOWN)
        timings.put("connect", ex.timing.connectMillis ?: UNKNOWN)
        timings.put("ssl", ex.timing.tlsMillis ?: UNKNOWN)
        timings.put("send", 0)
        timings.put("wait", ex.timing.firstByteMillis ?: UNKNOWN)
        timings.put("receive", ex.timing.downloadMillis ?: UNKNOWN)
        node.put("_source", ex.source.name)
        node.put("_hop", ex.hop)
        node.put("_redirect", ex.redirect)
        ex.failure?.let { node.put("_failure", it) }
        val encodings = node.putArray("_contentEncodings")
        ex.contentEncodings.forEach { encodings.add(it) }
        ex.tls?.let { node.set<JsonNode>("_tls", tlsJson(it)) }
        return node
    }

    private fun visible(headers: List<HttpField>, includeSecrets: Boolean): List<HttpField> =
        if (includeSecrets) headers else SecretMasker.maskHeaders(headers)

    private fun headerArray(headers: List<HttpField>): ArrayNode {
        val array = mapper.createArrayNode()
        headers.forEach { array.addObject().put("name", it.name).put("value", it.value) }
        return array
    }

    private fun cookies(headers: List<HttpField>, headerName: String): ArrayNode {
        val array = mapper.createArrayNode()
        headers.filter { it.name.equals(headerName, ignoreCase = true) }.forEach { header ->
            val pairs = if (headerName.equals("Cookie", ignoreCase = true)) header.value.split(';') else listOf(header.value.substringBefore(';'))
            pairs.map { it.trim() }.filter { it.contains('=') }.forEach {
                array.addObject().put("name", it.substringBefore('=')).put("value", it.substringAfter('='))
            }
        }
        return array
    }

    private fun writeBody(target: ObjectNode, body: CappedBody, encodingField: String) {
        val text = body.asText()
        if (text != null) {
            target.put("text", text)
        } else {
            target.put("text", Base64.getEncoder().encodeToString(body.bytes))
            target.put(encodingField, "base64")
        }
        target.put("_totalSize", body.totalSize)
    }

    private fun tlsJson(tls: TlsDetails): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("protocol", tls.protocol)
        node.put("cipherSuite", tls.cipherSuite)
        tls.alpn?.let { node.put("alpn", it) }
        val certs = node.putArray("certificates")
        tls.certificates.forEach {
            certs.addObject().put("subject", it.subject).put("issuer", it.issuer)
                .put("notBefore", it.notBefore).put("notAfter", it.notAfter).put("serial", it.serial)
        }
        return node
    }

    private fun readEntry(node: JsonNode, index: Int): HttpExchange {
        val request = node.get("request") ?: throw HarFormatException("Entry ${index + 1} has no request")
        val response = node.get("response") ?: throw HarFormatException("Entry ${index + 1} has no response")
        val method = text(request, "method")
        val url = text(request, "url")
        if (method.isEmpty() || url.isEmpty()) throw HarFormatException("Entry ${index + 1} has no method or URL")
        val startedAt = try {
            Instant.parse(text(node, "startedDateTime"))
        } catch (_: DateTimeParseException) {
            Instant.EPOCH
        }
        val requestHeaders = readHeaders(request.get("headers"))
        val responseHeaders = readHeaders(response.get("headers"))
        val post = request.get("postData")
        val requestBody = if (post != null) readBody(post, "_encoding", request.path("bodySize")) else CappedBody.EMPTY
        val content = response.get("content")
        val responseBody = if (content != null) readBody(content, "encoding", content.path("size")) else CappedBody.EMPTY
        val rawStatus = response.path("status").asInt(0)
        val failure = node.get("_failure")?.asText()
        val timings = node.get("timings")
        val encodings = (node.get("_contentEncodings") as? ArrayNode)?.map { it.asText() }
            ?: responseHeaders.filter { it.name.equals("Content-Encoding", ignoreCase = true) }
                .flatMap { it.value.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        val decoded = content?.path("size")?.takeIf { it.isNumber && it.asLong() >= 0 }?.asLong() ?: responseBody.totalSize
        val encoded = response.path("bodySize").takeIf { it.isNumber && it.asLong() >= 0 }?.asLong() ?: responseBody.totalSize
        return HttpExchange(
            startedAt = startedAt,
            source = node.get("_source")?.asText()?.let { name -> ExchangeSource.entries.firstOrNull { it.name == name } }
                ?: ExchangeSource.HTTP_CLIENT,
            method = method,
            url = url,
            httpVersion = text(request, "httpVersion").ifEmpty { "HTTP/1.1" },
            requestHeaders = requestHeaders,
            requestBody = requestBody,
            status = if (failure != null && rawStatus == 0) null else rawStatus,
            statusText = text(response, "statusText"),
            responseHeaders = responseHeaders,
            responseBody = responseBody,
            failure = failure,
            durationMillis = node.path("time").asLong(0).coerceAtLeast(0),
            hop = node.path("_hop").asInt(0),
            redirect = node.path("_redirect").asBoolean(false),
            tls = node.get("_tls")?.let(::readTls),
            timing = ExchangeTiming(
                dnsMillis = phase(timings, "dns"),
                connectMillis = phase(timings, "connect"),
                tlsMillis = phase(timings, "ssl"),
                firstByteMillis = phase(timings, "wait"),
                downloadMillis = phase(timings, "receive")
            ),
            encodedSize = encoded,
            decodedSize = decoded,
            contentEncodings = encodings
        )
    }

    private fun phase(timings: JsonNode?, name: String): Long? =
        timings?.get(name)?.takeIf { it.isNumber && it.asLong() >= 0 }?.asLong()

    private fun readHeaders(node: JsonNode?): List<HttpField> =
        (node as? ArrayNode)?.map { HttpField(text(it, "name"), text(it, "value")) } ?: emptyList()

    private fun readBody(node: JsonNode, encodingField: String, sizeNode: JsonNode): CappedBody {
        val text = node.get("text")?.asText() ?: ""
        val bytes = try {
            if (node.get(encodingField)?.asText().equals("base64", ignoreCase = true)) {
                Base64.getDecoder().decode(text)
            } else {
                text.toByteArray(Charsets.UTF_8)
            }
        } catch (e: IllegalArgumentException) {
            throw HarFormatException("A body is not valid Base64", e)
        }
        val declared = node.get("_totalSize")?.takeIf { it.isNumber }?.asLong()
            ?: sizeNode.takeIf { it.isNumber }?.asLong()
            ?: bytes.size.toLong()
        return CappedBody(bytes, maxOf(declared, bytes.size.toLong()))
    }

    private fun readTls(node: JsonNode): TlsDetails = TlsDetails(
        protocol = text(node, "protocol"),
        cipherSuite = text(node, "cipherSuite"),
        alpn = node.get("alpn")?.asText(),
        certificates = (node.get("certificates") as? ArrayNode)?.map {
            TlsCertificate(
                text(it, "subject"), text(it, "issuer"), text(it, "notBefore"), text(it, "notAfter"), text(it, "serial")
            )
        } ?: emptyList()
    )

    private fun text(node: JsonNode, name: String): String = node.get(name)?.takeIf { !it.isNull }?.asText() ?: ""
}
