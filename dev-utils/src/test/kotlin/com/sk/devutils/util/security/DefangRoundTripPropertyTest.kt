package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 10: Defang round-trip (Validates: Requirements 55.3)")
class DefangRoundTripPropertyTest {
    private val tool = DefangTool()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun refangOfDefangReproducesIndicator(case: IndicatorCase) {
        for (text in variantsOf(case)) {
            val defanged = DefangCodec.defang(text)
            assertNotEquals(text, defanged, text)
            assertEquals(text, DefangCodec.refang(defanged), text)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun defangedTextHasNoClickableForm(case: IndicatorCase) {
        for (text in variantsOf(case)) {
            val defanged = DefangCodec.defang(text)
            assertFalse(CLICKABLE_SCHEME.containsMatchIn(defanged), defanged)
            assertTrue(clickableHosts(defanged).isEmpty(), "$defanged -> ${clickableHosts(defanged)}")
            case.indicators.forEach { assertFalse(defanged.contains(it), "$it in $defanged") }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun defangIsIdempotent(case: IndicatorCase) {
        for (text in variantsOf(case)) {
            val defanged = DefangCodec.defang(text)
            assertEquals(defanged, DefangCodec.defang(defanged), text)
            assertEquals(defanged, DefangCodec.transform(defanged, DefangMode.DEFANG).text, text)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun toolRoundTripMatchesCodec(case: IndicatorCase) {
        for (text in variantsOf(case)) {
            val defanged = runTool(text, DefangMode.DEFANG)
            assertEquals(DefangCodec.defang(text), defanged, text)
            assertEquals(text, runTool(defanged, DefangMode.REFANG), text)
            assertEquals(defanged, runTool(defanged, DefangMode.DEFANG), text)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plainTexts")
    fun nonIndicatorTextIsUnchanged(text: String) {
        assertEquals(text, DefangCodec.defang(text))
        assertEquals(text, DefangCodec.refang(text))
        assertEquals(text, runTool(text, DefangMode.DEFANG))
        assertEquals(text, runTool(text, DefangMode.REFANG))
    }

    private fun variantsOf(case: IndicatorCase): List<String> =
        if (case.embed) {
            listOf(case.text, "Alert: saw ${case.text} in the proxy log, then again (${case.text}).")
        } else {
            listOf(case.text)
        }

    private fun runTool(text: String, mode: DefangMode): String {
        val request = UtilityRequest(
            text.toByteArray(Charsets.UTF_8),
            null,
            mapOf(DefangTool.MODE to mode.name),
            Charsets.UTF_8,
            CancellationToken.NEVER,
            ProgressSink.IGNORED
        )
        return tool.run(request).output.toString(Charsets.UTF_8)
    }

    private fun clickableHosts(text: String): List<String> = DOTTED_RUN.findAll(text).map { it.value }.filter { run ->
        val labels = run.split('.')
        val tld = labels.last().lowercase(Locale.ROOT)
        val ipv4 = labels.size == IPV4_PARTS && labels.all { label -> label.all(Char::isDigit) }
        val domain = tld in DefangCodec.TOP_LEVEL_DOMAINS && !(labels.size == 2 && tld in DefangCodec.FILE_EXTENSION_TLDS)
        ipv4 || domain
    }.toList()

    data class IndicatorCase(val label: String, val text: String, val indicators: List<String>, val embed: Boolean) {
        override fun toString(): String = label
    }

    companion object {
        private const val IPV4_PARTS = 4
        private val CLICKABLE_SCHEME = Regex("""(?i)(?<![A-Za-z0-9])(?:https?|ftps?)://""")
        private val DOTTED_RUN = Regex("""(?<![A-Za-z0-9_-])[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)+""")

        private fun case(label: String, text: String, vararg indicators: String): IndicatorCase =
            IndicatorCase(label, text, listOf(text) + indicators, true)

        @JvmStatic
        fun cases(): List<IndicatorCase> = listOf(
            case("lowercase domain", "example.com"),
            case("uppercase domain", "WWW.EXAMPLE.ORG"),
            case("nested subdomain", "a-b.c_d.mail.example.co.uk"),
            case("http url with path", "http://example.com/index.html", "example.com"),
            case(
                "https url with port query and fragment",
                "https://cdn.evil.example.net:8443/a/b.php?id=7&x=1.2#top",
                "cdn.evil.example.net"
            ),
            case("uppercase https url", "HTTPS://SUB.EXAMPLE.IO:443/LOGIN?NEXT=%2F", "SUB.EXAMPLE.IO"),
            case("ftp url with user info", "ftp://user@files.example.org:21/pub/report.pdf", "files.example.org"),
            case("ftps url uppercase host", "ftps://FILES.EXAMPLE.DE:990/", "FILES.EXAMPLE.DE"),
            case("http url with ipv4 host", "http://192.168.1.10:8080/admin", "192.168.1.10"),
            case("https url with ipv6 host", "https://[2001:db8::1]:8443/x"),
            case("ipv4 all zeros", "0.0.0.0"),
            case("ipv4 all max octets", "255.255.255.255"),
            case("ipv6 full form", "2001:0db8:85a3:0000:0000:8a2e:0370:7334"),
            case("ipv6 compressed", "fe80::1ff:fe23:4567:890a"),
            case("ipv6 loopback", "::1"),
            case("email with dotted local part", "jane.q.public@mail.example.com", "mail.example.com"),
            case("uppercase email", "ADMIN.OPS@CORP.EXAMPLE.NET", "CORP.EXAMPLE.NET"),
            IndicatorCase(
                "mixed paragraph",
                "Beacon https://cdn.evil.example.com:8443/p?q=1#f from 10.0.0.5 and 2001:db8::7, mail " +
                    "admin.ops@corp.example.net, mirror ftp://files.example.org/x and c2.badhost.xyz. " +
                    "See report.pdf and README.md, version 1.2.3, pi 3.14.",
                listOf(
                    "cdn.evil.example.com",
                    "10.0.0.5",
                    "2001:db8::7",
                    "corp.example.net",
                    "files.example.org",
                    "c2.badhost.xyz"
                ),
                false
            )
        )

        @JvmStatic
        fun plainTexts(): List<String> = listOf(
            "This is a plain sentence. Another one follows, e.g. this.",
            "report.pdf",
            "1.2.3",
            "3.14",
            "README.md",
            "Attach archive.zip, script.py and notes.sh with version 1.2.3 and ratio 3.14."
        )
    }
}
