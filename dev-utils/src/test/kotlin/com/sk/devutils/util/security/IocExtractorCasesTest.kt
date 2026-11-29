package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class IocExtractorCasesTest {

    private val tool = IocExtractorTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("urlCases")
    fun urlsAreExtractedWithTrimmedPunctuationAndValidHosts(case: ExtractCase) {
        assertExtracted(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("domainCases")
    fun domainsAreExtractedAndFileLikeNamesAreFiltered(case: ExtractCase) {
        assertExtracted(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ipv4Cases")
    fun ipv4AddressesRespectOctetBoundsAndLeadingZeros(case: ExtractCase) {
        assertExtracted(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ipv6Cases")
    fun ipv6AddressesAcceptCompressedAndEmbeddedForms(case: ExtractCase) {
        assertExtracted(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("emailCases")
    fun emailAddressesAreExtractedWithBoundedLocalParts(case: ExtractCase) {
        assertExtracted(case)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hashCases")
    fun hashesAreClassifiedByExactHexLength(case: HashCase) {
        val found = tool.extract(case.input)
        val result = tool.run(request(case.input))
        for (type in HASH_TYPES) {
            val expected = case.expected[type].orEmpty()
            assertEquals(expected, found.getValue(type).map { it.value }, type.name)
            assertEquals(expected.size.toString(), result.details[IocExtractorTool.DETAIL_COUNT_PREFIX + type.csvName])
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("defangCases")
    fun everyDefangTokenIsRecognizedAndRefanged(case: DefangCase) {
        val found = tool.extract(case.input).getValue(case.type)
        assertEquals(listOf(IocIndicator(case.type, case.value, case.original, true)), found)
        val plain = tool.run(request(case.input))
        assertEquals(case.defanged.toString(), plain.details[IocExtractorTool.DETAIL_DEFANGED])
        assertEquals(case.total.toString(), plain.details[IocExtractorTool.DETAIL_TOTAL])
        assertTrue(output(plain).lines().contains(case.value), output(plain))
        val refangedItem = Messages.text("$KEY.preview.defanged", case.value, case.original)
        assertEquals(listOf(refangedItem), groups(plain)[title(case.type, 1)])
        val kept = tool.run(request(case.input, mapOf(IocExtractorTool.KEEP_DEFANGED to "true")))
        assertTrue(output(kept).lines().contains(case.original), output(kept))
        val keptItem = Messages.text("$KEY.preview.refanged", case.original, case.value)
        assertEquals(listOf(keptItem), groups(kept)[title(case.type, 1)])
        assertEquals("true", kept.details[IocExtractorTool.DETAIL_KEEP_DEFANGED])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("keepCases")
    fun keepDefangedSwitchesThePlainOutputForm(case: KeepCase) {
        val result = tool.run(request(case.input, mapOf(IocExtractorTool.KEEP_DEFANGED to case.keep.toString())))
        assertEquals(case.expected, output(result))
        assertEquals(case.defanged.toString(), result.details[IocExtractorTool.DETAIL_DEFANGED])
        assertEquals(case.total.toString(), result.details[IocExtractorTool.DETAIL_TOTAL])
        assertEquals(case.keep.toString(), result.details[IocExtractorTool.DETAIL_KEEP_DEFANGED])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dedupCases")
    fun duplicatesCollapseInFirstSeenOrder(case: DedupCase) {
        assertEquals(case.expected, tool.extract(case.input).getValue(case.type))
        val result = tool.run(request(case.input))
        assertEquals(case.expected.size.toString(), result.details[IocExtractorTool.DETAIL_COUNT_PREFIX + case.type.csvName])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("exportCases")
    fun exportFormsProduceExactOutput(case: ExportCase) {
        val options = mapOf(IocExtractorTool.EXPORT to case.export, IocExtractorTool.KEEP_DEFANGED to case.keep.toString())
        val result = tool.run(request(case.input, options))
        assertEquals(case.expected, output(result))
        assertEquals(case.export, result.details[IocExtractorTool.DETAIL_EXPORT])
    }

    private fun assertExtracted(case: ExtractCase) {
        assertEquals(case.expected, tool.extract(case.input).getValue(case.type).map { it.value })
        val result = tool.run(request(case.input))
        assertEquals(case.expected.size.toString(), result.details[IocExtractorTool.DETAIL_COUNT_PREFIX + case.type.csvName])
        assertEquals(case.expected, groups(result)[title(case.type, case.expected.size)])
    }

    private fun request(text: String, options: Map<String, String> = emptyMap()): UtilityRequest =
        UtilityRequest(text.toByteArray(Charsets.UTF_8), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun output(result: UtilityResult): String = result.output.toString(Charsets.UTF_8)

    private fun groups(result: UtilityResult): Map<String, List<String>> =
        assertIs<PreviewModel.GroupedLists>(result.preview).groups

    private fun title(type: IocType, count: Int): String =
        Messages.text("$KEY.group", Messages.text("$KEY.type.${type.name}"), count.toString())

    data class ExtractCase(val label: String, val input: String, val type: IocType, val expected: List<String>) {
        override fun toString(): String = label
    }

    data class HashCase(val label: String, val input: String, val expected: Map<IocType, List<String>>) {
        override fun toString(): String = label
    }

    data class DefangCase(
        val label: String,
        val input: String,
        val type: IocType,
        val value: String,
        val original: String,
        val defanged: Int,
        val total: Int
    ) {
        override fun toString(): String = label
    }

    data class KeepCase(
        val label: String,
        val input: String,
        val keep: Boolean,
        val expected: String,
        val defanged: Int,
        val total: Int
    ) {
        override fun toString(): String = label
    }

    data class DedupCase(val label: String, val input: String, val type: IocType, val expected: List<IocIndicator>) {
        override fun toString(): String = label
    }

    data class ExportCase(val label: String, val input: String, val export: String, val keep: Boolean, val expected: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val KEY = "utility.ioc-extractor"
        private const val PLAIN = IocExtractorTool.EXPORT_PLAIN
        private const val CSV = IocExtractorTool.EXPORT_CSV
        private const val MD5 = "d41d8cd98f00b204e9800998ecf8427e"
        private const val SHA1 = "da39a3ee5e6b4b0d3255bfef95601890afd80709"
        private const val SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        private const val SHA512 = "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce" +
            "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e"
        private val HASH_TYPES = listOf(IocType.MD5, IocType.SHA1, IocType.SHA256, IocType.SHA512)

        private fun hex(length: Int): String = "0123456789abcdef".repeat(length / 16 + 1).take(length)

        private fun url(label: String, input: String, vararg expected: String) =
            ExtractCase(label, input, IocType.URL, expected.toList())

        private fun domain(label: String, input: String, vararg expected: String) =
            ExtractCase(label, input, IocType.DOMAIN, expected.toList())

        private fun ipv4(label: String, input: String, vararg expected: String) =
            ExtractCase(label, input, IocType.IPV4, expected.toList())

        private fun ipv6(label: String, input: String, vararg expected: String) =
            ExtractCase(label, input, IocType.IPV6, expected.toList())

        private fun email(label: String, input: String, vararg expected: String) =
            ExtractCase(label, input, IocType.EMAIL, expected.toList())

        private fun plainIndicator(type: IocType, value: String) = IocIndicator(type, value, value, false)

        @JvmStatic
        fun urlCases(): List<ExtractCase> = listOf(
            url("trailing period", "see https://example.com/path.", "https://example.com/path"),
            url("trailing comma and semicolon", "https://example.com/a, https://example.com/b;", "https://example.com/a", "https://example.com/b"),
            url("trailing bang and question", "go https://example.com/a!? now", "https://example.com/a"),
            url("wrapping parentheses", "(see https://example.com/a)", "https://example.com/a"),
            url("balanced parentheses kept", "https://en.wikipedia.org/wiki/Foo_(bar)", "https://en.wikipedia.org/wiki/Foo_(bar)"),
            url("wrapping brackets", "[https://example.com/x]", "https://example.com/x"),
            url("parenthesis then period", "(https://example.com/a).", "https://example.com/a"),
            url("angle brackets and quotes", "<https://example.com/a> \"http://example.com/b\"", "https://example.com/a", "http://example.com/b"),
            url("port query and fragment", "https://example.com:8443/api?q=1#frag", "https://example.com:8443/api?q=1#frag"),
            url("port without path", "http://example.com:8080", "http://example.com:8080"),
            url("port of six digits", "http://example.com:123456/x"),
            url("non numeric port", "http://example.com:abc/x"),
            url("ipv6 host with port", "http://[2001:db8::1]:8080/x", "http://[2001:db8::1]:8080/x"),
            url("ipv6 loopback host", "https://[::1]/", "https://[::1]/"),
            url("invalid ipv6 host", "http://[2001:db8::zz]/x"),
            url("userinfo", "https://user:pw@example.com/", "https://user:pw@example.com/"),
            url("ftp and uppercase scheme", "FTP://files.example.org/pub HTTPS://EXAMPLE.COM/A", "FTP://files.example.org/pub", "HTTPS://EXAMPLE.COM/A"),
            url("single label host", "http://localhost:3000/health", "http://localhost:3000/health"),
            url("invalid or missing host", "http://-bad-.example.com/ and https:///nohost"),
            url("scheme glued to word", "xhttps://example.com/a")
        )

        @JvmStatic
        fun domainCases(): List<ExtractCase> = listOf(
            domain("simple", "visit example.com today", "example.com"),
            domain("multi label country tld", "sub.a-b.example.co.uk", "sub.a-b.example.co.uk"),
            domain("uppercase", "EXAMPLE.COM", "EXAMPLE.COM"),
            domain("sentence period", "Go to example.com.", "example.com"),
            domain("with port", "evil.example.com:8080", "evil.example.com"),
            domain("punycode label", "xn--80ak6aa92e.com", "xn--80ak6aa92e.com"),
            domain("punycode tld", "example.xn--p1ai", "example.xn--p1ai"),
            domain("file names", "report.pdf photo.jpg notes.txt index.html archive.zip"),
            domain("file like country tlds", "setup.py run.sh README.md lib.so"),
            domain("file like tld with two dots", "my.setup.py", "my.setup.py"),
            domain("file name with country tld", "main.rs", "main.rs"),
            domain("versions", "version 1.2.3 and v2.0.1-beta"),
            domain("java packages", "import java.util.List; import org.junit.jupiter.api.Test"),
            domain("java package ending in tld", "package com.example.app; import kotlin.io.println", "com.example.app"),
            domain("glued hyphen suffix", "example.com-foo"),
            domain("preceded by hyphen or underscore", "-example.com _example.com"),
            domain("unknown tlds", "server.local host.internal example.invalidtld"),
            domain("short tld and address", "a.b 10.0.0.1"),
            domain("label of 63 characters", "a".repeat(63) + ".com", "a".repeat(63) + ".com"),
            domain("label of 64 characters", "a".repeat(64) + ".com")
        )

        @JvmStatic
        fun ipv4Cases(): List<ExtractCase> = listOf(
            ipv4("private address", "host 192.168.1.1 up", "192.168.1.1"),
            ipv4("lowest bound", "0.0.0.0", "0.0.0.0"),
            ipv4("highest bound", "255.255.255.255", "255.255.255.255"),
            ipv4("octets 250 to 255", "250.251.252.253", "250.251.252.253"),
            ipv4("octets 100 to 249", "200.249.199.100", "200.249.199.100"),
            ipv4("octet over 255", "256.0.0.1 1.2.3.300"),
            ipv4("leading zeros", "01.02.03.04 10.0.0.010"),
            ipv4("leading zero in middle", "192.168.01.1"),
            ipv4("port and cidr", "10.0.0.1:443 10.0.0.2/24", "10.0.0.1", "10.0.0.2"),
            ipv4("parentheses and period", "(10.0.0.1) and 10.0.0.2.", "10.0.0.1", "10.0.0.2"),
            ipv4("glued to letters", "v10.0.0.1 10.0.0.1a"),
            ipv4("too few octets", "10.0.0"),
            ipv4("comma separated", "192.0.2.1,198.51.100.2", "192.0.2.1", "198.51.100.2"),
            ipv4("followed by a label", "1.2.3.4.example", "1.2.3.4")
        )

        @JvmStatic
        fun ipv6Cases(): List<ExtractCase> = listOf(
            ipv6("compressed loopback", "ping ::1 now", "::1"),
            ipv6("unspecified without digits", "::"),
            ipv6("compressed middle", "2001:db8:85a3::8a2e:370:7334", "2001:db8:85a3::8a2e:370:7334"),
            ipv6("full form", "2001:0db8:0000:0000:0000:ff00:0042:8329", "2001:0db8:0000:0000:0000:ff00:0042:8329"),
            ipv6("eight short groups", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7:8"),
            ipv6("nine groups", "1:2:3:4:5:6:7:8:9"),
            ipv6("two double colons", "1::2::3"),
            ipv6("group of five digits", "12345::1"),
            ipv6("zone id", "fe80::1%eth0", "fe80::1"),
            ipv6("embedded ipv4 nat64", "64:ff9b::192.0.2.33", "64:ff9b::192.0.2.33"),
            ipv6("embedded ipv4 full", "0:0:0:0:0:ffff:192.0.2.1", "0:0:0:0:0:ffff:192.0.2.1"),
            ipv6("embedded invalid ipv4", "::ffff:999.0.2.1"),
            ipv6("embedded ipv4 too many groups", "1:2:3:4:5:6:7:192.0.2.1"),
            ipv6("brackets", "[2001:db8::2]", "2001:db8::2"),
            ipv6("trailing colon", "addr 2001:db8::3: down", "2001:db8::3"),
            ipv6("invalid hex", "2001:db8::g1"),
            ipv6("too long", "2001:0db8:0000:0000:0000:ff00:0042:8329:1"),
            ipv6("uppercase", "2001:DB8::ABCD", "2001:DB8::ABCD"),
            ipv6("trailing double colon", "fe80::", "fe80::"),
            ipv6("url host", "http://[2001:db8::1]:8080/x", "2001:db8::1")
        )

        @JvmStatic
        fun emailCases(): List<ExtractCase> = listOf(
            email("simple", "mail alice@example.com now", "alice@example.com"),
            email("dots and plus tag", "first.last+tag@sub.example.co.uk", "first.last+tag@sub.example.co.uk"),
            email("underscore hyphen percent", "a_b-c%d@example.org", "a_b-c%d@example.org"),
            email("mailto prefix", "mailto:bob@example.com", "bob@example.com"),
            email("angle brackets", "<carol@example.net>", "carol@example.net"),
            email("trailing period", "write dave@example.com.", "dave@example.com"),
            email("git ssh form", "git@github.com:org/repo.git", "git@github.com"),
            email("domain without dot", "user@localhost root@example"),
            email("unknown tld", "user@example.invalidtld"),
            email("leading dot", ".alice@example.com"),
            email("leading plus", "+alice@example.com"),
            email("url userinfo", "https://user@example.com/"),
            email("file like tld", "user@notes.py", "user@notes.py"),
            email("local part of 64", "a".repeat(64) + "@example.com", "a".repeat(64) + "@example.com"),
            email("local part of 65", "a".repeat(65) + "@example.com"),
            email("missing local part", "@example.com"),
            email("leading underscore", "_svc@example.com", "_svc@example.com")
        )

        @JvmStatic
        fun hashCases(): List<HashCase> = listOf(
            HashCase("31 hex", hex(31), emptyMap()),
            HashCase("32 hex", hex(32), mapOf(IocType.MD5 to listOf(hex(32)))),
            HashCase("33 hex", hex(33), emptyMap()),
            HashCase("39 hex", hex(39), emptyMap()),
            HashCase("40 hex", hex(40), mapOf(IocType.SHA1 to listOf(hex(40)))),
            HashCase("41 hex", hex(41), emptyMap()),
            HashCase("63 hex", hex(63), emptyMap()),
            HashCase("64 hex", hex(64), mapOf(IocType.SHA256 to listOf(hex(64)))),
            HashCase("65 hex", hex(65), emptyMap()),
            HashCase("127 hex", hex(127), emptyMap()),
            HashCase("128 hex", hex(128), mapOf(IocType.SHA512 to listOf(hex(128)))),
            HashCase("129 hex", hex(129), emptyMap()),
            HashCase("uppercase", hex(32).uppercase(), mapOf(IocType.MD5 to listOf(hex(32).uppercase()))),
            HashCase("labelled", "md5:" + hex(32), mapOf(IocType.MD5 to listOf(hex(32)))),
            HashCase("parentheses", "(" + hex(40) + ")", mapOf(IocType.SHA1 to listOf(hex(40)))),
            HashCase("glued to letter", "x" + hex(32), emptyMap()),
            HashCase("glued to underscore", hex(32) + "_", emptyMap()),
            HashCase("hex prefix", "0x" + hex(32), emptyMap()),
            HashCase(
                "comma separated",
                hex(32) + "," + hex(64),
                mapOf(IocType.MD5 to listOf(hex(32)), IocType.SHA256 to listOf(hex(64)))
            )
        )

        @JvmStatic
        fun defangCases(): List<DefangCase> = listOf(
            DefangCase("bracket dot", "evil[.]example[.]com", IocType.DOMAIN, "evil.example.com", "evil[.]example[.]com", 1, 1),
            DefangCase("parenthesis dot", "evil(.)example(.)com", IocType.DOMAIN, "evil.example.com", "evil(.)example(.)com", 1, 1),
            DefangCase("brace dot", "evil{.}example{.}com", IocType.DOMAIN, "evil.example.com", "evil{.}example{.}com", 1, 1),
            DefangCase("bracket word dot", "evil[dot]example[dot]com", IocType.DOMAIN, "evil.example.com", "evil[dot]example[dot]com", 1, 1),
            DefangCase("spaced word dot", "evil [dot] example [dot] com", IocType.DOMAIN, "evil.example.com", "evil [dot] example [dot] com", 1, 1),
            DefangCase("parenthesis word dot", "evil(dot)com", IocType.DOMAIN, "evil.com", "evil(dot)com", 1, 1),
            DefangCase("brace word dot", "evil{dot}com", IocType.DOMAIN, "evil.com", "evil{dot}com", 1, 1),
            DefangCase("uppercase word dot", "evil[DOT]com", IocType.DOMAIN, "evil.com", "evil[DOT]com", 1, 1),
            DefangCase("bracket scheme separator", "https[://]example.com/a", IocType.URL, "https://example.com/a", "https[://]example.com/a", 1, 2),
            DefangCase("bracket colon", "http[:]//example.com/a", IocType.URL, "http://example.com/a", "http[:]//example.com/a", 1, 2),
            DefangCase("bracket at", "alice[@]example.com", IocType.EMAIL, "alice@example.com", "alice[@]example.com", 1, 2),
            DefangCase("parenthesis at", "alice(@)example.com", IocType.EMAIL, "alice@example.com", "alice(@)example.com", 1, 2),
            DefangCase("brace at", "alice{@}example.com", IocType.EMAIL, "alice@example.com", "alice{@}example.com", 1, 2),
            DefangCase("bracket word at", "alice[at]example.com", IocType.EMAIL, "alice@example.com", "alice[at]example.com", 1, 2),
            DefangCase("spaced word at", "alice [at] example.com", IocType.EMAIL, "alice@example.com", "alice [at] example.com", 1, 2),
            DefangCase("hxxp", "hxxp://example.com/a", IocType.URL, "http://example.com/a", "hxxp://example.com/a", 1, 2),
            DefangCase("hxxps", "hxxps://example.com/a", IocType.URL, "https://example.com/a", "hxxps://example.com/a", 1, 2),
            DefangCase("mixed case hxxps", "hXXps[://]example[.]com/a", IocType.URL, "https://example.com/a", "hXXps[://]example[.]com/a", 2, 2),
            DefangCase("fxp", "fxp://files.example.org/pub", IocType.URL, "ftp://files.example.org/pub", "fxp://files.example.org/pub", 1, 2),
            DefangCase("ipv4 bracket dot", "192[.]0[.]2[.]1", IocType.IPV4, "192.0.2.1", "192[.]0[.]2[.]1", 1, 1)
        )

        @JvmStatic
        fun keepCases(): List<KeepCase> {
            val mixed = "hxxps[://]bad[.]example[.]net/x from 203[.]0[.]113[.]9 and 198.51.100.7"
            return listOf(
                KeepCase("domain refanged", "evil[.]example[.]com", false, "Domains (1)\nevil.example.com", 1, 1),
                KeepCase("domain kept", "evil[.]example[.]com", true, "Domains (1)\nevil[.]example[.]com", 1, 1),
                KeepCase(
                    "mixed refanged",
                    mixed,
                    false,
                    "URLs (1)\nhttps://bad.example.net/x\n\nDomains (1)\nbad.example.net\n\n" +
                        "IPv4 addresses (2)\n203.0.113.9\n198.51.100.7",
                    3,
                    4
                ),
                KeepCase(
                    "mixed kept",
                    mixed,
                    true,
                    "URLs (1)\nhxxps[://]bad[.]example[.]net/x\n\nDomains (1)\nbad[.]example[.]net\n\n" +
                        "IPv4 addresses (2)\n203[.]0[.]113[.]9\n198.51.100.7",
                    3,
                    4
                )
            )
        }

        @JvmStatic
        fun dedupCases(): List<DedupCase> {
            val domain = IocType.DOMAIN
            val url = IocType.URL
            return listOf(
                DedupCase(
                    "first seen order",
                    "b.example.com a.example.com b.example.com c.example.com",
                    domain,
                    listOf("b.example.com", "a.example.com", "c.example.com").map { plainIndicator(domain, it) }
                ),
                DedupCase(
                    "domain case insensitive",
                    "Mixed.Example.COM mixed.example.com MIXED.EXAMPLE.COM",
                    domain,
                    listOf(plainIndicator(domain, "Mixed.Example.COM"))
                ),
                DedupCase(
                    "url path case sensitive",
                    "https://example.com/A https://example.com/a https://example.com/A",
                    url,
                    listOf(plainIndicator(url, "https://example.com/A"), plainIndicator(url, "https://example.com/a"))
                ),
                DedupCase(
                    "url scheme and host case sensitive",
                    "HTTPS://EXAMPLE.COM/a https://example.com/a",
                    url,
                    listOf(plainIndicator(url, "HTTPS://EXAMPLE.COM/a"), plainIndicator(url, "https://example.com/a"))
                ),
                DedupCase(
                    "ipv4 repeated",
                    "192.0.2.1 198.51.100.2 192.0.2.1",
                    IocType.IPV4,
                    listOf(plainIndicator(IocType.IPV4, "192.0.2.1"), plainIndicator(IocType.IPV4, "198.51.100.2"))
                ),
                DedupCase(
                    "ipv6 case insensitive",
                    "2001:DB8::1 2001:db8::1",
                    IocType.IPV6,
                    listOf(plainIndicator(IocType.IPV6, "2001:DB8::1"))
                ),
                DedupCase(
                    "ipv6 not canonicalised",
                    "2001:db8::1 2001:db8:0:0:0:0:0:1",
                    IocType.IPV6,
                    listOf(plainIndicator(IocType.IPV6, "2001:db8::1"), plainIndicator(IocType.IPV6, "2001:db8:0:0:0:0:0:1"))
                ),
                DedupCase(
                    "email case insensitive",
                    "Bob@Example.com bob@example.com",
                    IocType.EMAIL,
                    listOf(plainIndicator(IocType.EMAIL, "Bob@Example.com"))
                ),
                DedupCase(
                    "md5 case insensitive",
                    MD5.uppercase() + " " + MD5,
                    IocType.MD5,
                    listOf(plainIndicator(IocType.MD5, MD5.uppercase()))
                ),
                DedupCase(
                    "defanged domain after plain",
                    "evil.example.com evil[.]example[.]com",
                    domain,
                    listOf(IocIndicator(domain, "evil.example.com", "evil[.]example[.]com", true))
                ),
                DedupCase(
                    "plain domain after defanged",
                    "evil[.]example[.]com evil.example.com",
                    domain,
                    listOf(IocIndicator(domain, "evil.example.com", "evil[.]example[.]com", true))
                ),
                DedupCase(
                    "defanged url after plain",
                    "http://evil.example.com/x hxxp://evil.example.com/x",
                    url,
                    listOf(IocIndicator(url, "http://evil.example.com/x", "hxxp://evil.example.com/x", true))
                ),
                DedupCase(
                    "defanged ipv4 after plain",
                    "192.0.2.1 and 192[.]0[.]2[.]1",
                    IocType.IPV4,
                    listOf(IocIndicator(IocType.IPV4, "192.0.2.1", "192[.]0[.]2[.]1", true))
                ),
                DedupCase(
                    "first defanged form kept",
                    "evil[.]com evil(.)com",
                    domain,
                    listOf(IocIndicator(domain, "evil.com", "evil[.]com", true))
                ),
                DedupCase(
                    "defanged duplicate keeps first value",
                    "EVIL.COM evil[.]com",
                    domain,
                    listOf(IocIndicator(domain, "EVIL.COM", "evil[.]com", true))
                )
            )
        }

        @JvmStatic
        fun exportCases(): List<ExportCase> {
            val all = "https://evil.example.com/p 198.51.100.7 2001:db8::1 admin@corp.example.org $MD5 $SHA1 $SHA256 $SHA512"
            val spaced = "alice [at] example [dot] com"
            return listOf(
                ExportCase("plain empty", "nothing to see", PLAIN, false, ""),
                ExportCase(
                    "plain follows type order",
                    "192.0.2.10 then example.com",
                    PLAIN,
                    false,
                    "Domains (1)\nexample.com\n\nIPv4 addresses (1)\n192.0.2.10"
                ),
                ExportCase(
                    "plain every type",
                    all,
                    PLAIN,
                    false,
                    "URLs (1)\nhttps://evil.example.com/p\n\nDomains (2)\nevil.example.com\ncorp.example.org\n\n" +
                        "IPv4 addresses (1)\n198.51.100.7\n\nIPv6 addresses (1)\n2001:db8::1\n\n" +
                        "Email addresses (1)\nadmin@corp.example.org\n\nMD5 hashes (1)\n$MD5\n\n" +
                        "SHA-1 hashes (1)\n$SHA1\n\nSHA-256 hashes (1)\n$SHA256\n\nSHA-512 hashes (1)\n$SHA512"
                ),
                ExportCase(
                    "csv every type",
                    all,
                    CSV,
                    false,
                    "type,indicator\nurl,https://evil.example.com/p\ndomain,evil.example.com\ndomain,corp.example.org\n" +
                        "ipv4,198.51.100.7\nipv6,2001:db8::1\nemail,admin@corp.example.org\nmd5,$MD5\n" +
                        "sha1,$SHA1\nsha256,$SHA256\nsha512,$SHA512\n"
                ),
                ExportCase(
                    "csv several commas quoted",
                    "http://example.com/?a=1,2,3",
                    CSV,
                    false,
                    "type,indicator\nurl,\"http://example.com/?a=1,2,3\"\ndomain,example.com\n"
                ),
                ExportCase(
                    "csv trailing comma trimmed",
                    "see http://example.com/a, then",
                    CSV,
                    false,
                    "type,indicator\nurl,http://example.com/a\ndomain,example.com\n"
                ),
                ExportCase(
                    "csv input quotes end indicator",
                    "say \"http://example.com/x\" now",
                    CSV,
                    false,
                    "type,indicator\nurl,http://example.com/x\ndomain,example.com\n"
                ),
                ExportCase(
                    "csv newline ends indicator",
                    "http://example.com/a\nhttp://example.com/b",
                    CSV,
                    false,
                    "type,indicator\nurl,http://example.com/a\nurl,http://example.com/b\ndomain,example.com\n"
                ),
                ExportCase(
                    "csv kept defanged comma quoted",
                    "hxxp://example[.]com/a,b",
                    CSV,
                    true,
                    "type,indicator\nurl,\"hxxp://example[.]com/a,b\"\ndomain,example[.]com\n"
                ),
                ExportCase(
                    "csv kept spaced words unquoted",
                    spaced,
                    CSV,
                    true,
                    "type,indicator\ndomain,example [dot] com\nemail,alice [at] example [dot] com\n"
                ),
                ExportCase(
                    "csv refanged spaced words",
                    spaced,
                    CSV,
                    false,
                    "type,indicator\ndomain,example.com\nemail,alice@example.com\n"
                )
            )
        }
    }
}
