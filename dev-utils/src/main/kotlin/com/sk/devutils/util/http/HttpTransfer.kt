package com.sk.devutils.util.http

import com.fasterxml.jackson.databind.ObjectMapper
import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Enumeration
import java.util.UUID

enum class TransferDirection { UPLOAD, DOWNLOAD }

data class TransferProgress(
    val direction: TransferDirection,
    val label: String,
    val transferred: Long,
    val total: Long
)

fun interface TransferListener {
    fun onProgress(progress: TransferProgress)

    companion object {
        val NONE = TransferListener { }
    }
}

class TransferCancelledException : IOException("The transfer was cancelled")

internal class CancellableOutputStream(
    private val delegate: OutputStream,
    private val cancel: CancellationToken,
    private val onWrite: (Int) -> Unit = {}
) : OutputStream() {
    override fun write(b: Int) {
        check()
        delegate.write(b)
        onWrite(1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        check()
        delegate.write(b, off, len)
        onWrite(len)
    }

    override fun flush() = delegate.flush()
    override fun close() = delegate.close()

    private fun check() {
        if (cancel.cancelled) throw TransferCancelledException()
    }
}

private class TrackedInputStream(
    private val delegate: InputStream,
    private val label: String,
    private val total: Long,
    private val cancel: CancellationToken,
    private val listener: TransferListener
) : InputStream() {
    private var sent = 0L

    override fun read(): Int {
        check()
        val value = delegate.read()
        if (value >= 0) advance(1)
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        check()
        val count = delegate.read(b, off, len)
        if (count > 0) advance(count)
        return count
    }

    override fun close() = delegate.close()

    private fun advance(count: Int) {
        sent += count
        listener.onProgress(TransferProgress(TransferDirection.UPLOAD, label, sent, total))
    }

    private fun check() {
        if (cancel.cancelled) throw TransferCancelledException()
    }
}

class PreparedBody(
    val contentType: String?,
    val length: Long,
    val inMemory: ByteArray?,
    val open: () -> InputStream
) {
    fun publisher(): HttpRequest.BodyPublisher = when {
        length == 0L -> HttpRequest.BodyPublishers.noBody()
        inMemory != null -> HttpRequest.BodyPublishers.ofByteArray(inMemory)
        else -> HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream { open() }, length)
    }

    fun bytes(): ByteArray = inMemory ?: open().use { it.readAllBytes() }
}

object GraphQlIntrospection {
    const val QUERY: String =
        "query IntrospectionQuery { __schema { queryType { name } mutationType { name } subscriptionType { name } " +
            "types { kind name description fields(includeDeprecated: true) { name description " +
            "args { name type { ...TypeRef } defaultValue } type { ...TypeRef } isDeprecated deprecationReason } " +
            "inputFields { name type { ...TypeRef } defaultValue } interfaces { ...TypeRef } " +
            "enumValues(includeDeprecated: true) { name description isDeprecated deprecationReason } " +
            "possibleTypes { ...TypeRef } } " +
            "directives { name description locations args { name type { ...TypeRef } defaultValue } } } } " +
            "fragment TypeRef on __Type { kind name ofType { kind name ofType { kind name ofType { kind name " +
            "ofType { kind name ofType { kind name ofType { kind name ofType { kind name } } } } } } } }"

    fun request(base: HttpRequestModel): HttpRequestModel =
        base.copy(method = "POST", body = HttpBody.GraphQl(QUERY, "", "IntrospectionQuery"))
}

internal object HttpBodyFactory {
    private val mapper = ObjectMapper()

    fun prepare(body: HttpBody, cancel: CancellationToken, listener: TransferListener): PreparedBody? = when (body) {
        HttpBody.None -> null
        is HttpBody.Raw -> memory(body.text.toByteArray(StandardCharsets.UTF_8), body.contentType)
        is HttpBody.Form -> memory(form(body).toByteArray(StandardCharsets.UTF_8), "application/x-www-form-urlencoded")
        is HttpBody.GraphQl -> memory(graphql(body).toByteArray(StandardCharsets.UTF_8), "application/json")
        is HttpBody.Binary -> binary(body, cancel, listener)
        is HttpBody.Multipart -> multipart(body, cancel, listener)
    }

