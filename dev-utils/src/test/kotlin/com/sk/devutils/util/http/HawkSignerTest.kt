package com.sk.devutils.util.http

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HawkSignerTest {
    private val auth = HttpAuth.Hawk(
        "dh37fgj492je", "werxhqb98rpaxn39848xrunpaw3489ruxnpa98w4rxn",
        extension = "some-app-ext-data"
    )
    private val uri = URI("http://example.com:8000/resource/1?b=1&a=2")

    @Test
    fun `matches published Hawk request and payload vectors`() {
        val header = HawkSigner.authorization("GET", uri, auth, 1353832234, "j4h3g2", null, null)
        assertTrue(header.contains("""mac="6R4rV5iE+NPoym+WwjeHzjAGXUtLNIxmo1vpMofpLAE=""""))
        val withPayload = HawkSigner.authorization(
            "POST", uri, auth.copy(hashPayload = true), 1353832234, "j4h3g2",
            "Text/Plain; charset=utf-8", "Thank you for flying Hawk".toByteArray()
        )
        assertTrue(withPayload.contains("""hash="Yi9LfIIFRtBEPt74PVmbTF/xVAwPn7ub15ePICfgnuY=""""))
        assertTrue(withPayload.contains("""mac="aSe1DERmZuRl3pI36/9BdZmnErTw3sNzOOAUlfeKjVw=""""))
    }

    @Test
    fun `persists configuration without disclosing keys in masked exports`() {
        val request = HttpRequestModel(url = uri.toString(), auth = auth.copy(hashPayload = true))
        assertEquals(request.auth, HttpModelJson.fromJson(HttpModelJson.toJson(request, true)).auth)
        assertFalse(HttpModelJson.toJson(request, false).toString().contains(auth.key))
        val collection = HttpCollection("hawk", listOf(CollectionItem.Request(request)))
        val exported = PostmanExporter.exportCollection(collection, includeSecrets = true).text
        val imported = PostmanImporter().importCollection(exported).collection
        assertEquals(request.auth, (imported.items.single() as CollectionItem.Request).model.auth)
        assertFailsWith<IllegalArgumentException> {
            HawkSigner.authorization("GET", uri, auth.copy(algorithm = "unsupported"), 1, "n", null, null)
        }
    }

    @Test
    fun `resigns same origin redirects and strips authorization across origins`() {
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
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        source.start()
        try {
            val model = HttpRequestModel(url = "http://127.0.0.1:${source.address.port}/start", auth = auth)
            val outcome = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
                .execute(model, hook = HttpSafetyHook.ALLOW)
            assertIs<HttpOutcome.Success>(outcome)
            assertEquals(2, sourceHeaders.size)
            assertTrue(sourceHeaders.all { it.startsWith("Hawk ") })
            assertTrue(sourceHeaders[0] != sourceHeaders[1])
            assertEquals(listOf(""), destinationHeaders)
        } finally {
            source.stop(0)
            destination.stop(0)
        }
    }
}
