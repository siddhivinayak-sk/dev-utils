package com.sk.devutils.util.http.oauth

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class LoopbackListener(
    port: Int = 0,
    private val path: String = "/callback",
    host: String = "127.0.0.1"
) : AutoCloseable {
    private val callbackHost = host.trim().also {
        require(it.isNotEmpty() && URI_HOST.matches(it)) { "Enter a hostname without a scheme, port or path" }
        require(InetAddress.getAllByName(it).all { address -> address.isLoopbackAddress }) {
            "The callback hostname must resolve only to a loopback address"
        }
    }
    private val result = CompletableFuture<Map<String, String>>()
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName(callbackHost), port), 0)

    val redirectUri: String get() = "http://$callbackHost:${server.address.port}$path"

    init {
        server.createContext("/") { exchange -> handle(exchange) }
        server.start()
    }

    fun await(timeout: Duration = DEFAULT_TIMEOUT): Map<String, String> =
        try {
            result.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw OAuthException(null, "timeout", "No callback arrived within ${timeout.toMinutes()} minutes", e)
        } catch (e: ExecutionException) {
            throw OAuthException(null, "cancelled", e.cause?.message, e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw OAuthException(null, "cancelled", cause = e)
        } finally {
            close()
        }

    override fun close() {
        server.stop(0)
        result.completeExceptionally(IllegalStateException("Authorization listener closed"))
    }

    private fun handle(exchange: HttpExchange) {
        exchange.use {
            if (exchange.requestURI.path != path) {
                respond(exchange, 404, "Not found")
                return
            }
            val values = parse(exchange.requestURI.rawQuery)
            if ("code" !in values && "error" !in values) {
                respond(exchange, 400, "Waiting for an authorization response.")
                return
            }
            respond(exchange, 200, "Authorization response received. You can close this window.")
            result.complete(values)
        }
    }

    private fun respond(exchange: HttpExchange, status: Int, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    companion object {
        val DEFAULT_TIMEOUT: Duration = Duration.ofMinutes(5)
        private val URI_HOST = Regex("[a-zA-Z0-9.-]+")

        fun parse(raw: String?): Map<String, String> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val values = LinkedHashMap<String, String>()
            raw.split('&').forEach { pair ->
                if (pair.isEmpty()) return@forEach
                val eq = pair.indexOf('=')
                val name = decode(if (eq < 0) pair else pair.substring(0, eq))
                values[name] = if (eq < 0) "" else decode(pair.substring(eq + 1))
            }
            return values
        }

        private fun decode(value: String): String = URLDecoder.decode(value, Charsets.UTF_8)
    }
}
