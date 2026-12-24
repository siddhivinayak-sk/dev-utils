package com.sk.devutils.util.http

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EdgeGridSignerTest {
    private val auth = HttpAuth.EdgeGrid(
        "akab-client-token-xxx-xxxxxxxxxxxxxxxx", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx=",
        "akab-access-token-xxx-xxxxxxxxxxxxxxxx"
    )
    private val instant = Instant.parse("2014-03-21T19:34:21Z")
    private val nonce = "nonce-xx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
    private val host = "akaa-baseurl-xxxxxxxxxxx-xxxxxxxxxxxxx.luna.akamaiapis.net"

    @Test
    fun `matches Akamai GET and POST signing vectors`() {
        val get = EdgeGridSigner.authorization(
            "GET", URI("https://$host/testapi/v1/t1?p1=1&p2=2"), emptyMap(), ByteArray(0), auth, instant, nonce
        )
        assertTrue(get.endsWith("signature=hKDH1UlnQySSHjvIcZpDMbQHihTQ0XyVAKZaApabdeA="))
        val post = EdgeGridSigner.authorization(
            "POST", URI("https://$host/testapi/v1/t3"), emptyMap(), "datadatadatadatadatadatadatadata".toByteArray(),
            auth, instant, nonce
        )
        assertTrue(post.endsWith("signature=hXm4iCxtpN22m4cbZb4lVLW5rhX8Ca82vCFqXzSTPe4="))
    }

    @Test
    fun `round trips configuration and masks credentials`() {
        val request = HttpRequestModel(url = "https://$host/", auth = auth.copy(headersToSign = listOf("X-Test"), maxBodyBytes = 10))
        assertEquals(request.auth, HttpModelJson.fromJson(HttpModelJson.toJson(request, true)).auth)
        val masked = HttpModelJson.toJson(request, false).toString()
        assertFalse(masked.contains(auth.clientToken))
        assertFalse(masked.contains(auth.clientSecret))
        assertFalse(masked.contains(auth.accessToken))
        val collection = HttpCollection("edgegrid", listOf(CollectionItem.Request(request)))
        val exported = PostmanExporter.exportCollection(collection, includeSecrets = true).text
        val imported = PostmanImporter().importCollection(exported).collection
        assertEquals(request.auth, (imported.items.single() as CollectionItem.Request).model.auth)
    }

    @Test
    fun `resigns same origin redirects and strips credentials across origins`() {
        val destinationHeaders = CopyOnWriteArrayList<String>()
        val destination = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        destination.createContext("/") { exchange ->
            destinationHeaders += exchange.requestHeaders.getFirst("Authorization") ?: ""
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        destination.start()
        val sourceHeaders = CopyOnWriteArrayList<String>()
        val source = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        source.createContext("/") { exchange ->
            sourceHeaders += exchange.requestHeaders.getFirst("Authorization") ?: ""
            exchange.responseHeaders.add(
                "Location",
                if (exchange.requestURI.path == "/start") "/next" else "http://127.0.0.1:${destination.address.port}/"
            )
            exchange.sendResponseHeaders(307, -1)
            exchange.close()
        }
        source.start()
        try {
            val model = HttpRequestModel(url = "http://127.0.0.1:${source.address.port}/start", auth = auth)
            val outcome = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
                .execute(model, hook = HttpSafetyHook.ALLOW)
            assertIs<HttpOutcome.Success>(outcome)
            assertEquals(2, sourceHeaders.size)
            assertTrue(sourceHeaders.all { it.startsWith("EG1-HMAC-SHA256 ") })
            assertTrue(sourceHeaders[0] != sourceHeaders[1])
            assertEquals(listOf(""), destinationHeaders)
        } finally {
            source.stop(0)
            destination.stop(0)
        }
    }
}
