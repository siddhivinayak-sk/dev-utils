package com.sk.devutils.util.encoding

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.CharacterCodingException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class UrlToolTest {
    private val tool = UrlTool()

    private fun request(
        text: String,
        mode: String,
        scope: String = UrlTool.SCOPE_COMPONENT,
        charset: String = UrlTool.DEFAULT_CHARSET,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(UrlTool.OPTION_MODE to mode, UrlTool.OPTION_SCOPE to scope, UrlTool.OPTION_CHARSET to charset),
        charset = Charsets.UTF_8,
        cancellation = cancellation,
        progress = ProgressSink.IGNORED
    )

    private fun output(request: UtilityRequest): String = tool.run(request).output.toString(Charsets.UTF_8)

    @Test
    fun descriptorDeclaresEncodingToolWithModeScopeAndCharset() {
        val descriptor = tool.descriptor
        assertEquals("url", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(listOf("mode", "scope", "charset"), descriptor.options.map { it.key })
        val mode = descriptor.options.first() as UtilityOption.Choice
        assertEquals(listOf("encode", "decode", "parse", "build-from-pairs", "parse-components"), mode.values)
        assertTrue(descriptor.options.last() is UtilityOption.Charset)
        assertTrue(!tool.supportsStreaming())
    }

    @Test
    fun componentEncodingEscapesReservedCharacters() {
        assertEquals("a%20b%26c%3Dd%2F%C3%A9~", output(request("a b&c=d/é~", UrlTool.MODE_ENCODE)))
        assertEquals("caf%E9", output(request("café", UrlTool.MODE_ENCODE, charset = "ISO-8859-1")))
    }

    @Test
    fun fullUrlEncodingPreservesStructure() {
        val encoded = output(request("https://ex.com/a b?q=é&x=1#f", UrlTool.MODE_ENCODE, UrlTool.SCOPE_FULL_URL))
        assertEquals("https://ex.com/a%20b?q=%C3%A9&x=1#f", encoded)
        val result = tool.run(request("a b", UrlTool.MODE_ENCODE, UrlTool.SCOPE_FULL_URL))
        assertEquals(UrlTool.SCOPE_FULL_URL, result.details["scope"])
        assertNull(result.preview)
    }

    @Test
    fun decodeHandlesEscapesLiteralsAndCharsets() {
        assertEquals("café ++x", output(request("caf%C3%A9%20%2B+x", UrlTool.MODE_DECODE)))
        assertEquals("日本語", output(request("日本%E8%AA%9E", UrlTool.MODE_DECODE)))
        assertEquals("café", output(request("caf%E9", UrlTool.MODE_DECODE, charset = "ISO-8859-1")))
        assertEquals("", output(request("", UrlTool.MODE_DECODE)))
    }

    @Test
    fun decodeReportsFirstInvalidEscapeWithPosition() {
        val findings = tool.validate(request("ab\ncd%4G", UrlTool.MODE_DECODE))
        assertEquals(1, findings.size)
        assertEquals(TextPosition(2, 5), findings.single().position)
        assertTrue(findings.single().reason.contains("\"G\""))
        val incomplete = tool.validate(request("abc%4", UrlTool.MODE_DECODE)).single()
        assertEquals(TextPosition(1, 4), incomplete.position)
        val notice = RemediationCatalog.noticeFor(UrlTool.ID, incomplete)
        assertEquals(TextPosition(1, 4), notice.position)
        assertTrue(notice.remediation.contains("%25"))
        val thrown = assertFailsWith<UrlPercentEscapeException> { tool.run(request("ab\ncd%4G", UrlTool.MODE_DECODE)) }
        assertEquals(TextPosition(2, 5), thrown.position)
        assertEquals(7, thrown.errorOffset)
        assertEquals(FailureKind.FORMAT, RemediationCatalog.kindOf(thrown))
        assertTrue(RemediationCatalog.noticeFor(UrlTool.ID, thrown, null).remediation.contains("%25"))
    }

    @Test
    fun parseShowsQueryPairsInTable() {
        val text = "https://ex.com/p?a=1&b=hello+world&c=%C3%A9&flag&&d=#frag\n"
        val result = tool.run(request(text, UrlTool.MODE_PARSE))
        val expected = listOf("a" to "1", "b" to "hello world", "c" to "é", "flag" to "", "d" to "")
        assertEquals(PreviewModel.KeyValueTable(expected), result.preview)
        assertEquals("a=1\nb=hello world\nc=é\nflag=\nd=", result.output.toString(Charsets.UTF_8))
        assertEquals("5", result.details["pairs"])
        assertTrue(result.warnings.isEmpty())
        assertEquals(listOf("k" to "v"), (tool.run(request("?k=v", UrlTool.MODE_PARSE)).preview as PreviewModel.KeyValueTable).rows)
    }

    @Test
    fun parseWithoutQueryWarnsAndInvalidEscapeIsPositioned() {
        val empty = tool.run(request("https://ex.com/path", UrlTool.MODE_PARSE))
        assertEquals(PreviewModel.KeyValueTable(emptyList()), empty.preview)
        assertEquals(1, empty.warnings.size)
        assertTrue(tool.run(request("   ", UrlTool.MODE_PARSE)).warnings.isNotEmpty())
        val finding = tool.validate(request("x=1&y=%Z1", UrlTool.MODE_PARSE)).single()
        assertEquals(TextPosition(1, 8), finding.position)
    }

    @Test
    fun parseComponentsPreservesRawPartsAndWarnsAboutUserInformation() {
        val result = tool.run(request("https://user:pass@[2001:db8::1]:8443/a%2Fb?x=1&x=2+#frag", UrlTool.MODE_COMPONENTS))
        val json = JsonMapper.builder().build().readTree(result.output)
        assertEquals("https", json.get("scheme").asString())
        assertTrue(json.get("host").asString().contains("2001:db8::1"))
        assertEquals(8443, json.get("port").asInt())
        assertEquals("user:pass", json.get("userInfo").asString())
        assertEquals("/a%2Fb", json.get("path").asString())
        assertEquals("x=1&x=2+", json.get("query").asString())
        assertEquals("frag", json.get("fragment").asString())
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun parseComponentsHandlesRelativeOpaqueAndUnrecognizedAuthorities() {
        val mapper = JsonMapper.builder().build()
        val relative = mapper.readTree(tool.run(request("/path?", UrlTool.MODE_COMPONENTS)).output)
        assertEquals(false, relative.get("absolute").asBoolean())
        assertEquals("", relative.get("query").asString())
        assertTrue(relative.get("fragment").isNull)
        val opaque = mapper.readTree(tool.run(request("mailto:user@example.com#", UrlTool.MODE_COMPONENTS)).output)
        assertTrue(opaque.get("opaque").asBoolean())
        assertEquals("user@example.com", opaque.get("schemeSpecificPart").asString())
        assertEquals("", opaque.get("fragment").asString())
        val nonAscii = tool.run(request("https://世界.example/", UrlTool.MODE_COMPONENTS))
        assertTrue(mapper.readTree(nonAscii.output).get("host").isNull)
        assertTrue(nonAscii.warnings.isNotEmpty())
        assertTrue(tool.validate(request("https://example.com/%ZZ", UrlTool.MODE_COMPONENTS)).isNotEmpty())
        assertTrue(tool.validate(request("", UrlTool.MODE_COMPONENTS)).isNotEmpty())
        assertTrue(tool.validate(request("x".repeat(1_000_001), UrlTool.MODE_COMPONENTS)).isNotEmpty())
    }

    @Test
    fun buildFromPairsEncodesEachNameAndValue() {
        val result = tool.run(request("a=1\r\nb=hello world\n\nflag\nc=x=y&z", UrlTool.MODE_BUILD))
        assertEquals("a=1&b=hello%20world&flag&c=x%3Dy%26z", result.output.toString(Charsets.UTF_8))
        val rows = listOf("a" to "1", "b" to "hello world", "flag" to "", "c" to "x=y&z")
        assertEquals(PreviewModel.KeyValueTable(rows), result.preview)
        val reparsed = tool.run(request(result.output.toString(Charsets.UTF_8), UrlTool.MODE_PARSE))
        assertEquals(PreviewModel.KeyValueTable(rows), reparsed.preview)
        assertTrue(tool.validate(request("a=%", UrlTool.MODE_BUILD)).isEmpty())
    }

    @Test
    fun invalidOptionsAreReportedAndRejected() {
        val findings = tool.validate(request("x", "bogus", "everything", "no-such-charset"))
        assertEquals(listOf("mode", "scope", "charset"), findings.map { it.optionKey })
        assertEquals(UrlTool.MODES, findings[0].allowedValues)
        assertEquals(UrlTool.SCOPES, findings[1].allowedValues)
        assertTrue(tool.validate(request("x", UrlTool.MODE_ENCODE, charset = "bad name!")).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request("x", "bogus")) }
    }

    @Test
    fun undecodableBytesAndCancellationFail() {
        assertTrue(tool.validate(request("%FF", UrlTool.MODE_DECODE)).isEmpty())
        assertFailsWith<CharacterCodingException> { tool.run(request("%FF", UrlTool.MODE_DECODE)) }
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request("a b", UrlTool.MODE_ENCODE, cancellation = cancelled)) }
        assertFailsWith<CancellationException> { tool.run(request("a=1", UrlTool.MODE_BUILD, cancellation = cancelled)) }
        assertFailsWith<CancellationException> { tool.run(request("a=1", UrlTool.MODE_PARSE, cancellation = cancelled)) }
        assertFailsWith<CancellationException> { tool.run(request("é", UrlTool.MODE_DECODE, cancellation = cancelled)) }
    }
}
