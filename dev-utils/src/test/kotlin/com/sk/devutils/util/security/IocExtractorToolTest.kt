package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.inspect.RegexCancelledException
import com.sk.devutils.util.inspect.RegexTimeoutException
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IocExtractorToolTest {
    private val tool = IocExtractorTool()

    private fun request(
        text: String,
        options: Map<String, String> = emptyMap(),
        cancellation: CancellationToken = CancellationToken.NEVER
    ): UtilityRequest =
        UtilityRequest(text.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun values(text: String, type: IocType): List<String> = tool.extract(text).getValue(type).map { it.value }

    @Test
    fun descriptorDeclaresSecurityTool() {
        val descriptor = tool.descriptor
        assertEquals("ioc-extractor", descriptor.id)
        assertEquals(UtilityCategory.SECURITY, descriptor.category)
        assertTrue(descriptor.isSecurityTool)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        assertEquals(listOf("export", "keepDefanged"), descriptor.options.map { it.key })
        assertFalse(descriptor.displayName.startsWith("utility."))
        assertFalse(tool.supportsStreaming())
    }

    @Test
    fun extractsEveryTypeIntoCountedGroups() {
        val text = """
            Beacon to https://evil.example.com/payload.bin?id=7 and http://198.51.100.7:8080/a from 10.0.0.5.
            Contact admin@corp.example.org, also see [2001:db8::1] and fe80::1.
            md5 $MD5 sha1 $SHA1
            sha256 $SHA256
            sha512 $SHA512
        """.trimIndent()
        val result = tool.run(request(text))
        val groups = (result.preview as PreviewModel.GroupedLists).groups
        assertEquals(IocType.entries.size, groups.size)
        assertEquals(listOf("https://evil.example.com/payload.bin?id=7", "http://198.51.100.7:8080/a"), values(text, IocType.URL))
        assertEquals(listOf("evil.example.com", "corp.example.org"), values(text, IocType.DOMAIN))
        assertEquals(listOf("198.51.100.7", "10.0.0.5"), values(text, IocType.IPV4))
        assertEquals(listOf("2001:db8::1", "fe80::1"), values(text, IocType.IPV6))
        assertEquals(listOf("admin@corp.example.org"), values(text, IocType.EMAIL))
        assertEquals(listOf(MD5), values(text, IocType.MD5))
        assertEquals(listOf(SHA1), values(text, IocType.SHA1))
        assertEquals(listOf(SHA256), values(text, IocType.SHA256))
        assertEquals(listOf(SHA512), values(text, IocType.SHA512))
        assertEquals(listOf("evil.example.com", "corp.example.org"), groups["Domains (2)"])
        assertEquals("13", result.details[IocExtractorTool.DETAIL_TOTAL])
        assertEquals("2", result.details[IocExtractorTool.DETAIL_COUNT_PREFIX + "url"])
        assertTrue(result.warnings.isEmpty())
        val plain = result.output.toString(Charsets.UTF_8)
        assertTrue(plain.startsWith("URLs (2)\nhttps://evil.example.com/payload.bin?id=7\n"))
        assertTrue(plain.contains("\n\nSHA-512 hashes (1)\n$SHA512"))
    }

    @Test
    fun recognizesDefangedIndicatorsAndRefangsThem() {
        val text = "Seen hxxps[://]bad[.]example[.]net/x and 203[.]0[.]113[.]9 from ops [at] bad(.)example{.}net, hXXp://plain.example.com"
        val found = tool.extract(text)
        val url = found.getValue(IocType.URL).first()
        assertEquals("https://bad.example.net/x", url.value)
        assertEquals("hxxps[://]bad[.]example[.]net/x", url.original)
        assertTrue(url.defanged)
        assertEquals(listOf("203.0.113.9"), found.getValue(IocType.IPV4).map { it.value })
        assertEquals(listOf("ops@bad.example.net"), found.getValue(IocType.EMAIL).map { it.value })
        assertEquals(listOf("bad.example.net", "plain.example.com"), found.getValue(IocType.DOMAIN).map { it.value })
        assertFalse(found.getValue(IocType.DOMAIN)[1].defanged)
        assertEquals("http://plain.example.com", found.getValue(IocType.URL)[1].value)
        val result = tool.run(request(text, mapOf(IocExtractorTool.KEEP_DEFANGED to "true")))
        assertTrue(result.output.toString(Charsets.UTF_8).contains("203[.]0[.]113[.]9"))
        assertEquals("5", result.details[IocExtractorTool.DETAIL_DEFANGED])
    }

    @Test
    fun ignoresFileNamesVersionsAndInvalidAddresses() {
        val text = "Open report.pdf and setup.py, version 1.2.3, at 10:30:00, mac 00:1a:2b:3c:4d:5e, ip 256.1.1.1 or 1.2.3.4.5"
        val found = tool.extract(text)
        assertTrue(found.values.all { it.isEmpty() }, found.toString())
        val result = tool.run(request(text))
        assertEquals("0", result.details[IocExtractorTool.DETAIL_TOTAL])
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun deduplicatesCaseInsensitivelyInFirstSeenOrder() {
        val text = "b.example.com A.Example.com a.example.com B.EXAMPLE.COM x@A.example.com X@a.EXAMPLE.com ::ffff:192.0.2.1"
        assertEquals(listOf("b.example.com", "A.Example.com"), values(text, IocType.DOMAIN))
        assertEquals(listOf("x@A.example.com"), values(text, IocType.EMAIL))
        assertEquals(listOf("::ffff:192.0.2.1"), values(text, IocType.IPV6))
        assertTrue(values(text, IocType.IPV4).isEmpty())
    }

    @Test
    fun exportsCommaSeparatedRowsWithQuoting() {
        val text = "Fetch http://example.com/a,b then 192.0.2.10"
        val result = tool.run(request(text, mapOf(IocExtractorTool.EXPORT to IocExtractorTool.EXPORT_CSV)))
        val expected = "type,indicator\nurl,\"http://example.com/a,b\"\ndomain,example.com\nipv4,192.0.2.10\n"
        assertEquals(expected, result.output.toString(Charsets.UTF_8))
        val empty = tool.run(request("nothing here", mapOf(IocExtractorTool.EXPORT to IocExtractorTool.EXPORT_CSV)))
        assertEquals("type,indicator\n", empty.output.toString(Charsets.UTF_8))
    }

    @Test
    fun rejectsInvalidOptions() {
        val bad = request("x", mapOf(IocExtractorTool.EXPORT to "XML", IocExtractorTool.KEEP_DEFANGED to "maybe"))
        assertEquals(listOf("export", "keepDefanged"), tool.validate(bad).map { it.optionKey })
        assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        assertFailsWith<IllegalArgumentException> { IocExtractorTool(0) }
    }

    @Test
    fun stopsOnCancellationAndTimeout() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<RegexCancelledException> { tool.run(request("10.0.0.1", cancellation = cancelled)) }
        val laterCancelled = object : CancellationToken {
            private var calls = 0
            override val cancelled: Boolean
                get() = ++calls > 2
        }
        val large = "host-1.example.com 10.0.0.1 ".repeat(20_000)
        assertFailsWith<RegexCancelledException> { tool.extract(large, laterCancelled) }
        assertFailsWith<RegexTimeoutException> { IocExtractorTool(1).extract(large.repeat(5)) }
    }

    private companion object {
        const val MD5 = "d41d8cd98f00b204e9800998ecf8427e"
        const val SHA1 = "da39a3ee5e6b4b0d3255bfef95601890afd80709"
        const val SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        const val SHA512 = "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce" +
            "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e"
    }
}
