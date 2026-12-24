package com.sk.devutils.util.http

import java.net.URI
import java.net.InetSocketAddress
import java.net.URLDecoder
import com.sun.net.httpserver.HttpServer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OAuth1SignerTest {
    @Test
    fun `matches RFC 5849 signature for duplicate query and form parameters`() {
        val header = OAuth1Signer.authorization(
            method = "POST",
            uri = URI("http://example.com/request?b5=%3D%253D&a3=a&c%40=&a2=r%20b"),
            contentType = "application/x-www-form-urlencoded",
            body = "c2&a3=2+q".toByteArray(),
            consumerKey = "9djdj82h48djs9d2",
            consumerSecret = "j49sk3j29djd",
            token = "kkk9d7dh3k39sjv7",
            tokenSecret = "dh893hdasih9",
            signatureMethod = "HMAC-SHA1",
            timestamp = 137131201,
            nonce = "7d8f3e4a"
        )
        assertTrue(header.contains("""oauth_signature="r6%2FTJjbCOr97%2F%2BUU0NsvSne7s5g%3D""""))
    }

    @Test
    fun `rejects conflicting protocol parameters`() {
        assertFailsWith<IllegalArgumentException> {
            OAuth1Signer.authorization(
                "GET", URI("https://example.test/?oauth_nonce=other"), null, null,
                "client", "secret", "", "", "HMAC-SHA256", 1, "nonce"
            )
        }
        assertFailsWith<IllegalArgumentException> {
            OAuth1Signer.authorization(
                "POST", URI("https://example.test/"), "application/x-www-form-urlencoded",
                "oauth_token=other".toByteArray(), "client", "secret", "", "", "HMAC-SHA1", 1, "nonce"
            )
        }
        assertFailsWith<IllegalArgumentException> {
            OAuth1Signer.authorization(
                "GET", URI("https://example.test/"), null, null,
                "client", "secret", "", "", "RSA-SHA1", 1, "nonce"
            )
        }
    }

    @Test
    fun `request model and Postman export preserve OAuth credentials and mask secrets`() {
        val auth = HttpAuth.OAuth1("consumer", "consumer-secret", "token", "token-secret", "HMAC-SHA256")
        val request = HttpRequestModel(name = "test", url = "https://example.test/", auth = auth)
        assertEquals(auth, HttpModelJson.fromJson(HttpModelJson.toJson(request, true)).auth)
        val masked = HttpModelJson.toJson(request, false).toString()
        assertFalse(masked.contains("consumer-secret"))
        assertFalse(masked.contains("token-secret"))
        assertFalse(masked.contains("\"token\":\"token\""))
        val collection = HttpCollection("test", listOf(CollectionItem.Request(request)))
        val exported = PostmanExporter.exportCollection(collection, includeSecrets = true).text
        val imported = PostmanImporter().importCollection(exported).collection
        assertEquals(auth, (imported.items.single() as CollectionItem.Request).model.auth)
    }

    @Test
    fun `signs form requests again after same-origin redirects`() {
        data class Captured(val method: String, val url: String, val contentType: String?, val body: String, val auth: String)
        val requests = CopyOnWriteArrayList<Captured>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val base = "http://127.0.0.1:${server.address.port}"
            requests += Captured(
                exchange.requestMethod, base + exchange.requestURI, exchange.requestHeaders.getFirst("Content-Type"),
                exchange.requestBody.readAllBytes().toString(Charsets.UTF_8), exchange.requestHeaders.getFirst("Authorization")
            )
            if (exchange.requestURI.path == "/start") {
                exchange.responseHeaders.add("Location", "/finish?x=changed")
                exchange.sendResponseHeaders(302, -1)
            } else {
                exchange.sendResponseHeaders(204, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            val auth = HttpAuth.OAuth1("consumer", "secret", "token", "token-secret", "HMAC-SHA256")
            val model = HttpRequestModel(
                method = "POST", url = "http://127.0.0.1:${server.address.port}/start?x=original",
                body = HttpBody.Form(listOf(HttpField("a", "one"), HttpField("a", "two"))), auth = auth
            )
            val outcome = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
                .execute(model, hook = HttpSafetyHook.ALLOW)
            assertIs<HttpOutcome.Success>(outcome)
            assertEquals(listOf("POST", "GET"), requests.map { it.method })
            requests.forEach { request ->
                val parts = Regex("""([a-z_]+)="([^"]*)"""").findAll(request.auth).associate {
                    it.groupValues[1] to URLDecoder.decode(it.groupValues[2], Charsets.UTF_8)
                }
                val expected = OAuth1Signer.authorization(
                    request.method, URI(request.url), request.contentType,
                    request.body.toByteArray().takeIf { request.body.isNotEmpty() },
                    auth.consumerKey, auth.consumerSecret, auth.token, auth.tokenSecret, auth.signatureMethod,
                    parts.getValue("oauth_timestamp").toLong(), parts.getValue("oauth_nonce")
                )
                assertEquals(expected, request.auth)
            }
            assertFalse(requests[0].auth == requests[1].auth)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `does not forward or regenerate OAuth credentials across origins`() {
        val received = CopyOnWriteArrayList<String>()
        val destination = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        destination.createContext("/") { exchange ->
            received += exchange.requestHeaders.getFirst("Authorization") ?: ""
            if (exchange.requestURI.path == "/first") {
                exchange.responseHeaders.add("Location", "/second")
                exchange.sendResponseHeaders(307, -1)
            } else {
                exchange.sendResponseHeaders(204, -1)
            }
            exchange.close()
        }
        destination.start()
        val source = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        source.createContext("/") { exchange ->
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${destination.address.port}/first")
            exchange.sendResponseHeaders(307, -1)
            exchange.close()
        }
        source.start()
        try {
            val model = HttpRequestModel(
                url = "http://127.0.0.1:${source.address.port}/",
                auth = HttpAuth.OAuth1("consumer", "secret", "token", "token-secret", "HMAC-SHA256")
            )
            val outcome = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
                .execute(model, hook = HttpSafetyHook.ALLOW)
            assertIs<HttpOutcome.Success>(outcome)
            assertEquals(listOf("", ""), received)
        } finally {
            source.stop(0)
            destination.stop(0)
        }
    }
}
