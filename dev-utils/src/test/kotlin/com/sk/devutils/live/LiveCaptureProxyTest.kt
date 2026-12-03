package com.sk.devutils.live

import com.sk.devutils.util.http.SecretMasker
import com.sk.devutils.util.http.TrafficInspectorModel
import com.sk.devutils.util.http.capture.BypassList
import com.sk.devutils.util.http.capture.CaptureProxyConfig
import com.sk.devutils.util.http.capture.CaptureProxyServer
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.net.ssl.SSLContext
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveCaptureProxyTest {
    private val closeables = mutableListOf<() -> Unit>()
    private val temp: Path = Files.createTempDirectory("live-proxy")

    @AfterTest
    fun tearDown() {
        closeables.reversed().forEach { runCatching(it) }
        temp.toFile().deleteRecursively()
    }

    private fun HttpExchange.respond(status: Int, body: String, extra: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        extra.forEach { (name, value) -> responseHeaders.add(name, value) }
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun plainOrigin(): HttpServer {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { it.respond(200, "plain-origin", mapOf("Set-Cookie" to "sid=$SET_COOKIE; Path=/")) }
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    private fun secureOrigin(serverCa: InterceptionCa): HttpsServer {
        val server = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.httpsConfigurator = HttpsConfigurator(serverCa.leafContext("localhost"))
        server.createContext("/") { it.respond(200, "secure-origin") }
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    private fun startProxy(config: CaptureProxyConfig = CaptureProxyConfig(), ca: InterceptionCa? = null): CaptureProxyServer {
        val proxy = CaptureProxyServer(config.copy(port = 0, legalNoticeAcknowledged = true), ca)
        proxy.start()
        closeables += { proxy.stop() }
        return proxy
    }

    private fun proxied(proxy: CaptureProxyServer, trust: SSLContext? = null): HttpClient {
        val builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(ProxySelector.of(InetSocketAddress("127.0.0.1", proxy.port)))
        trust?.let { builder.sslContext(it) }
        return builder.build()
    }

    private fun get(client: HttpClient, url: String, vararg headers: Pair<String, String>): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI(url))
        headers.forEach { (name, value) -> builder.header(name, value) }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `plain HTTP through the proxy is recorded and secrets are masked in views and exports`() {
        val origin = plainOrigin()
        val proxy = startProxy()
        val url = "http://127.0.0.1:${origin.address.port}/data?api_key=$QUERY_KEY&page=2"

        val response = get(proxied(proxy), url, "Authorization" to "Bearer $BEARER", "Cookie" to "session=$COOKIE")

        assertEquals(200, response.statusCode())
        assertEquals("plain-origin", response.body())
        awaitTrue { proxy.store.size() == 1 }
        val exchange = proxy.store.snapshot().single()
        assertEquals("GET", exchange.method)
        assertEquals(200, exchange.status)
        assertEquals("plain-origin", exchange.responseBody.asText())
        assertContains(exchange.requestHeaders.map { it.value }, "Bearer $BEARER")
        val model = TrafficInspectorModel(proxy.store)
        val shown = model.requestText(exchange) + model.responseText(exchange) + model.rows().single().url
        val exported = model.export(listOf(exchange.id))
        SECRETS.forEach {
            assertFalse(shown.contains(it), "view leaks $it")
            assertFalse(exported.contains(it), "masked HAR leaks $it")
        }
        assertContains(shown, SecretMasker.MASK)
        assertContains(shown, "page=2")
        val revealed = model.export(listOf(exchange.id), includeSecrets = true)
        SECRETS.forEach { assertContains(revealed, it) }
        LiveSupport.report("proxy-local", "plain HTTP via JDK client recorded; Authorization, Cookie, Set-Cookie and api_key masked in view and HAR")
    }

    @Test
    fun `CONNECT tunnel records byte counts only and the bypass list keeps a host out of interception`() {
        val serverCa = LiveSupport.newCa(temp, "server-ca")
        val interceptionCa = LiveSupport.newCa(temp, "interception-ca")
        val origin = secureOrigin(serverCa)
        val proxy = startProxy(
            CaptureProxyConfig(interceptHttps = true, interceptionConfirmed = true, bypass = BypassList(listOf("localhost"))),
            interceptionCa
        )
        val client = proxied(proxy, LiveSupport.sslContextTrusting(serverCa.certificate()!!))

        val response = get(client, "https://localhost:${origin.address.port}/")

        assertEquals("secure-origin", response.body())
        assertTrue(proxy.interceptionActive)
        proxy.stop()
        awaitTrue { proxy.store.size() == 1 }
        val tunnel = proxy.store.snapshot().single()
        assertEquals("CONNECT", tunnel.method)
        assertTrue(tunnel.requestBody.totalSize > 0 && tunnel.responseBody.totalSize > 0)
        assertEquals(0, tunnel.responseBody.bytes.size)
        assertNull(tunnel.status)
        LiveSupport.report("proxy-local", "CONNECT tunnel to a bypassed host: client saw the real server certificate, exchange has ${tunnel.requestBody.totalSize}/${tunnel.responseBody.totalSize} bytes and no content")
    }

    @Test
    fun `HTTPS interception with the generated CA records the decrypted exchange`() {
        val serverCa = LiveSupport.newCa(temp, "server-ca")
        val interceptionCa = LiveSupport.newCa(temp, "interception-ca")
        val origin = secureOrigin(serverCa)
        val proxy = startProxy(interceptingConfig(serverCa), interceptionCa)
        val client = proxied(proxy, LiveSupport.sslContextTrusting(interceptionCa.certificate()!!))
        val url = "https://localhost:${origin.address.port}/inspect?token=$QUERY_KEY"

        val response = get(client, url, "Authorization" to "Bearer $BEARER")

        assertEquals("secure-origin", response.body())
        awaitTrue { proxy.store.size() == 1 }
        val exchange = proxy.store.snapshot().single()
        assertEquals(url, exchange.url)
        assertEquals("secure-origin", exchange.responseBody.asText())
        assertTrue(assertNotNull(exchange.tls).protocol.startsWith("TLS"))
        val model = TrafficInspectorModel(proxy.store)
        assertFalse(model.requestText(exchange).contains(BEARER))
        assertFalse(model.rows().single().url.contains(QUERY_KEY))

        val untrusting = proxied(proxy, SSLContext.getDefault())
        assertFailsWith<Exception> { get(untrusting, url) }
        awaitTrue { "localhost" in proxy.rejectedHosts() }
        LiveSupport.report("proxy-local", "HTTPS interception: decrypted GET recorded with upstream TLS ${exchange.tls.protocol}; client without the CA was rejected and listed")
    }

    @Test
    fun `curl through the proxy works for plain HTTP and intercepted HTTPS with the exported CA`() {
        assumeTrue(LiveSupport.curlAvailable(), "curl.exe is not available")
        val serverCa = LiveSupport.newCa(temp, "server-ca")
        val interceptionCa = LiveSupport.newCa(temp, "interception-ca")
        val plain = plainOrigin()
        val secure = secureOrigin(serverCa)
        val proxy = startProxy(interceptingConfig(serverCa), interceptionCa)
        val pem = temp.resolve("interception.pem")
        interceptionCa.exportCertificate(pem)
        val proxyUrl = "http://127.0.0.1:${proxy.port}"

        val plainRun = LiveSupport.curl("-sS", "-x", proxyUrl, "-H", "Authorization: Bearer $BEARER", "http://127.0.0.1:${plain.address.port}/via-curl")
        val secureUrl = "https://localhost:${secure.address.port}/via-curl"
        val (secureRun, flags) = LiveSupport.curlThroughProxy(proxyUrl, pem, secureUrl)

        assertEquals(0, plainRun.exitCode, plainRun.stderr)
        assertEquals("plain-origin", plainRun.stdout)
        assertEquals(0, secureRun.exitCode, secureRun.stderr)
        assertEquals("secure-origin", secureRun.stdout)
        awaitTrue { proxy.store.size() == 2 }
        val urls = proxy.store.snapshot().map { it.url }
        assertContains(urls, "http://127.0.0.1:${plain.address.port}/via-curl")
        assertContains(urls, secureUrl)
        assertFalse(TrafficInspectorModel(proxy.store).requestText(proxy.store.snapshot().first()).contains(BEARER))
        LiveSupport.report("proxy-local", "curl.exe -x plain HTTP and intercepted HTTPS with --cacert both 200; extra curl flags needed for intercepted HTTPS: ${flags.ifEmpty { listOf("none") }}")
    }

    @Test
    fun `stopping the proxy leaves no listener`() {
        val origin = plainOrigin()
        val proxy = startProxy()
        val port = proxy.port
        assertEquals(200, get(proxied(proxy), "http://127.0.0.1:${origin.address.port}/").statusCode())
        Socket("127.0.0.1", port).close()

        proxy.stop()

        assertFalse(proxy.isRunning)
        assertFailsWith<ConnectException> { Socket("127.0.0.1", port).close() }
        ServerSocket(port, 0, InetAddress.getLoopbackAddress()).close()
        LiveSupport.report("proxy-local", "after stop(): connect to port $port refused, port can be bound again")
    }

    private fun interceptingConfig(serverCa: InterceptionCa) = CaptureProxyConfig(
        interceptHttps = true,
        interceptionConfirmed = true,
        upstreamSslContext = LiveSupport.sslContextTrusting(serverCa.certificate()!!)
    )

    private fun awaitTrue(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + WAIT_MILLIS
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(POLL_MILLIS)
        assertTrue(condition(), "condition not reached in time")
    }

    private companion object {
        const val BEARER = "bearer-value-4567"
        const val COOKIE = "cookie-value-7890"
        const val SET_COOKIE = "setcookie-value-3210"
        const val QUERY_KEY = "query-key-value-1234"
        val SECRETS = listOf(BEARER, COOKIE, SET_COOKIE, QUERY_KEY)
        const val WAIT_MILLIS = 10_000L
        const val POLL_MILLIS = 50L
    }
}
