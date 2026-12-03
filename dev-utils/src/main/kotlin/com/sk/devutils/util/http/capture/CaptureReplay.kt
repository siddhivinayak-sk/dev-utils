package com.sk.devutils.util.http.capture

import com.sk.devutils.util.http.ExchangeSource
import com.sk.devutils.util.http.HttpBody
import com.sk.devutils.util.http.HttpExchange
import com.sk.devutils.util.http.HttpExchangeStore
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestExecutor
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpSafetyHook
import java.net.URI
import java.time.Instant
import java.util.Locale

object CaptureReplay {
    private val SKIPPED_HEADERS = setOf(
        "host", "content-length", "connection", "transfer-encoding", "proxy-authorization", "proxy-connection", "keep-alive", "expect"
    )

    fun toRequestModel(exchange: HttpExchange): HttpRequestModel {
        require(exchange.method != "CONNECT") { "A tunnel has no request to send" }
        val headers = exchange.requestHeaders.filterNot { it.name.lowercase(Locale.ROOT) in SKIPPED_HEADERS }
            .map { HttpField(it.name, it.value) }
        val body = exchange.requestBody.takeIf { it.totalSize > 0 && !it.truncated }?.asText()
        val contentType = exchange.header(exchange.requestHeaders, "Content-Type").firstOrNull() ?: "text/plain"
        val target = runCatching { URI(exchange.url) }.getOrNull()
        return HttpRequestModel(
            name = "${exchange.method} ${target?.host ?: exchange.url}",
            method = exchange.method,
            url = exchange.url,
            headers = headers,
            body = if (body != null) HttpBody.Raw(body, contentType) else HttpBody.None
        )
    }

    fun replay(
        exchange: HttpExchange,
        executor: HttpRequestExecutor,
        store: HttpExchangeStore,
        hook: HttpSafetyHook = HttpSafetyHook.DENY
    ): List<HttpExchange> {
        val model = toRequestModel(exchange)
        val started = Instant.now()
        val outcome: HttpOutcome = executor.execute(model, emptyMap(), hook)
        return store.record(model, outcome, emptyMap(), started, ExchangeSource.CAPTURE)
    }
}
