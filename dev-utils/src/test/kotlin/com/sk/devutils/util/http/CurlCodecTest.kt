package com.sk.devutils.util.http

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class CurlCodecTest {
    private val model = HttpRequestModel(
        method = "POST",
        url = "https://api.example.com/items",
        query = listOf(HttpField("page", "1 2")),
        headers = listOf(HttpField("X-Trace", "it's \"ok\"")),
        auth = HttpAuth.Basic("alice", "s3cret"),
        cookies = listOf(HttpField("sid", "abc")),
        body = HttpBody.Raw("{\"a\": \"it's\"}", "application/json"),
        options = HttpRequestOptions(followRedirects = true, decompressResponse = true)
    )

    @ParameterizedTest
    @EnumSource(ShellDialect::class)
    fun roundTripsInEveryDialect(dialect: ShellDialect) {
        val text = CurlCodec.render(model, dialect, includeSecrets = true)
        val back = CurlCodec.parse(text, dialect)
        assertTrue(back.warnings.isEmpty())
        assertEquals(model.method, back.request.method)
        assertEquals("https://api.example.com/items?page=1+2", back.request.url)
        assertEquals(model.headers, back.request.headers)
        assertEquals(model.auth, back.request.auth)
        assertEquals(model.cookies, back.request.cookies)
        assertEquals(model.body, back.request.body)
        assertTrue(back.request.options.followRedirects)
    }

    @Test
    fun parsesFormBodyAndWarnsOnUnknownFlag() {
        val result = CurlCodec.parse("curl -sS --frobnicate -X PUT -d 'a=1&b=x%20y' https://h.test/p")
        assertEquals("PUT", result.request.method)
        assertEquals(HttpBody.Form(listOf(HttpField("a", "1"), HttpField("b", "x y"))), result.request.body)
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings[0].contains("--frobnicate"))
    }

    @Test
    fun masksSecretsByDefault() {
        val text = CurlCodec.render(model)
        assertFalse(text.contains("s3cret"))
        assertTrue(text.contains(SecretMasker.MASK))
    }

    @ParameterizedTest
    @EnumSource(ShellDialect::class)
    fun sessionExportsCurrentRequestWithMaskingInEachDialect(dialect: ShellDialect) {
        val session = HttpClientSession()
        val masked = session.generateCode(model, CodeLanguage.CURL, dialect)
        assertFalse(masked.contains("s3cret"))
        assertTrue(masked.contains("api.example.com"))
        session.reveal = true
        val revealed = session.generateCode(model, CodeLanguage.CURL, dialect)
        assertEquals(model.auth, CurlCodec.parse(revealed, dialect).request.auth)
    }

    @ParameterizedTest
    @EnumSource(CodeLanguage::class)
    fun generatesCodeWithoutSecretsByDefault(language: CodeLanguage) {
        val bearer = model.copy(auth = HttpAuth.Bearer("tok-123"))
        val masked = HttpCodeGenerator.generate(bearer, language)
        assertTrue(masked.contains("api.example.com"))
        assertFalse(masked.contains("tok-123"))
        assertTrue(HttpCodeGenerator.generate(bearer, language, includeSecrets = true).contains("tok-123"))
    }
}
