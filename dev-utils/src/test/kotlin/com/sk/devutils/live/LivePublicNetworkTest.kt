package com.sk.devutils.live

import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpOutcome
import com.sk.devutils.util.http.HttpRequestModel
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpResult
import com.sk.devutils.util.http.TrafficInspectorModel
import com.sk.devutils.util.http.capture.CaptureProxyConfig
import com.sk.devutils.util.http.capture.CaptureProxyServer
import com.sk.devutils.util.http.stream.SseConfig
import com.sk.devutils.util.http.stream.SseSession
import com.sk.devutils.util.http.stream.StreamDirection
import com.sk.devutils.util.http.stream.StreamKind
import com.sk.devutils.util.http.stream.StreamLogFilter
import com.sk.devutils.util.http.stream.WebSocketConfig
import com.sk.devutils.util.http.stream.WebSocketSession
import com.sk.devutils.util.jwks.JwksFetcher
import com.sk.devutils.util.jwks.JwksPemWriter
import com.sk.devutils.util.pdf.PdfNetwork
import com.sk.devutils.util.pdf.PdfRevocationChecker
import com.sk.devutils.util.pdf.PdfTimestamping
import com.sk.devutils.util.pdf.RevocationCache
import com.sk.devutils.util.pdf.RevocationStatus
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.pdf.PdfSecurityTool
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.tsp.TimeStampToken
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import tools.jackson.databind.json.JsonMapper
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@EnabledIfSystemProperty(named = "devutils.liveTests", matches = "true")
class LivePublicNetworkTest {
    private val closeables = mutableListOf<() -> Unit>()
    private val temp: Path = Files.createTempDirectory("live-public")

    @AfterTest
    fun tearDown() {
        closeables.reversed().forEach { runCatching(it) }
        temp.toFile().deleteRecursively()
    }

    private fun send(session: HttpClientSession, url: String, vararg extra: HttpField): HttpResult? {
        val model = HttpRequestModel(url = url, headers = listOf(HttpField("User-Agent", USER_AGENT)) + extra)
        return when (val outcome = session.send(model, HttpSafetyHook.DENY).outcome) {
            is HttpOutcome.Success -> outcome.result
            is HttpOutcome.Failure -> {
                LiveSupport.report("public-http", "$url failed: ${outcome.failure.stage}: ${outcome.failure.message} ${outcome.failure.cause.orEmpty()}")
                null
            }
        }
    }

    @Test
    fun `public HTTPS GET returns 200 with TLS details and a decoded body`() {
        val session = HttpClientSession()

        val result = assertNotNull(send(session, "https://example.org/"))

        assertEquals(200, result.status)
        assertContains(result.bodyText(), "Example Domain")
        assertTrue(result.undecodedEncodings.isEmpty())
        val tls = assertNotNull(session.traffic.store.snapshot().single().tls)
        assertTrue(tls.certificates.isNotEmpty())
        LiveSupport.report(
            "public-http",
            "https://example.org/ 200 content-encoding=${result.header("Content-Encoding")} raw=${result.rawSize} decoded=${result.decodedSize} " +
                "${tls.protocol} ${tls.cipherSuite} alpn=${tls.alpn} chain=${tls.certificates.joinToString(" <- ") { it.subject }}"
        )

        val gzip = assertNotNull(send(session, "https://example.org/", HttpField("Accept-Encoding", "gzip")))
        assertEquals(200, gzip.status)
        assertContains(gzip.bodyText(), "Example Domain")
        assertTrue(gzip.undecodedEncodings.isEmpty())
        LiveSupport.report("public-http", "Accept-Encoding: gzip -> content-encoding=${gzip.header("Content-Encoding")} raw=${gzip.rawSize} decoded=${gzip.decodedSize}")
    }

    @Test
    fun `a live Brotli response is decoded`() {
        val session = HttpClientSession()
        var verified: String? = null
        for (url in BROTLI_CANDIDATES) {
            val result = send(session, url) ?: continue
            val encodings = result.header("Content-Encoding")
            LiveSupport.report("public-brotli", "$url status=${result.status} content-encoding=$encodings raw=${result.rawSize} decoded=${result.decodedSize}")
            if (encodings.any { it.equals("br", ignoreCase = true) }) {
                assertTrue(result.undecodedEncodings.isEmpty())
                assertContains(result.bodyText().lowercase(), "<html")
                verified = url
                break
            }
        }
        LiveSupport.report("public-brotli", verified?.let { "br decoded from $it" } ?: "no candidate answered with Content-Encoding: br")
    }

