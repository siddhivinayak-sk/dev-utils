package com.sk.devutils.util.http

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class HttpRequestExecutorTest {
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val flaky = AtomicInteger()
    private val payload = ByteArray(PAYLOAD_SIZE) { (it % BYTE_RANGE).toByte() }
    private val allow = HttpSafetyHook.ALLOW

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/echo") { ex ->
            val body = ex.requestBody.readAllBytes().toString(Charsets.UTF_8)
            val text = "${ex.requestMethod}|${ex.requestURI.rawQuery}|${ex.requestHeaders.getFirst("Authorization")}|" +
                "${ex.requestHeaders.getFirst("Cookie")}|$body"
            ex.responseHeaders.add("Set-Cookie", "sid=abc; Path=/")
            ex.responseHeaders.add("X-Token", "t-1")
            ex.responseHeaders.add("Content-Type", "application/json")
            respond(ex, 200, """{"data":{"id":42},"echo":"${text.replace("\"", "'")}"}""".toByteArray())
        }
        server.createContext("/flaky") { ex ->
            if (flaky.incrementAndGet() < 3) respond(ex, 503, ByteArray(0)) else respond(ex, 200, "ok".toByteArray())
        }
        server.createContext("/gzip") { ex ->
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write("compressed body".toByteArray()) }
            ex.responseHeaders.add("Content-Encoding", "gzip")
            respond(ex, 200, out.toByteArray())
        }
        server.createContext("/file") { ex ->
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            val range = ex.requestHeaders.getFirst("Range")
            if (range == null) {
                respond(ex, 200, payload)
            } else {
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                ex.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                respond(ex, 206, payload.copyOfRange(start, payload.size))
            }
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun respond(ex: HttpExchange, status: Int, body: ByteArray) {
        ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
        ex.close()
    }

    private fun executor() = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })

    private fun success(outcome: HttpOutcome): HttpResult = (outcome as HttpOutcome.Success).result

    @Test
    fun `panel Traffic records actual redirect bodies methods headers and failures without mixing sessions`() {
        server.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "/echo")
            ex.responseHeaders.add("X-Hop", "first")
            respond(ex, 303, "redirect body".toByteArray())
        }
        server.createContext("/loop") { ex ->
            ex.responseHeaders.add("Location", "/loop")
            respond(ex, 302, "loop body".toByteArray())
        }
        val session = HttpClientSession(executor())
        val first = TrafficInspectorModel()
        val second = TrafficInspectorModel()
        val original = HttpRequestModel(method = "POST", url = "$base/redirect", auth = HttpAuth.OAuth2("shared"),
            body = HttpBody.Raw("request body"), version = HttpVersionChoice.HTTP_1_1)
        val sent = session.send(original, allow, targetTraffic = first,
            preparedModel = original.copy(auth = HttpAuth.Bearer("provided-access")))
        assertTrue(sent.outcome is HttpOutcome.Success)
        assertEquals(listOf(303, 200), sent.exchanges.map { it.status })
        assertEquals(listOf("POST", "GET"), sent.exchanges.map { it.method })
        assertEquals("$base/redirect", sent.exchanges.first().url)
        assertEquals("redirect body", sent.exchanges.first().responseBody.asText())
        assertEquals("first", sent.exchanges.first().responseHeaders.single { it.name.equals("X-Hop", true) }.value)
        assertEquals("request body", sent.exchanges.first().requestBody.asText())
        assertEquals(CappedBody.EMPTY, sent.exchanges.last().requestBody)
        assertEquals("Bearer provided-access", sent.exchanges.last().requestHeaders.single { it.name.equals("Authorization", true) }.value)
        assertEquals(HttpAuth.OAuth2("shared"), session.history.entries(true).single().request.auth)
        assertEquals(0, session.traffic.store.size())
        val failed = session.send(HttpRequestModel(url = "$base/loop", options = HttpRequestOptions(maxRedirects = 1)),
            allow, targetTraffic = second)
        assertEquals(FailureStage.REDIRECT, (failed.outcome as HttpOutcome.Failure).failure.stage)
        assertEquals(listOf(302, 302, null), failed.exchanges.map { it.status })
        assertEquals(2, first.store.size())
        assertEquals(3, second.store.size())
        assertTrue(failed.exchanges.last().failure!!.contains("REDIRECT"))
        val unusedPort = java.net.ServerSocket(0).use { it.localPort }
        val unreachable = "http://127.0.0.1:$unusedPort/target"
        server.createContext("/unreachable") { ex ->
            ex.responseHeaders.add("Location", unreachable)
            respond(ex, 303, ByteArray(0))
        }
        val transport = session.send(original.copy(url = "$base/unreachable", auth = HttpAuth.Bearer("private-token")),
            allow, targetTraffic = TrafficInspectorModel())
        assertTrue(transport.outcome is HttpOutcome.Failure)
        assertEquals(listOf(303, null), transport.exchanges.map { it.status })
        assertEquals(unreachable, transport.exchanges.last().url)
        assertEquals("GET", transport.exchanges.last().method)
        assertFalse(transport.exchanges.last().requestHeaders.any { it.name.equals("Authorization", true) })
    }

    @Test
    fun `persistence failure preserves the actual HTTP result and reports the save error`() {
        val session = HttpClientSession(executor())
        val path = Files.createTempDirectory("http-save-test").resolve("workspace.json")
        try {
            session.openWorkspace(path)
            Files.createDirectory(path)
            val result = session.send(HttpRequestModel(url = "$base/echo"), allow)
            assertEquals(200, success(result.outcome).status)
            assertTrue(result.workspaceFailure != null)
            assertEquals(1, session.history.entries(true).size)
        } finally {
            Files.deleteIfExists(path)
            Files.deleteIfExists(path.parent)
        }
    }

    @Test
    fun `environment snapshot keeps OAuth credentials and API target consistent during workspace edits`() {
        val session = HttpClientSession(executor())
        session.environments = EnvironmentSet(listOf(HttpEnvironment("Dev", listOf(
            EnvVariable("base", "https://changed.example"), EnvVariable("token", "changed-token")
        ))), "Dev")
        val result = session.send(HttpRequestModel(url = "{{base}}/echo", auth = HttpAuth.Bearer("{{token}}"),
            extractions = listOf(ExtractionRule("id", ExtractionSource.JsonPathSource("$.data.id")))), allow,
            environmentName = "Dev", variablesSnapshot = mapOf("base" to base, "token" to "original-token"))
        assertTrue(success(result.outcome).bodyText().contains("Bearer original-token"))
        assertEquals("$base/echo", result.exchanges.single().url)
        assertTrue(result.environmentChanged)
        assertEquals("https://changed.example", session.environments.activeValues()["base"])
        assertFalse("id" in session.environments.activeValues())
    }

    @Test
    fun `resolves variables auth query form body cookies assertions and extraction`() {
        val executor = executor()
        val model = HttpRequestModel(
            method = "POST",
            url = "$base/echo",
            query = listOf(HttpField("q", "a b")),
            auth = HttpAuth.Bearer("{{token}}"),
            body = HttpBody.Form(listOf(HttpField("k", "{{value}}"))),
            version = HttpVersionChoice.HTTP_1_1,
            extractions = listOf(
                ExtractionRule("id", ExtractionSource.JsonPathSource("$.data.id")),
                ExtractionRule("hdr", ExtractionSource.HeaderSource("X-Token"))
            ),
            assertions = listOf(HttpAssertion.StatusEquals(200), HttpAssertion.JsonPathEquals("$.data.id", "42"))
        )
        val result = success(executor.execute(model, mapOf("token" to "T", "value" to "v1"), allow))
        assertTrue(result.bodyText().contains("POST|q=a+b|Bearer T|null|k=v1"))
        assertEquals(mapOf("id" to "42", "hdr" to "t-1"), result.evaluation.extracted)
        assertTrue(result.evaluation.assertions.all { it.passed })
        val second = success(executor.execute(model, mapOf("token" to "T", "value" to "v1"), allow))
        assertTrue(second.bodyText().contains("|sid=abc|"))
    }

    @Test
    fun `unresolved names are reported and nothing is sent`() {
        val model = HttpRequestModel(url = "$base/echo/{{missing}}")
        val error = assertThrows<UnresolvedVariablesException> { executor().execute(model, emptyMap(), allow) }
        assertEquals(setOf("missing"), error.names)
    }

    @Test
    fun `retries transient statuses`() {
        val model = HttpRequestModel(url = "$base/flaky", options = HttpRequestOptions(retry = RetryPolicy(3, 0)))
        val result = success(executor().execute(model, hook = allow))
        assertEquals(200, result.status)
        assertEquals(3, result.attempts)
    }

    @Test
    fun `decodes gzip and reports both sizes`() {
        val result = success(executor().execute(HttpRequestModel(url = "$base/gzip"), hook = allow))
        assertEquals("compressed body", result.bodyText())
        assertTrue(result.rawSize != result.decodedSize)
    }

    @Test
    fun `plain http credentials need confirmation`() {
        val model = HttpRequestModel(url = "$base/echo", auth = HttpAuth.Basic("u", "p"))
        val outcome = executor().execute(model, hook = HttpSafetyHook.DENY)
        assertEquals(FailureStage.REFUSED, (outcome as HttpOutcome.Failure).failure.stage)
    }

    @Test
    fun `connection failure is reported with a stage and recorded`() {
        val executor = executor()
        val port = server.address.port
        server.stop(0)
        val outcome = executor.execute(HttpRequestModel(url = "http://127.0.0.1:$port/x"), hook = allow)
        assertTrue(outcome is HttpOutcome.Failure)
        assertEquals(1, executor.history.entries().size)
    }

    @Test
    fun `download resumes a partial file with a range request`(@TempDir dir: Path) {
        val target = dir.resolve("out.bin")
        Files.write(target, payload.copyOf(1000))
        val result = executor().download(HttpRequestModel(url = "$base/file"), target, resume = true, hook = allow)
        assertTrue(result.completed)
        assertEquals(206, result.status)
        assertTrue(payload.contentEquals(Files.readAllBytes(target)))
    }

    @Test
    fun `cancelled download can delete the partial file`(@TempDir dir: Path) {
        val target = dir.resolve("out.bin")
        val token = object : com.sk.cryptoutils.crypto.spi.CancellationToken {
            override val cancelled: Boolean get() = true
        }
        val result = executor().download(
            HttpRequestModel(url = "$base/file"), target, hook = allow, cancel = token, confirmDeletePartial = { true }
        )
        assertFalse(result.completed)
        assertFalse(Files.exists(target))
    }

    @Test
    fun `digest authorization matches the RFC 2617 example`() {
        val challenge = DigestAuth.parseChallenge(
            listOf("""Digest realm="testrealm@host.com", qop="auth,auth-int", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41"""")
        )!!
        val header = DigestAuth.authorize(
            challenge, "Mufasa", "Circle Of Life", "GET", URI.create("http://host/dir/index.html"),
            clientNonce = "0a4f113b"
        )
        assertTrue(header.contains("response=\"6629fae49393a05397450978507c4ef1\""))
    }

    @Test
    fun `secrets are masked when saved unless included`(@TempDir dir: Path) {
        val model = HttpRequestModel(
            name = "r",
            url = "https://example.com",
            headers = listOf(HttpField("Authorization", "Bearer abc")),
            auth = HttpAuth.Basic("u", "hunter2"),
            cookies = listOf(HttpField("sid", "s3cret"))
        )
        val collection = HttpCollection("c", listOf(CollectionItem.Folder("f", listOf(CollectionItem.Request(model)))))
        val file = dir.resolve("c.json")
        CollectionFiles.write(file, collection)
        val text = Files.readString(file)
        assertFalse(text.contains("hunter2") || text.contains("s3cret") || text.contains("abc"))
        CollectionFiles.write(file, collection, includeSecrets = true)
        assertEquals(model, CollectionFiles.read(file).requests().single())
    }

    @Test
    fun `cookie jar lists edits and clears per domain`() {
        val jar = CookieJar()
        jar.store(URI.create("https://a.example.com/x/y"), listOf("a=1; Domain=example.com; Path=/", "b=2"))
        assertEquals(listOf("a.example.com", "example.com"), jar.domains())
        assertEquals("a=1", jar.headerFor(URI.create("https://other.example.com/")))
        jar.clear("a.example.com")
        assertEquals(1, jar.list().size)
    }

    companion object {
        private const val PAYLOAD_SIZE = 20000
        private const val BYTE_RANGE = 251
    }
}
