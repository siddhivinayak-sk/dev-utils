package com.sk.devutils.util.encoding
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
class HtmlEntityToolTest {
    private val tool = HtmlEntityTool()
    private fun request(
        text: String,
        options: Map<String, String>,
        charset: Charset = Charsets.UTF_8,
        cancellation: CancellationToken = CancellationToken.NEVER,
        progress: ProgressSink = ProgressSink.IGNORED
    ): UtilityRequest = UtilityRequest(text.toByteArray(charset), null, options, charset, cancellation, progress)
    private fun encodeOptions(set: HtmlEntitySet, scope: HtmlEntityScope, charset: String = "UTF-8") = mapOf(
        HtmlEntityTool.MODE to HtmlEntityMode.ENCODE.name,
        HtmlEntityTool.ENTITY_SET to set.name,
        HtmlEntityTool.SCOPE to scope.name,
        HtmlEntityTool.CHARSET to charset
    )
    private fun decodeOptions(charset: String = "UTF-8") = mapOf(
        HtmlEntityTool.MODE to HtmlEntityMode.DECODE.name,
        HtmlEntityTool.CHARSET to charset
    )
    @Test
    fun bundledTableHoldsTheHtml4EntitiesPlusApos() {
        assertEquals(253, HtmlEntityTable.size)
        assertContentEquals(intArrayOf(38), HtmlEntityTable.codePointsFor("amp"))
        assertContentEquals(intArrayOf(39), HtmlEntityTable.codePointsFor("apos"))
        assertContentEquals(intArrayOf(8364), HtmlEntityTable.codePointsFor("euro"))
        assertContentEquals(intArrayOf(201), HtmlEntityTable.codePointsFor("Eacute"))
        assertNull(HtmlEntityTable.codePointsFor("bogus"))
        val codePoints = HtmlEntityTable.names.map { HtmlEntityTable.codePointsFor(it)!!.single() }
        assertEquals(codePoints.size, codePoints.toSet().size)
        assertEquals("eacute", HtmlEntityTable.nameFor(233))
        assertNull(HtmlEntityTable.nameFor(0x1F600))
    }
    @Test
    fun descriptorDeclaresEncodingCategoryAndOptions() {
        val descriptor = tool.descriptor
        assertEquals("html-entity", descriptor.id)
        assertEquals(UtilityCategory.ENCODING, descriptor.category)
        assertEquals(listOf("mode", "entitySet", "scope", "charset"), descriptor.options.map { it.key })
        assertTrue(descriptor.options.last() is UtilityOption.Charset)
        assertEquals(listOf("NAMED", "DECIMAL", "HEXADECIMAL"), (descriptor.options[1] as UtilityOption.Choice).values)
        assertEquals(false, tool.supportsStreaming())
    }
    @Test
    fun reservedScopeEncodesOnlyReservedCharactersInEachEntitySet() {
        val text = "<a title=\"Tom & Jerry's\">café</a>"
        assertEquals(
            "&lt;a title=&quot;Tom &amp; Jerry&apos;s&quot;&gt;café&lt;/a&gt;",
            HtmlEntityCodec.encode(text, HtmlEntitySet.NAMED, HtmlEntityScope.RESERVED, Charsets.UTF_8).text
        )
        assertEquals(
            "&#60;a title=&#34;Tom &#38; Jerry&#39;s&#34;&#62;café&#60;/a&#62;",
            HtmlEntityCodec.encode(text, HtmlEntitySet.DECIMAL, HtmlEntityScope.RESERVED, Charsets.UTF_8).text
        )
        assertEquals(
            "&#x3C;a title=&#x22;Tom &#x26; Jerry&#x27;s&#x22;&#x3E;café&#x3C;/a&#x3E;",
            HtmlEntityCodec.encode(text, HtmlEntitySet.HEXADECIMAL, HtmlEntityScope.RESERVED, Charsets.UTF_8).text
        )
    }
    @Test
    fun nonAsciiScopeEncodesEveryNonAsciiCodePoint() {
        val text = "café € \uD83D\uDE00"
        val named = HtmlEntityCodec.encode(text, HtmlEntitySet.NAMED, HtmlEntityScope.NON_ASCII, Charsets.UTF_8)
        assertEquals("caf&eacute; &euro; &#128512;", named.text)
        assertEquals(3, named.entities)
        assertEquals(1, named.numericFallbacks)
        assertEquals(
            "caf&#xE9; &#x20AC; &#x1F600;",
            HtmlEntityCodec.encode(text, HtmlEntitySet.HEXADECIMAL, HtmlEntityScope.NON_ASCII, Charsets.UTF_8).text
        )
    }
    @Test
    fun reservedScopeAlsoEncodesCharactersTheTargetCharsetCannotHold() {
        val encoded = HtmlEntityCodec.encode("café €", HtmlEntitySet.NAMED, HtmlEntityScope.RESERVED, Charsets.ISO_8859_1)
        assertEquals("café &euro;", encoded.text)
        val ascii = HtmlEntityCodec.encode("café", HtmlEntitySet.DECIMAL, HtmlEntityScope.RESERVED, Charsets.US_ASCII)
        assertEquals("caf&#233;", ascii.text)
    }
    @Test
    fun decodeResolvesNamedDecimalAndHexadecimalReferences() {
        val decoded = HtmlEntityCodec.decode("&lt;p&gt; caf&eacute; &#8364; &#x1F600; &#X41; &#0065;&apos;")
        assertEquals("<p> café € \uD83D\uDE00 A A'", decoded.text)
        assertEquals(8, decoded.resolved)
        assertEquals(0, decoded.unresolved)
    }
    @Test
    fun decodeLeavesUnknownAndMalformedReferencesUnchanged() {
        val text = "&bogus; &#0; &#x110000; &#99999999999; & &amp &#65 &# &#x; &; &1x; tail&"
        val decoded = HtmlEntityCodec.decode(text)
        assertEquals(text, decoded.text)
        assertEquals(4, decoded.unresolved)
        assertEquals(0, decoded.resolved)
    }
    @Test
    fun loneSurrogatesSurviveEncodeThenDecode() {
        val text = "a\uD800b\uDFFFc"
        val encoded = HtmlEntityCodec.encode(text, HtmlEntitySet.NAMED, HtmlEntityScope.RESERVED, Charsets.UTF_8)
        assertEquals("a&#55296;b&#57343;c", encoded.text)
        assertEquals(text, HtmlEntityCodec.decode(encoded.text).text)
    }
    @Test
    fun runEncodesBytesAndReportsDetails() {
        val result = tool.run(request("1 < 2 & ü", encodeOptions(HtmlEntitySet.NAMED, HtmlEntityScope.NON_ASCII)))
        assertEquals("1 &lt; 2 &amp; &uuml;", result.output.toString(Charsets.UTF_8))
        assertEquals("3", result.details[HtmlEntityTool.DETAIL_ENTITIES])
        assertEquals("0", result.details[HtmlEntityTool.DETAIL_FALLBACKS])
        assertEquals("NAMED", result.details[HtmlEntityTool.ENTITY_SET])
        assertTrue(result.warnings.isEmpty())
    }
    @Test
    fun runDecodesInTheEditorCharsetAndWarnsAboutLeftovers() {
        val text = "&eacute; &euro; &nope;"
        val result = tool.run(request(text, decodeOptions("ISO-8859-1"), Charsets.UTF_16))
        assertEquals("é € &nope;", result.output.toString(Charsets.UTF_16))
        assertEquals("2", result.details[HtmlEntityTool.DETAIL_RESOLVED])
        assertEquals("1", result.details[HtmlEntityTool.DETAIL_UNRESOLVED])
        assertEquals(2, result.warnings.size)
        assertTrue(result.warnings.all { it.isNotBlank() && !it.startsWith("utility.") })
    }
    @Test
    fun runEncodeThenDecodeReproducesTheInputBytes() {
        val text = "<b>\"Ünïcødé\" & 'quotes' \uD83D\uDE00</b>"
        for (set in HtmlEntitySet.entries) {
            for (scope in HtmlEntityScope.entries) {
                val encoded = tool.run(request(text, encodeOptions(set, scope)))
                val decoded = tool.run(UtilityRequest(encoded.output, null, decodeOptions(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED))
                assertEquals(text, decoded.output.toString(Charsets.UTF_8), "$set $scope")
            }
        }
    }
    @Test
    fun decodedCharsOutsideEditorCharsetFailWithClassifiedError() {
        val error = assertFailsWith<CharacterCodingException> {
            tool.run(request("&euro;", decodeOptions(), Charsets.ISO_8859_1))
        }
        assertEquals(FailureKind.RESOURCE, RemediationCatalog.kindOf(error))
        val notice = RemediationCatalog.noticeFor(HtmlEntityTool.ID, error, null)
        assertTrue(notice.remediation.contains("UTF-8"))
    }
    @Test
    fun invalidOptionsProduceFindingsAndRunRejectsThem() {
        val options = mapOf(
            HtmlEntityTool.MODE to "SIDEWAYS",
            HtmlEntityTool.SCOPE to "SOME",
            HtmlEntityTool.CHARSET to "no-such-charset"
        )
        val findings = tool.validate(request("x", options))
        assertEquals(listOf("mode", "scope", "charset"), findings.map { it.optionKey })
        assertEquals(listOf("ENCODE", "DECODE"), findings.first().allowedValues)
        assertTrue(tool.validate(request("x", emptyMap())).isEmpty())
        val error = assertFailsWith<IllegalArgumentException> { tool.run(request("x", options)) }
        assertEquals(FailureKind.VALIDATION, RemediationCatalog.kindOf(error))
    }
    @Test
    fun defaultsEncodeReservedCharactersAsNamedEntities() {
        val result = tool.run(request("a&b", emptyMap()))
        assertEquals("a&amp;b", result.output.toString(Charsets.UTF_8))
    }
    @Test
    fun cancellationStopsLargeInputAndProgressIsReported() {
        val large = "&amp;é".repeat(20_000)
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(large, decodeOptions(), cancellation = cancelled)) }
        assertFailsWith<CancellationException> {
            tool.run(request(large, encodeOptions(HtmlEntitySet.HEXADECIMAL, HtmlEntityScope.NON_ASCII), cancellation = cancelled))
        }
        val reports = mutableListOf<Int>()
        tool.run(request(large, decodeOptions(), progress = { reports += it }))
        assertTrue(reports.isNotEmpty())
        assertEquals(100, reports.last())
        assertTrue(reports.all { it in 0..100 })
    }
}