    @Test
    fun `Google JWKS and OIDC discovery convert to PEM with verified thumbprints`() {
        val fetcher = JwksFetcher()
        val writer = JwksPemWriter()

        val direct = fetcher.fetch(GOOGLE_JWKS, HttpSafetyHook.DENY)
        val conversion = writer.convert(direct.json, includePrivate = false)
        val usable = conversion.entries.filter { !it.skipped }
        assertTrue(usable.isNotEmpty())
        val published = JsonMapper.builder().build().readTree(direct.json).get("keys").associateBy { it.get("kid").stringValue() }
        usable.forEach { entry ->
            val jwk = published.getValue(entry.kid!!)
            val modulus = decodeUnsigned(jwk.get("n").stringValue())
            val exponent = decodeUnsigned(jwk.get("e").stringValue())
            val canonical = """{"e":"${jwk.get("e").stringValue()}","kty":"RSA","n":"${jwk.get("n").stringValue()}"}"""
            val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()))
            assertEquals(expected, entry.thumbprint)
            val der = Base64.getMimeDecoder().decode(entry.publicPem!!.lines().filterNot { it.startsWith("-----") }.joinToString(""))
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der)) as RSAPublicKey
            assertEquals(modulus, key.modulus)
            assertEquals(exponent, key.publicExponent)
        }
        LiveSupport.report("public-jwks", "$GOOGLE_JWKS: ${usable.size} keys, kids=${usable.map { it.kid }}, thumbprints=${usable.map { it.thumbprint }}, PEM and RFC 7638 thumbprint verified independently")

        val discovered = fetcher.fetch(GOOGLE_DISCOVERY, HttpSafetyHook.DENY)
        assertNotNull(discovered.discoveryUrl)
        val viaDiscovery = writer.convert(discovered.json, includePrivate = false).entries.filter { !it.skipped }
        assertTrue(viaDiscovery.isNotEmpty())
        LiveSupport.report("public-jwks", "$GOOGLE_DISCOVERY -> jwks_uri ${discovered.resolvedUrl}: ${viaDiscovery.size} keys converted")
    }

    @Test
    fun `read only OCSP request for a real certificate chain`() {
        val chosen = OCSP_HOSTS.firstNotNullOfOrNull { host ->
            val chain = runCatching { handshakeChain(host) }.getOrNull().orEmpty()
            val urls = chain.firstOrNull()?.let { PdfRevocationChecker.ocspUrls(it) }.orEmpty()
            LiveSupport.report("public-ocsp", "$host: chain of ${chain.size}, leaf OCSP responders $urls")
            if (chain.size >= 2 && urls.isNotEmpty()) host to chain else null
        }
        if (chosen == null) {
            LiveSupport.report("public-ocsp", "UNAVAILABLE: none of $OCSP_HOSTS presented a leaf with an OCSP responder and its issuer")
            return
        }
        val (host, chain) = chosen
        val checker = PdfRevocationChecker(PdfNetwork.client(TIMEOUT_SECONDS), PdfNetwork.hook(true, false), RevocationCache())

        val result = checker.check(chain.take(2)).first()

        LiveSupport.report(
            "public-ocsp",
            "$host leaf ${result.subject}: status=${result.status} source=${result.source} cause=${result.cause} " +
                "responders=${PdfRevocationChecker.ocspUrls(chain.first())} responseBytes=${result.ocsp?.size}"
        )
        if (result.source == PdfRevocationChecker.SOURCE_OCSP) assertEquals(RevocationStatus.GOOD, result.status)

        val unconfirmed = PdfRevocationChecker(PdfNetwork.client(TIMEOUT_SECONDS), PdfNetwork.hook(false, false), RevocationCache())
            .check(chain.take(2)).first()
        assertEquals(RevocationStatus.UNKNOWN, unconfirmed.status)
        assertContains(unconfirmed.cause.orEmpty(), "not confirmed")
        LiveSupport.report("public-ocsp", "without the plain http confirmation the request is not sent: ${unconfirmed.cause}")
    }

    @Test
    fun `RFC 3161 timestamp from a public authority for a SHA-256 digest`() {
        val data = "Dev Utils live verification ${Instant.now()}".toByteArray()
        val expectedDigest = MessageDigest.getInstance("SHA-256").digest(data)
        val refused = assertFailsWith<IOException> {
            PdfTimestamping.fetch(PdfNetwork.client(TIMEOUT_SECONDS), PdfNetwork.hook(false, false), TSA_URLS.first(), data, TIMEOUT_SECONDS)
        }
        assertContains(refused.message.orEmpty(), "not confirmed")
        for (url in TSA_URLS) {
            val token = try {
                PdfTimestamping.fetch(PdfNetwork.client(TIMEOUT_SECONDS), PdfNetwork.hook(true, false), url, data, TIMEOUT_SECONDS)
            } catch (e: IOException) {
                LiveSupport.report("public-tsa", "$url UNAVAILABLE or refused: ${e.message}")
                continue
            }
            val parsed = TimeStampToken(CMSSignedData(token))
            val info = parsed.timeStampInfo
            assertTrue(expectedDigest.contentEquals(info.messageImprintDigest))
            assertTrue(Duration.between(info.genTime.toInstant(), Instant.now()).abs() < Duration.ofMinutes(5))
            val chain = PdfTimestamping.chainOf(token)
            assertTrue(chain.isNotEmpty())
            parsed.validate(JcaSimpleSignerInfoVerifierBuilder().build(chain.first()))
            LiveSupport.report(
                "public-tsa",
                "$url ok: genTime=${info.genTime.toInstant()} policy=${info.policy} hash=${info.messageImprintAlgOID} " +
                    "serial=${info.serialNumber} signer=${chain.first().subjectX500Principal.name} chain=${chain.size} tokenBytes=${token.size}"
            )
            signWithTimestamp(url)
            return
        }
        LiveSupport.report("public-tsa", "UNAVAILABLE: no public timestamp authority in $TSA_URLS issued a token")
    }

    @Test
    fun `public WebSocket echo and public SSE stream`() {
        val core = HttpClientCore(HttpClientSettings())
        val socket = WebSocketSession(core, WebSocketConfig(URI(PUBLIC_ECHO), headers = mapOf("User-Agent" to USER_AGENT)), HttpSafetyHook.DENY)
        try {
            socket.connect()
            socket.sendText(ECHO_TEXT)
            awaitTrue(ECHO_WAIT_MILLIS) { socket.log.snapshot().any { it.direction == StreamDirection.RECEIVED && it.text().contains(ECHO_TEXT) } }
            LiveSupport.report("public-ws", "$PUBLIC_ECHO echoed '$ECHO_TEXT'")
            socket.disconnect()
        } catch (e: Exception) {
            LiveSupport.report("public-ws", "UNAVAILABLE: $PUBLIC_ECHO ${e.javaClass.simpleName}: ${e.message}")
            socket.abort()
        }
        val sse = SseSession(core, SseConfig(URI(PUBLIC_SSE), headers = mapOf("User-Agent" to USER_AGENT)), HttpSafetyHook.DENY)
        try {
            sse.start()
            val received = runCatching {
                awaitTrue(SSE_WAIT_MILLIS) { sse.log.filter(StreamLogFilter(kinds = setOf(StreamKind.EVENT))).size >= SSE_EVENTS }
            }.isSuccess
            val events = sse.log.filter(StreamLogFilter(kinds = setOf(StreamKind.EVENT)))
            LiveSupport.report(
                "public-sse",
                "$PUBLIC_SSE state=${sse.state} events=${events.size} first='${events.firstOrNull()?.text()?.take(SAMPLE)}' lastEventId=${sse.lastEventId} " +
                    if (received) "ok" else "UNAVAILABLE: ${sse.failure ?: sse.nonStream?.status}"
            )
        } finally {
            sse.close()
        }
    }

    @Test
    fun `capture proxy intercepts a public HTTPS site for the JDK client and curl`() {
        val ca = LiveSupport.newCa(temp, "interception-ca")
        val proxy = CaptureProxyServer(CaptureProxyConfig(port = 0, interceptHttps = true, interceptionConfirmed = true, legalNoticeAcknowledged = true), ca)
        proxy.start()
        closeables += { proxy.stop() }
        val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .proxy(ProxySelector.of(InetSocketAddress("127.0.0.1", proxy.port)))
            .sslContext(LiveSupport.sslContextTrusting(ca.certificate()!!)).build()

        val response = client.send(
            HttpRequest.newBuilder(URI("https://example.org/")).header("User-Agent", USER_AGENT).build(),
            HttpResponse.BodyHandlers.ofString()
        )

        assertEquals(200, response.statusCode())
        assertContains(response.body(), "Example Domain")
        awaitTrue(ECHO_WAIT_MILLIS) { proxy.store.size() == 1 }
        val exchange = proxy.store.snapshot().single()
        val tls = assertNotNull(exchange.tls)
        assertTrue(tls.certificates.isNotEmpty())
        assertFalse(TrafficInspectorModel(proxy.store).requestText(exchange).isBlank())
        LiveSupport.report("public-proxy", "JDK client via intercepting proxy: 200 example.org, upstream ${tls.protocol} ${tls.cipherSuite}, encodings=${exchange.contentEncodings}, captured ${exchange.responseBody.totalSize} bytes")
        if (LiveSupport.curlAvailable()) {
            val pem = temp.resolve("interception.pem")
            ca.exportCertificate(pem)
            val (curl, flags) = LiveSupport.curlThroughProxy("http://127.0.0.1:${proxy.port}", pem, "https://example.org/")
            LiveSupport.report("public-proxy", "curl.exe via intercepting proxy: exit=${curl.exitCode} extraFlags=${flags.ifEmpty { listOf("none") }} bodyHasExampleDomain=${curl.stdout.contains("Example Domain")}")
            assertEquals(0, curl.exitCode, curl.stderr)
            assertContains(curl.stdout, "Example Domain")
            assertEquals(2, proxy.store.size())
        }
    }

    private fun signWithTimestamp(tsaUrl: String) {
        val tool = PdfSecurityTool()
        val blank = PDDocument().use { document ->
            document.addPage(PDPage())
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }
        fun run(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
            tool.run(UtilityRequest(input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED))

        val signed = run(
            blank, signerKeystore(),
            "action" to "sign", "keystorePassword" to KEYSTORE_PASSWORD, "profile" to "PAdES B-T",
            "tsaUrl" to tsaUrl, "confirmPlainHttp" to "true"
        )
        val verified = run(signed.output, null, "action" to "verify")

        assertEquals("PAdES B-T", signed.details["profile"])
        assertEquals("true", verified.details["signature.1.digest"], String(verified.output))
        val timestampLines = String(verified.output).lines().filter { it.contains("imestamp", ignoreCase = true) }
        assertTrue(timestampLines.isNotEmpty())
        LiveSupport.report("public-tsa", "PdfSecurityTool B-T signature with $tsaUrl: ${signed.output.size} bytes, verify: ${timestampLines.joinToString(" | ") { it.trim() }}")
    }

    private fun signerKeystore(): ByteArray {
        val pair = KeyPairGenerator.getInstance("RSA").also { it.initialize(RSA_BITS) }.generateKeyPair()
        val subject = X500Name("CN=Dev Utils Live Signer")
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(subject, BigInteger.ONE, Date(now - HOUR_MILLIS), Date(now + DAY_MILLIS), subject, pair.public)
        val certificate = JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private)))
        val store = KeyStore.getInstance("PKCS12").also { it.load(null, null) }
        store.setKeyEntry("signer", pair.private, KEYSTORE_PASSWORD.toCharArray(), arrayOf(certificate))
        return ByteArrayOutputStream().also { store.store(it, KEYSTORE_PASSWORD.toCharArray()) }.toByteArray()
    }

    private fun handshakeChain(host: String): List<X509Certificate> {
        val socket = SSLContext.getDefault().socketFactory.createSocket(host, TLS_PORT) as SSLSocket
        socket.use {
            it.soTimeout = TIMEOUT_SECONDS * MILLIS
            it.startHandshake()
            return it.session.peerCertificates.filterIsInstance<X509Certificate>()
        }
    }

    private fun decodeUnsigned(value: String): BigInteger = BigInteger(1, Base64.getUrlDecoder().decode(value))

    private fun awaitTrue(timeoutMillis: Long, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(POLL_MILLIS)
        assertTrue(condition(), "condition not reached in time")
    }

    private companion object {
        const val USER_AGENT = "DevUtils-live-verification/1.1 (+read-only checks)"
        const val GOOGLE_JWKS = "https://www.googleapis.com/oauth2/v3/certs"
        const val GOOGLE_DISCOVERY = "https://accounts.google.com/.well-known/openid-configuration"
        const val PUBLIC_ECHO = "wss://echo.websocket.org/"
        const val PUBLIC_SSE = "https://stream.wikimedia.org/v2/stream/recentchange"
        const val ECHO_TEXT = "dev-utils-live-check"
        const val TLS_PORT = 443
        const val TIMEOUT_SECONDS = 10
        const val MILLIS = 1000
        const val ECHO_WAIT_MILLIS = 8_000L
        const val SSE_WAIT_MILLIS = 15_000L
        const val SSE_EVENTS = 2
        const val SAMPLE = 80
        const val POLL_MILLIS = 50L
        const val KEYSTORE_PASSWORD = "live-pw"
        const val RSA_BITS = 2048
        const val HOUR_MILLIS = 3_600_000L
        const val DAY_MILLIS = 86_400_000L
        val BROTLI_CANDIDATES = listOf("https://www.cloudflare.com/", "https://brotli.org/")
        val OCSP_HOSTS = listOf("example.org", "www.digicert.com", "www.microsoft.com")
        val TSA_URLS = listOf("http://timestamp.digicert.com", "https://freetsa.org/tsr")
    }
}
