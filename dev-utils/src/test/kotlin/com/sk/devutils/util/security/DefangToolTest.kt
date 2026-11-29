package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DefangToolTest {
    private val tool = DefangTool()

    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest =
        UtilityRequest(text.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun refangOptions(): Map<String, String> = mapOf(DefangTool.MODE to DefangMode.REFANG.name)

    @Test
    fun descriptorDeclaresSecurityToolWithModeOption() {
        val descriptor = tool.descriptor
        assertEquals("defang", descriptor.id)
        assertEquals(UtilityCategory.SECURITY, descriptor.category)
        assertTrue(descriptor.isSecurityTool)
        assertEquals(InputKind.TEXT, descriptor.inputKind)
        val mode = descriptor.options.single() as UtilityOption.Choice
        assertEquals(listOf("DEFANG", "REFANG"), mode.values)
        assertEquals("DEFANG", mode.default)
        assertFalse(descriptor.displayName.startsWith("utility."))
        assertFalse(mode.label.startsWith("utility."))
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun defangsEachIndicatorType() {
        val cases = mapOf(
            "http://example.com/a.html?x=1.2" to "hxxp[://]example[.]com/a.html?x=1.2",
            "HTTPS://Sub.Example.CO.UK:8443/p" to "HXXPS[://]Sub[.]Example[.]CO[.]UK:8443/p",
            "ftp://user@files.example.org/x.zip" to "fxp[://]user@files[.]example[.]org/x.zip",
            "http://[2001:db8::1]:80/" to "hxxp[://][2001:db8::1]:80/",
            "evil.example.net" to "evil[.]example[.]net",
            "192.168.10.1" to "192[.]168[.]10[.]1",
            "2001:db8::ff00:42" to "2001[:]db8[:][:]ff00[:]42",
            "john.doe@mail.example.com" to "john.doe[@]mail[.]example[.]com"
        )
        for ((plain, defanged) in cases) {
            assertEquals(defanged, DefangCodec.defang(plain), plain)
            assertEquals(plain, DefangCodec.refang(defanged), defanged)
        }
    }

    @Test
    fun leavesNonIndicatorTextUnchanged() {
        val text = "See report.pdf and README.md, version 1.2.3, pi 3.14, e.g. this. Done.Today at 12:30:45 " +
            "on 00:1a:2b:3c:4d:5e with a[:] and 1.2.3.4.5 or 256.1.1.1 and std::string."
        assertEquals(text, DefangCodec.defang(text))
        assertEquals(text, DefangCodec.refang(text))
    }

    @Test
    fun defangsOnlyIndicatorsInsideProse() {
        val text = "Beacon to http://bad.example.com/x, then 10.0.0.5:443 (see archive.zip)."
        val expected = "Beacon to hxxp[://]bad[.]example[.]com/x, then 10[.]0[.]0[.]5:443 (see archive.zip)."
        assertEquals(expected, DefangCodec.defang(text))
        assertEquals(text, DefangCodec.refang(expected))
        val bracketed = "[link](https://example.com)."
        assertEquals("[link](hxxps[://]example[.]com).", DefangCodec.defang(bracketed))
    }

    @Test
    fun defangIsIdempotentAndCanonicalisesVariants() {
        val defanged = "hxxps[://]example[.]com 1[.]2[.]3[.]4 a[@]b[.]org fe80[:][:]1"
        assertEquals(defanged, DefangCodec.defang(defanged))
        assertEquals(defanged, DefangCodec.defang(DefangCodec.defang("https://example.com 1.2.3.4 a@b.org fe80::1")))
        assertEquals("hxxp[://]example[.]com", DefangCodec.defang("hXXp://example(.)com"))
    }

    @Test
    fun refangAcceptsCommonVariants() {
        val cases = mapOf(
            "hXXp[://]example[.]com" to "http://example.com",
            "hxxps[:]//evil{.}example(.)org/a" to "https://evil.example.org/a",
            "HXXP://EXAMPLE[DOT]COM" to "HTTP://EXAMPLE.COM",
            "fxp[://]files[.]example[.]net" to "ftp://files.example.net",
            "john(at)example[dot]com" to "john@example.com",
            "jane[at]example(dot)com" to "jane@example.com",
            "10(.)0[.]0{.}1" to "10.0.0.1",
            "2001[:]db8[:][:]1" to "2001:db8::1"
        )
        for ((defanged, plain) in cases) {
            assertEquals(plain, DefangCodec.refang(defanged), defanged)
        }
    }

    @Test
    fun runReportsCountsByTypeForDefang() {
        val result = tool.run(request("http://a.example.com and b.example.org and 8.8.8.8 and x@y.com and ::1"))
        assertEquals(
            "hxxp[://]a[.]example[.]com and b[.]example[.]org and 8[.]8[.]8[.]8 and x[@]y[.]com and [:][:]1",
            result.output.toString(Charsets.UTF_8)
        )
        assertEquals("DEFANG", result.details[DefangTool.DETAIL_MODE])
        assertEquals("5", result.details[DefangTool.DETAIL_FOUND])
        assertEquals("5", result.details[DefangTool.DETAIL_CHANGED])
        for (type in listOf("URL", "EMAIL", "IPV4", "IPV6", "DOMAIN")) {
            assertEquals("1", result.details["${DefangTool.DETAIL_CHANGED_PREFIX}$type"], type)
        }
        assertFalse(result.details.containsKey("${DefangTool.DETAIL_CHANGED_PREFIX}OTHER"))
        assertTrue(result.warnings.isEmpty())
        val preview = result.preview as PreviewModel.KeyValueTable
        assertEquals(5, preview.rows.size)
        assertTrue(preview.rows.all { it.second == "1" })
    }

    @Test
    fun runRefangsAndCountsOtherMarkedText() {
        val result = tool.run(request("hxxp[://]a[.]example[.]com and report[.]pdf", refangOptions()))
        assertEquals("http://a.example.com and report.pdf", result.output.toString(Charsets.UTF_8))
        assertEquals("1", result.details["${DefangTool.DETAIL_CHANGED_PREFIX}URL"])
        assertEquals("1", result.details["${DefangTool.DETAIL_CHANGED_PREFIX}OTHER"])
        assertEquals("2", result.details[DefangTool.DETAIL_CHANGED])
    }

    @Test
    fun warnsWhenNothingChanged() {
        val plain = tool.run(request("nothing to see here"))
        assertEquals("nothing to see here", plain.output.toString(Charsets.UTF_8))
        assertEquals(1, plain.warnings.size)
        val already = tool.run(request("example[.]com"))
        assertEquals("1", already.details[DefangTool.DETAIL_FOUND])
        assertEquals("0", already.details[DefangTool.DETAIL_CHANGED])
        assertTrue(already.warnings.single().contains("1"))
        assertTrue(already.warnings.single() != plain.warnings.single())
        val refang = tool.run(request("example.com", refangOptions()))
        assertEquals("example.com", refang.output.toString(Charsets.UTF_8))
        assertEquals(1, refang.warnings.size)
    }

    @Test
    fun rejectsUnknownModeAndHonoursCancellation() {
        val bad = request("x", mapOf(DefangTool.MODE to "SIDEWAYS"))
        assertEquals(DefangTool.MODE, tool.validate(bad).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        assertTrue(tool.validate(request("x", refangOptions())).isEmpty())
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<RegexCancelledException> { tool.run(request("a.example.com ".repeat(2000), cancellation = cancelled)) }
    }
}
