package com.sk.devutils.util.http

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName

class PostmanRoundTripPropertyTest {

    private val word: Arb<String> = Arb.string(1..10, Codepoint.alphanumeric())
    private val freeText: Arb<String> = Arb.string(0..30, Codepoint.printableAscii())
    private val nonBlank: Arb<String> = Arb.string(1..12, Codepoint.alphanumeric())

    private val field: Arb<HttpField> = Arb.bind(word, nonBlank, Arb.boolean()) { n, v, e -> HttpField(n, v, e) }
    private val fields: Arb<List<HttpField>> = Arb.list(field, 0..4)
    private val headerFields: Arb<List<HttpField>> =
        Arb.list(Arb.bind(word.map { "X-$it" }, nonBlank, Arb.boolean()) { n, v, e -> HttpField(n, v, e) }, 0..4)

    private val rawTypes = Arb.element(
        "application/json",
        "application/xml",
        "text/html",
        "application/javascript",
        "text/plain"
    )

    private val bodies: Arb<HttpBody> = Arb.choice(
        Arb.constant(HttpBody.None),
        Arb.bind(freeText, rawTypes) { t, c -> HttpBody.Raw(t, c) },
        fields.map { HttpBody.Form(it) },
        Arb.list(
            Arb.bind(word, nonBlank) { n, v -> MultipartPart(n, text = v) },
            0..3
        ).map { HttpBody.Multipart(it) },
        word.map { HttpBody.Binary(Paths.get("data", "$it.bin")) },
        Arb.bind(freeText, freeText) { q, v -> HttpBody.GraphQl(q, v) }
    )

    private val auths: Arb<HttpAuth> = Arb.choice(
        Arb.constant(HttpAuth.None),
        Arb.bind(word, word) { u, p -> HttpAuth.Basic(u, p) },
        word.map { HttpAuth.Bearer(it) },
        Arb.bind(word, word, Arb.boolean()) { n, v, q -> HttpAuth.ApiKey(n, v, q) },
        Arb.bind(word, word) { u, p -> HttpAuth.Digest(u, p) },
        Arb.bind(word, word, word, word, nonBlank.orNull()) { a, s, r, svc, t -> HttpAuth.AwsSigV4(a, s, r, svc, t) }
    )

    private val requests: Arb<CollectionItem> = Arb.bind(
        word,
        Arb.element(HttpMethods.STANDARD),
        word.map { "https://$it.example.com/$it" },
        fields,
        headerFields,
        auths,
        bodies
    ) { name, method, url, query, headers, auth, body ->
        CollectionItem.Request(HttpRequestModel(name = name, method = method, url = url, query = query, headers = headers, auth = auth, body = body))
    }

    private fun items(depth: Int): Arb<List<CollectionItem>> =
        if (depth == 0) {
            Arb.list(requests, 0..3)
        } else {
            Arb.list(
                Arb.choice(requests, Arb.bind(word, items(depth - 1)) { n, children -> CollectionItem.Folder(n, children) }),
                0..3
            )
        }

    private val collections: Arb<HttpCollection> = Arb.bind(word, items(2)) { n, i -> HttpCollection(n, i) }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 12: Postman Collection export/import round trip (Validates: Requirements 26.11)")
    fun exportThenImportReturnsAnEquivalentCollection(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 100), collections) { collection ->
            val exported = PostmanExporter.exportCollection(collection, includeSecrets = true).text
            val imported = PostmanImporter().importCollection(exported).collection
            assertEquals(collection, imported)
        }
    }
}
