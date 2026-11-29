package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 13: Name-based UUID determinism (Validates: Requirements 34.2)")
class UuidNameDeterminismPropertyTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun sameInputsYieldSameUuidAcrossCallsToolsAndPureForm(case: NameCase) {
        val pure = UuidLayout.nameBased(case.version, case.namespace, case.name)
        assertEquals(pure, UuidLayout.nameBased(case.version, case.namespace, case.name))
        assertEquals(pure, UuidLayout.nameBased(case.version, case.namespace, case.name.toByteArray(Charsets.UTF_8)))
        val first = UuidTool(SecureRandom(byteArrayOf(1)), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        val second = UuidTool(
            SecureRandom(byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2)),
            Clock.fixed(Instant.parse("2099-12-31T23:59:59.999Z"), ZoneOffset.UTC)
        )
        val before = generatedBy(first, case)
        first.run(request(mapOf(UuidTool.OPTION_VERSION to "4", UuidTool.OPTION_COUNT to "3")))
        val after = generatedBy(first, case)
        val other = generatedBy(second, case)
        assertEquals(before, after)
        assertEquals(before, other)
        assertEquals(pure, UuidLayout.parse(before))
        case.expected?.let { assertEquals(it, pure.toString()) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun nameBasedUuidCarriesItsVersionAndRfcVariant(case: NameCase) {
        val uuid = UuidLayout.nameBased(case.version, case.namespace, case.name)
        assertEquals(case.version, uuid.version())
        assertEquals(2, uuid.variant())
        assertEquals(case.version.toLong(), (uuid.mostSignificantBits ushr 12) and 0xF)
        assertEquals(2L, uuid.leastSignificantBits ushr 62)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun formattingOptionsChangeOnlyTheRepresentation(case: NameCase) {
        val pure = UuidLayout.nameBased(case.version, case.namespace, case.name)
        val tool = UuidTool(SecureRandom(byteArrayOf(4)), Clock.systemUTC())
        for (uppercase in FLAGS) {
            for (hyphens in FLAGS) {
                for (urn in FLAGS) {
                    val text = generatedBy(tool, case, uppercase, hyphens, urn)
                    assertEquals(pure, UuidLayout.parse(text))
                    assertEquals(UuidLayout.format(pure, uppercase, hyphens, urn), text)
                    assertEquals(urn, text.startsWith(UuidLayout.URN_PREFIX))
                    val body = if (urn) text.removePrefix(UuidLayout.URN_PREFIX) else text
                    assertEquals(hyphens || urn, body.contains('-'))
                    assertFalse(body.any { if (uppercase) it in 'a'..'f' else it in 'A'..'F' })
                }
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun differentNamesOrNamespacesYieldDifferentUuids(case: NameCase) {
        val uuid = UuidLayout.nameBased(case.version, case.namespace, case.name)
        val names = listOf(case.name + " ", case.name + "\u0000", "x" + case.name, swapCase(case.name))
        names.filter { it != case.name }.forEach {
            assertNotEquals(uuid, UuidLayout.nameBased(case.version, case.namespace, it))
        }
        (STANDARD + CUSTOM_NAMESPACE).filter { it != case.namespace }.forEach {
            assertNotEquals(uuid, UuidLayout.nameBased(case.version, it, case.name))
        }
        val otherVersion = if (case.version == 3) 5 else 3
        assertNotEquals(uuid, UuidLayout.nameBased(otherVersion, case.namespace, case.name))
    }

    @Test
    fun distinctInputsAcrossAllCasesYieldDistinctUuids() {
        val all = cases()
        val keys = all.map { Triple(it.version, it.namespace, it.name) }.toSet()
        val uuids = all.map { UuidLayout.nameBased(it.version, it.namespace, it.name) }.toSet()
        assertEquals(all.size, keys.size)
        assertEquals(keys.size, uuids.size)
        assertNotEquals(
            UuidLayout.nameBased(5, UuidLayout.NAMESPACE_DNS, "example.com"),
            UuidLayout.nameBased(5, UuidLayout.NAMESPACE_DNS, "EXAMPLE.COM")
        )
    }

    private fun generatedBy(
        tool: UuidTool,
        case: NameCase,
        uppercase: Boolean = false,
        hyphens: Boolean = true,
        urn: Boolean = false
    ): String {
        val options = linkedMapOf(
            UuidTool.OPTION_VERSION to case.version.toString(),
            UuidTool.OPTION_NAMESPACE to case.choice,
            UuidTool.OPTION_NAME to case.name,
            UuidTool.OPTION_UPPERCASE to uppercase.toString(),
            UuidTool.OPTION_HYPHENS to hyphens.toString(),
            UuidTool.OPTION_URN to urn.toString()
        )
        if (case.namespaceText != null) options[UuidTool.OPTION_NAMESPACE_UUID] = case.namespaceText
        return tool.run(request(options)).output.toString(Charsets.UTF_8)
    }

    private fun request(options: Map<String, String>): UtilityRequest =
        UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun swapCase(text: String): String =
        text.map { if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar() }.joinToString("")

    data class NameCase(
        val label: String,
        val version: Int,
        val choice: String,
        val namespaceText: String?,
        val name: String,
        val expected: String?
    ) {
        val namespace: UUID
            get() = namespaceText?.let { requireNotNull(UuidLayout.parse(it)) } ?: UuidTool.standardNamespace(choice)

        override fun toString(): String = label
    }

    companion object {
        private val FLAGS = listOf(false, true)
        private val CUSTOM_NAMESPACE: UUID = UUID.fromString("1b4e28ba-2fa1-11d2-883f-00a0c91e6bf6")
        private val STANDARD = listOf(
            UuidLayout.NAMESPACE_DNS,
            UuidLayout.NAMESPACE_URL,
            UuidLayout.NAMESPACE_OID,
            UuidLayout.NAMESPACE_X500
        )
        private val LONG_ASCII = "a".repeat(10_000)
        private val LONG_MIXED = "Zz\u00e9\uD83D\uDE00".repeat(2_000)
        private const val EMOJI = "\uD83D\uDE00 \u00fcn\u00efc\u00f6d\u00e9 \u65e5\u672c\u8a9e \uD83D\uDC4D\uD83C\uDFFD"

        private fun standard(label: String, version: Int, choice: String, name: String, expected: String? = null) =
            NameCase(label, version, choice, null, name, expected)

        private fun custom(label: String, version: Int, text: String, name: String) =
            NameCase(label, version, UuidTool.NAMESPACE_CUSTOM, text, name, null)

        @JvmStatic
        fun cases(): List<NameCase> = listOf(
            standard("v3 dns rfc vector", 3, "dns", "www.example.com", "5df41881-3aed-3515-88a7-2f4a814cf09e"),
            standard("v3 dns empty name", 3, "dns", ""),
            standard("v3 url ascii", 3, "url", "https://example.com/path?q=1"),
            standard("v3 oid ascii", 3, "oid", "1.3.6.1.4.1"),
            standard("v3 x500 ascii", 3, "x500", "CN=Example, O=Org, C=US"),
            custom("v3 custom hyphenated", 3, "1b4e28ba-2fa1-11d2-883f-00a0c91e6bf6", "ascii name"),
            standard("v3 dns whitespace", 3, "dns", " \t whitespace \n "),
            standard("v3 url unicode emoji", 3, "url", EMOJI),
            standard("v3 x500 long ascii", 3, "x500", LONG_ASCII),
            standard("v3 dns case variant", 3, "dns", "WWW.Example.COM"),
            standard("v5 dns rfc vector", 5, "dns", "www.example.com", "2ed6657d-e927-568b-95e1-2665a8aea6a2"),
            standard("v5 dns ascii", 5, "dns", "example.com"),
            standard("v5 url empty name", 5, "url", ""),
            standard("v5 oid single space", 5, "oid", " "),
            standard("v5 x500 unicode emoji", 5, "x500", EMOJI),
            custom("v5 custom urn uppercase", 5, "URN:UUID:1B4E28BA-2FA1-11D2-883F-00A0C91E6BF6", "ascii name"),
            custom("v5 custom braced compact", 5, " {1b4e28ba2fa111d2883f00a0c91e6bf6} ", EMOJI),
            standard("v5 dns long mixed", 5, "dns", LONG_MIXED),
            standard("v5 oid case variant", 5, "oid", "EXAMPLE.com"),
            standard("v5 url case variant", 5, "url", "https://EXAMPLE.com")
        )
    }
}
