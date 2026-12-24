package com.sk.devutils.util.http.capture

import com.sk.devutils.util.http.HttpExchange
import com.sk.devutils.util.http.ProxySetting
import com.sk.devutils.util.http.oauth.OAuthTokenVault
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureProxyServerTest {
    private class MemoryVault : OAuthTokenVault {
        val values = HashMap<String, String>()
        override fun write(key: String, sealedJson: String) {
            values[key] = sealedJson
        }
        override fun read(key: String): String? = values[key]
        override fun delete(key: String) {
            values.remove(key)
        }
    }

    private val closeables = mutableListOf<() -> Unit>()
    private val temp: Path = Files.createTempDirectory("capture-proxy-test")

    @AfterTest
    fun tearDown() {
        closeables.reversed().forEach { runCatching(it) }
        temp.toFile().deleteRecursively()
    }

    private fun newCa(name: String): InterceptionCa =
        InterceptionCa(temp.resolve(name), MemoryVault(), hostName = { "test-host" }).also { it.generate(true) }

    private fun trusting(vararg certificates: X509Certificate): SSLContext {
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        certificates.forEachIndexed { i, c -> store.setCertificateEntry("c$i", c) }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return SSLContext.getInstance("TLS").also { it.init(null, factory.trustManagers, null) }
    }

    private fun httpOrigin(): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readAllBytes()
            val reply = "echo:${String(body)}".toByteArray()
            exchange.responseHeaders.add("X-Origin", "yes")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    private fun httpsOrigin(serverCa: InterceptionCa): HttpsServer {
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(serverCa.leafContext("localhost"))
        server.createContext("/") { exchange ->
            val reply = "secure".toByteArray()
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        closeables += { server.stop(0) }
        return server
    }

    private fun startProxy(config: CaptureProxyConfig, ca: InterceptionCa? = null): CaptureProxyServer {
        val proxy = CaptureProxyServer(config.copy(port = 0, legalNoticeAcknowledged = true), ca)
        proxy.start()
        closeables += { proxy.stop() }
        return proxy
    }

    private fun client(proxy: CaptureProxyServer, ssl: SSLContext? = null, auth: String? = null): HttpClient {
        val builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(ProxySelector.of(InetSocketAddress("127.0.0.1", proxy.port)))
        ssl?.let { builder.sslContext(it) }
        return builder.build()
    }

    private fun awaitExchange(proxy: CaptureProxyServer): HttpExchange {
        repeat(POLL_ATTEMPTS) {
            val exchanges = proxy.store.snapshot()
            if (exchanges.isNotEmpty()) return exchanges.single()
            Thread.sleep(POLL_MILLIS)
        }
        val exchanges = proxy.store.snapshot()
        assertEquals(1, exchanges.size, "Expected a captured exchange within ${POLL_ATTEMPTS * POLL_MILLIS} ms")
        return exchanges.single()
    }

    @Test
    fun forwardsPlainHttpAndRecordsExchange() {
        val origin = httpOrigin()
        val proxy = startProxy(CaptureProxyConfig())
        assertTrue(proxy.port > 0)
        val url = "http://127.0.0.1:${origin.address.port}/path?a=1"
        val request = HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString("hello")).build()
        val response = client(proxy).send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertEquals("echo:hello", response.body())
        val captured = awaitExchange(proxy)
        assertEquals("POST", captured.method)
        assertEquals(url, captured.url)
        assertEquals(200, captured.status)
        assertEquals("echo:hello", captured.responseBody.asText())
        assertEquals("hello", captured.requestBody.asText())
        assertNotNull(captured.clientAddress)
        assertContains(proxy.proxyAddress().orEmpty(), "127.0.0.1:")
    }

    @Test
    fun answers407WithoutCredentialsAndForwardsWithThem() {
        val origin = httpOrigin()
        val proxy = startProxy(CaptureProxyConfig(credentials = ProxyCredentials("u", "p".toCharArray())))
        val url = URI("http://127.0.0.1:${origin.address.port}/")
        val denied = client(proxy).send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(407, denied.statusCode())
        val token = Base64.getEncoder().encodeToString("u:p".toByteArray())
        val request = HttpRequest.newBuilder(url).header("Proxy-Authorization", "Basic $token").build()
        val allowed = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(ProxySelector.of(InetSocketAddress("127.0.0.1", proxy.port))).build()
            .send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, allowed.statusCode())
        assertTrue(awaitExchange(proxy).requestHeaders.none { it.name.equals("Proxy-Authorization", true) })
    }

    @Test
    fun tunnelsConnectWithoutRecordingContent() {
        val serverCa = newCa("server")
        val origin = httpsOrigin(serverCa)
        val proxy = startProxy(CaptureProxyConfig())
        val ssl = trusting(serverCa.certificate()!!)
        val url = URI("https://localhost:${origin.address.port}/")
        val response = client(proxy, ssl).send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals("secure", response.body())
        proxy.stop()
        val tunnel = awaitExchange(proxy)
        assertEquals("CONNECT", tunnel.method)
        assertTrue(tunnel.requestBody.totalSize > 0 && tunnel.responseBody.totalSize > 0)
        assertEquals(0, tunnel.responseBody.bytes.size)
    }

    @Test
    fun interceptsHttpsWithLocalCaAndRecordsDecryptedExchange() {
        val serverCa = newCa("server")
        val origin = httpsOrigin(serverCa)
        val interceptionCa = newCa("interception")
        val config = CaptureProxyConfig(
            interceptHttps = true,
            interceptionConfirmed = true,
            upstreamSslContext = trusting(serverCa.certificate()!!)
        )
        val proxy = startProxy(config, interceptionCa)
        val url = URI("https://localhost:${origin.address.port}/secret")
        synchronized(proxy.store) {
            val response = client(proxy, trusting(interceptionCa.certificate()!!))
                .send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString())
            assertEquals("secure", response.body())
            assertTrue(proxy.store.snapshot().isEmpty())
        }
        val captured = awaitExchange(proxy)
        assertEquals("GET", captured.method)
        assertEquals("https://localhost:${origin.address.port}/secret", captured.url)
        assertEquals("secure", captured.responseBody.asText())
        assertNotNull(captured.tls)
        assertTrue(proxy.interceptionActive)
    }

    @Test
    fun listsHostWhoseClientRejectsTheInterceptionCertificate() {
        val serverCa = newCa("server")
        val origin = httpsOrigin(serverCa)
        val proxy = startProxy(
            CaptureProxyConfig(interceptHttps = true, interceptionConfirmed = true, upstreamSslContext = trusting(serverCa.certificate()!!)),
            newCa("interception")
        )
        val url = URI("https://localhost:${origin.address.port}/")
        assertFailsWith<Exception> {
            client(proxy, SSLContext.getDefault()).send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString())
        }
        val captured = awaitExchange(proxy)
        assertTrue("localhost" in proxy.rejectedHosts())
        assertEquals(CaptureProxyServer.CLIENT_REJECTED, captured.failure)
        assertTrue(proxy.addRejectedHostToBypass("localhost"))
        assertTrue(proxy.bypass.matches("localhost"))
    }

    @Test
    fun refusesUnsafeStarts() {
        val notice = CaptureProxyServer(CaptureProxyConfig(port = 0))
        assertFailsWith<CaptureProxyException> { notice.start() }
        val open = CaptureProxyServer(CaptureProxyConfig(port = 0, bindAddress = "0.0.0.0", legalNoticeAcknowledged = true, nonLoopbackConfirmed = true))
        assertFailsWith<CaptureProxyException> { open.start() }
        val noCa = CaptureProxyServer(CaptureProxyConfig(port = 0, interceptHttps = true, interceptionConfirmed = true, legalNoticeAcknowledged = true))
        assertFailsWith<CaptureProxyException> { noCa.start() }
    }

    @Test
    fun reportsPortInUse() {
        val first = startProxy(CaptureProxyConfig())
        val second = CaptureProxyServer(CaptureProxyConfig(port = first.port, legalNoticeAcknowledged = true))
        val error = assertFailsWith<CaptureProxyException> { second.start() }
        assertContains(error.message.orEmpty(), first.port.toString())
        first.stop()
        assertFalse(first.isRunning)
    }

    @Test
    fun answers503BeyondConnectionLimit() {
        val proxy = startProxy(CaptureProxyConfig(maxConnections = 1))
        val hold = java.net.Socket("127.0.0.1", proxy.port)
        closeables += { hold.close() }
        Thread.sleep(200)
        java.net.Socket("127.0.0.1", proxy.port).use {
            val line = it.getInputStream().bufferedReader().readLine()
            assertContains(line, "503")
        }
    }

    @Test
    fun forwardsThroughUpstreamProxy() {
        val origin = httpOrigin()
        val upstream = startProxy(CaptureProxyConfig())
        val front = startProxy(CaptureProxyConfig(upstreamProxy = ProxySetting.Manual("127.0.0.1", upstream.port)))
        val url = URI("http://127.0.0.1:${origin.address.port}/")
        val response = client(front).send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        awaitExchange(upstream)
        awaitExchange(front)
    }

    @Test
    fun bypassListMatchesNamesAndWildcards() {
        val list = BypassList(listOf("example.com", "*.pinned.test"))
        assertTrue(list.matches("EXAMPLE.com"))
        assertTrue(list.matches("api.pinned.test"))
        assertFalse(list.matches("pinned.test"))
        assertFalse(list.matches("other.com"))
    }

    @Test
    fun caSubjectFitsCommonNameLimitForLongHostNames() {
        val host = "runner-" + "x".repeat(80) + ".local"
        val ca = InterceptionCa(temp.resolve("long-host"), MemoryVault(), hostName = { host })
        val commonName = ca.generate(true).subjectX500Principal.name.substringAfter("CN=").substringBefore(",O=")
        assertTrue(commonName.length <= 64, commonName)
        assertContains(commonName, "Dev Utils Interception CA - runner-x")
        assertNotNull(ca.leafContext("localhost"))
    }

    @Test
    fun caLifecycleRequiresConfirmationAndNeverExportsKey() {
        val vault = MemoryVault()
        val ca = InterceptionCa(temp.resolve("lifecycle"), vault, hostName = { "box" })
        assertFalse(ca.exists())
        assertFailsWith<InterceptionCaException> { ca.generate(false) }
        assertFalse(ca.exists())
        val certificate = ca.generate(true)
        assertContains(certificate.subjectX500Principal.name, "Dev Utils Interception CA")
        assertContains(certificate.subjectX500Principal.name, "box")
        val days = (certificate.notAfter.time - certificate.notBefore.time) / MILLIS_PER_DAY
        assertTrue(days in 365..367)
        val pem = temp.resolve("out.pem")
        ca.exportCertificate(pem)
        assertContains(pem.readText(), "BEGIN CERTIFICATE")
        assertFalse(pem.readText().contains("PRIVATE"))
        val der = temp.resolve("out.der")
        ca.exportCertificate(der, CaExportFormat.DER)
        assertTrue(Files.size(der) > 0)
        val previous = certificate.serialNumber
        assertFailsWith<InterceptionCaException> { ca.regenerate(false) }
        assertTrue(ca.regenerate(true).serialNumber != previous)
        assertFailsWith<InterceptionCaException> { ca.delete(false) }
        ca.delete(true)
        assertFalse(ca.exists())
        assertNull(ca.certificate())
        assertTrue(vault.values.isEmpty())
        assertContains(InterceptionCa.trustInstructions(), "does not change the trust settings")
        assertContains(InterceptionCa.trustInstructions(), "--ssl-revoke-best-effort")
    }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
        const val POLL_ATTEMPTS = 50
        const val POLL_MILLIS = 100L
    }
}
