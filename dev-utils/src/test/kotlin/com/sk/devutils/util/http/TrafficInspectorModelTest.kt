package com.sk.devutils.util.http

import java.net.URI
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrafficInspectorModelTest {
    private fun exchange(
        method: String = "GET",
        url: String = "https://example.com/a",
        status: Int? = 200,
        requestHeaders: List<HttpField> = emptyList(),
        responseHeaders: List<HttpField> = emptyList(),
        responseBody: ByteArray = ByteArray(0)
    ) = HttpExchange(
        startedAt = Instant.parse("2025-01-01T00:00:00Z"),
        method = method,
        url = url,
        requestHeaders = requestHeaders,
        status = status,
        statusText = "OK",
        responseHeaders = responseHeaders,
        responseBody = CappedBody.of(responseBody)
    )

    @Test
    fun `ring buffer drops oldest beyond capacity and caps bodies`() {
        val store = HttpExchangeStore(capacity = 3, bodyCapBytes = 4)
        repeat(5) { store.add(exchange(url = "https://h/$it", responseBody = ByteArray(10))) }
        val items = store.snapshot()
        assertEquals(listOf("https://h/2", "https://h/3", "https://h/4"), items.map { it.url })
        assertEquals(4, items[0].responseBody.bytes.size)
        assertEquals(10, items[0].responseBody.totalSize)
        assertTrue(items[0].responseBody.truncated)
        assertEquals(500, HttpExchangeStore().capacity)
        assertEquals(2 * 1024 * 1024, HttpExchangeStore().bodyCapBytes)
    }

    @Test
    fun `redirect hops and failures become exchanges`() {
        val store = HttpExchangeStore()
        val model = HttpRequestModel(method = "POST", url = "https://a.test/x")
        val result = HttpResult(
            200, mapOf("Content-Encoding" to listOf("gzip")), URI("https://b.test/y"),
            listOf(RedirectHop(URI("https://b.test/y"), 302)), ByteArray(3), ByteArray(9), emptyList(), 5, 1,
            ResponseEvaluator.evaluate(emptyList(), emptyList(), 200, emptyMap(), ByteArray(0)), emptyList()
        )
        val chain = store.record(model, HttpOutcome.Success(result))
        assertEquals(2, chain.size)
        assertEquals(302, chain[0].status)
        assertTrue(chain[0].redirect)
        assertEquals("GET", chain[1].method)
        assertEquals("https://b.test/y", chain[1].url)
        assertTrue(chain[1].compressed)
        assertEquals(3, chain[1].encodedSize)
        assertEquals(9, chain[1].decodedSize)
        val failed = store.record(model, HttpOutcome.Failure(HttpFailure(FailureStage.DNS, "no host"), 1))
        assertNull(failed.single().status)
        assertTrue(failed.single().failure!!.contains("DNS"))
    }

    @Test
    fun `filters, masking and reveal`() {
        val model = TrafficInspectorModel()
        val a = model.store.add(
            exchange(requestHeaders = listOf(HttpField("Authorization", "Bearer abc")), responseBody = "hello".toByteArray())
        )
        model.store.add(exchange(method = "POST", url = "https://other.org/b", status = 404))
        assertEquals(2, model.rows().size)
        model.filter = ExchangeFilter(methods = setOf("POST"))
        assertEquals(1, model.rows().size)
        model.filter = ExchangeFilter(statusClasses = setOf(2), host = "example", text = "HELLO")
        assertEquals(listOf(a.id), model.rows().map { it.id })
        assertFalse(model.detail(a.id)!!.requestText.contains("abc"))
        model.reveal = true
        assertTrue(model.detail(a.id)!!.requestText.contains("Bearer abc"))
        assertEquals("not available", model.detail(a.id)!!.phases.first().display)
        model.clear()
        assertEquals(0, model.store.size())
    }

    @Test
    fun `compare marks added removed and changed headers`() {
        val model = TrafficInspectorModel()
        val a = model.store.add(exchange(requestHeaders = listOf(HttpField("A", "1"), HttpField("B", "1"), HttpField("S", "1"))))
        val b = model.store.add(exchange(requestHeaders = listOf(HttpField("a", "1"), HttpField("B", "2"), HttpField("C", "1"))))
        val diff = model.compare(a.id, b.id)!!.requestHeaderDiff.associate { it.name to it.change }
        assertEquals(HeaderChange.SAME, diff["A"])
        assertEquals(HeaderChange.CHANGED, diff["B"])
        assertEquals(HeaderChange.REMOVED, diff["S"])
        assertEquals(HeaderChange.ADDED, diff["C"])
    }

    @Test
    fun `har round trip keeps method url status headers and body and masks secrets`() {
        val model = TrafficInspectorModel()
        val binary = byteArrayOf(0, -1, -2, 5)
        val a = model.store.add(
            exchange(
                method = "POST",
                requestHeaders = listOf(HttpField("Authorization", "Bearer abc"), HttpField("Content-Type", "text/plain")),
                responseHeaders = listOf(HttpField("Set-Cookie", "a=b"), HttpField("Set-Cookie", "c=d")),
                responseBody = binary
            ).copy(requestBody = CappedBody.of("ünï".toByteArray()))
        )
        val b = model.store.add(exchange(status = null).copy(failure = "TLS: bad"))
        val full = HarCodec.import(model.export(listOf(a.id, b.id), includeSecrets = true))
        assertEquals(2, full.size)
        assertEquals(a.copy(id = 0), full[0].copy(id = 0))
        assertNull(full[1].status)
        val masked = model.export(listOf(a.id))
        assertFalse(masked.contains("abc"))
        assertFalse(masked.contains("a=b"))
        assertTrue(masked.contains("\"version\" : \"1.2\""))
    }

    @Test
    fun `query api key is recorded and masked in url`() {
        val model = TrafficInspectorModel()
        val request = HttpRequestModel(url = "https://u:pw@a.test/x?q=1", auth = HttpAuth.ApiKey("api_key", "s3cr3t", inQuery = true))
        val ex = model.store.record(request, HttpOutcome.Failure(HttpFailure(FailureStage.CONNECT, "refused"), 1)).single()
        assertEquals("https://u:pw@a.test/x?q=1&api_key=s3cr3t", ex.url)
        val row = model.rows().single().url
        assertFalse(row.contains("s3cr3t"))
        assertFalse(row.contains(":pw@"))
        assertTrue(row.contains("q=1"))
        assertFalse(model.export(listOf(ex.id)).contains("s3cr3t"))
        assertTrue(model.export(listOf(ex.id), includeSecrets = true).contains("s3cr3t"))
    }
}