    private fun memory(bytes: ByteArray, contentType: String) =
        PreparedBody(contentType, bytes.size.toLong(), bytes) { ByteArrayInputStream(bytes) }

    private fun form(body: HttpBody.Form): String = body.fields.filter { it.enabled }.joinToString("&") {
        URLEncoder.encode(it.name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
    }

    private fun graphql(body: HttpBody.GraphQl): String {
        val node = mapper.createObjectNode()
        node.put("query", body.query)
        if (body.variables.isNotBlank()) {
            val variables = try {
                mapper.readTree(body.variables)
            } catch (e: com.fasterxml.jackson.core.JsonProcessingException) {
                throw IllegalArgumentException("The GraphQL variables are not valid JSON", e)
            }
            node.set<com.fasterxml.jackson.databind.JsonNode>("variables", variables)
        }
        body.operationName?.takeIf { it.isNotBlank() }?.let { node.put("operationName", it) }
        return mapper.writeValueAsString(node)
    }

    private fun binary(body: HttpBody.Binary, cancel: CancellationToken, listener: TransferListener): PreparedBody {
        require(Files.isRegularFile(body.file)) { "The body file does not exist: ${body.file.fileName}" }
        val size = Files.size(body.file)
        val label = body.file.fileName.toString()
        return PreparedBody(body.contentType, size, null) {
            TrackedInputStream(Files.newInputStream(body.file), label, size, cancel, listener)
        }
    }

    private fun multipart(body: HttpBody.Multipart, cancel: CancellationToken, listener: TransferListener): PreparedBody {
        val boundary = "----DevUtilsBoundary" + UUID.randomUUID().toString().replace("-", "")
        val segments = mutableListOf<() -> InputStream>()
        var length = 0L
        fun bytes(text: String) {
            val data = text.toByteArray(StandardCharsets.UTF_8)
            length += data.size
            segments += { ByteArrayInputStream(data) }
        }
        for (part in body.parts) {
            val file = part.file
            if (file == null && part.text == null) continue
            bytes("--$boundary\r\n")
            if (file == null) {
                bytes("Content-Disposition: form-data; name=\"${escape(part.name)}\"\r\n")
                part.contentType?.let { bytes("Content-Type: $it\r\n") }
                bytes("\r\n")
                bytes(part.text.orEmpty())
            } else {
                require(Files.isRegularFile(file)) { "The upload file does not exist: ${file.fileName}" }
                val fileName = part.fileName ?: file.fileName.toString()
                val type = part.contentType ?: Files.probeContentType(file) ?: "application/octet-stream"
                bytes("Content-Disposition: form-data; name=\"${escape(part.name)}\"; filename=\"${escape(fileName)}\"\r\n")
                bytes("Content-Type: $type\r\n\r\n")
                val size = Files.size(file)
                length += size
                segments += { TrackedInputStream(Files.newInputStream(file), fileName, size, cancel, listener) }
            }
            bytes("\r\n")
        }
        bytes("--$boundary--\r\n")
        val open = {
            val iterator = segments.iterator()
            val enumeration = object : Enumeration<InputStream> {
                override fun hasMoreElements() = iterator.hasNext()
                override fun nextElement(): InputStream = iterator.next()()
            }
            java.io.SequenceInputStream(enumeration)
        }
        val inMemory = if (body.parts.none { it.file != null }) open().use { it.readAllBytes() } else null
        return PreparedBody("multipart/form-data; boundary=$boundary", length, inMemory, open)
    }

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\"", "%22").replace("\r", "").replace("\n", "")
}

internal fun Path.displayName(): String = fileName?.toString() ?: toString()
