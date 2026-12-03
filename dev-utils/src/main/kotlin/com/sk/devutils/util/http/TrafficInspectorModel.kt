package com.sk.devutils.util.http

import java.net.URI
import java.time.Instant

data class ExchangeFilter(
    val methods: Set<String> = emptySet(),
    val statusClasses: Set<Int> = emptySet(),
    val host: String = "",
    val text: String = ""
) {
    fun matches(ex: HttpExchange): Boolean {
        if (methods.isNotEmpty() && methods.none { it.equals(ex.method, ignoreCase = true) }) return false
        if (statusClasses.isNotEmpty()) {
            val status = ex.status ?: return false
            if (status / CLASS_DIVISOR !in statusClasses) return false
        }
        if (host.isNotBlank() && !ex.host.lower().contains(host.trim().lower())) return false
        if (text.isNotBlank() && !searchable(ex).contains(text.trim().lower())) return false
        return true
    }

    private fun searchable(ex: HttpExchange): String = buildString {
        append(ex.method).append('\n').append(ex.url).append('\n').append(ex.status ?: "").append('\n')
        ex.requestHeaders.forEach { append(it.name).append(": ").append(it.value).append('\n') }
        ex.responseHeaders.forEach { append(it.name).append(": ").append(it.value).append('\n') }
        ex.requestBody.asText()?.let { append(it).append('\n') }
        ex.responseBody.asText()?.let { append(it) }
    }.lower()

    private companion object {
        const val CLASS_DIVISOR = 100
    }
}

data class TrafficRow(
    val id: Long,
    val time: Instant,
    val method: String,
    val url: String,
    val status: String,
    val durationMillis: Long,
    val sizeBytes: Long,
    val source: ExchangeSource
)

data class PhaseRow(val name: String, val millis: Long?) {
    val display: String get() = millis?.let { "$it ms" } ?: NOT_AVAILABLE

    companion object {
        const val NOT_AVAILABLE = "not available"
    }
}

data class CompressionInfo(val compressed: Boolean, val encodings: List<String>, val encodedSize: Long, val decodedSize: Long)

data class ExchangeDetail(
    val requestText: String,
    val responseText: String,
    val tls: TlsDetails?,
    val phases: List<PhaseRow>,
    val compression: CompressionInfo
)

enum class HeaderChange { ADDED, REMOVED, CHANGED, SAME }

data class HeaderDiffRow(val name: String, val change: HeaderChange, val left: String?, val right: String?)

data class ExchangeComparison(
    val leftText: String,
    val rightText: String,
    val requestHeaderDiff: List<HeaderDiffRow>,
    val responseHeaderDiff: List<HeaderDiffRow>
)

class TrafficInspectorModel(val store: HttpExchangeStore = HttpExchangeStore()) {
    var filter: ExchangeFilter = ExchangeFilter()
    var reveal: Boolean = false

    fun visible(): List<HttpExchange> = store.snapshot().filter(filter::matches)

    fun rows(): List<TrafficRow> = visible().map {
        TrafficRow(
            id = it.id,
            time = it.startedAt,
            method = it.method,
            url = displayUrl(it.url),
            status = it.status?.toString() ?: "failed",
            durationMillis = it.durationMillis,
            sizeBytes = it.encodedSize,
            source = it.source
        )
    }

    fun clear() = store.clear()

    fun detail(id: Long): ExchangeDetail? = store.get(id)?.let {
        ExchangeDetail(
            requestText = requestText(it),
            responseText = responseText(it),
            tls = it.tls,
            phases = phases(it),
            compression = CompressionInfo(it.compressed, it.contentEncodings, it.encodedSize, it.decodedSize)
        )
    }

    fun phases(ex: HttpExchange): List<PhaseRow> = listOf(
        PhaseRow("DNS", ex.timing.dnsMillis),
        PhaseRow("Connect", ex.timing.connectMillis),
        PhaseRow("TLS handshake", ex.timing.tlsMillis),
        PhaseRow("Time to first byte", ex.timing.firstByteMillis),
        PhaseRow("Download", ex.timing.downloadMillis)
    )

    fun requestText(ex: HttpExchange): String {
        val target = runCatching {
            val uri = URI(ex.url)
            (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
        }.getOrDefault(ex.url)
        return buildString {
            append(ex.method).append(' ').append(if (reveal) target else displayUrl(target)).append(' ').append(ex.httpVersion).append('\n')
            appendHeaders(ex.requestHeaders)
            append('\n')
            append(bodyText(ex.requestBody))
        }
    }

    fun responseText(ex: HttpExchange): String {
        ex.failure?.let { return "Failed: $it" }
        return buildString {
            append(ex.httpVersion).append(' ').append(ex.status ?: 0).append(' ').append(ex.statusText).append('\n')
            appendHeaders(ex.responseHeaders)
            append('\n')
            append(bodyText(ex.responseBody))
        }
    }

    fun compare(leftId: Long, rightId: Long): ExchangeComparison? {
        val left = store.get(leftId) ?: return null
        val right = store.get(rightId) ?: return null
        return ExchangeComparison(
            leftText = requestText(left) + "\n\n" + responseText(left),
            rightText = requestText(right) + "\n\n" + responseText(right),
            requestHeaderDiff = diffHeaders(left.requestHeaders, right.requestHeaders),
            responseHeaderDiff = diffHeaders(left.responseHeaders, right.responseHeaders)
        )
    }

    fun diffHeaders(left: List<HttpField>, right: List<HttpField>): List<HeaderDiffRow> {
        val l = grouped(left)
        val r = grouped(right)
        val rows = mutableListOf<HeaderDiffRow>()
        for ((key, entry) in l) {
            val other = r[key]
            val change = when {
                other == null -> HeaderChange.REMOVED
                other.second == entry.second -> HeaderChange.SAME
                else -> HeaderChange.CHANGED
            }
            rows += HeaderDiffRow(entry.first, change, shown(entry.first, entry.second), other?.let { shown(it.first, it.second) })
        }
        for ((key, entry) in r) {
            if (key !in l) rows += HeaderDiffRow(entry.first, HeaderChange.ADDED, null, shown(entry.first, entry.second))
        }
        return rows
    }

    fun export(ids: Collection<Long>, includeSecrets: Boolean = false): String {
        val wanted = ids.toSet()
        return HarCodec.export(store.snapshot().filter { it.id in wanted }, includeSecrets)
    }

    fun import(text: String): Int = store.addAll(HarCodec.import(text)).size

    private fun grouped(headers: List<HttpField>): LinkedHashMap<String, Pair<String, String>> {
        val map = LinkedHashMap<String, Pair<String, String>>()
        for (header in headers) {
            val key = header.name.lower()
            val current = map[key]
            map[key] = if (current == null) header.name to header.value else current.first to (current.second + ", " + header.value)
        }
        return map
    }

    private fun shown(name: String, value: String): String =
        if (!reveal && SecretMasker.isSecretHeader(name)) SecretMasker.mask(value) else value

    private fun StringBuilder.appendHeaders(headers: List<HttpField>) {
        headers.forEach { append(it.name).append(": ").append(shown(it.name, it.value)).append('\n') }
    }

    private fun displayUrl(url: String): String =
        if (reveal) url else SecretMasker.maskUrl(url)

    private fun bodyText(body: CappedBody): String {
        val text = body.asText() ?: return "[binary body, ${body.totalSize} bytes]"
        return if (body.truncated) {
            text + "\n[truncated: showing first ${body.bytes.size} of ${body.totalSize} bytes]"
        } else {
            text
        }
    }
}
