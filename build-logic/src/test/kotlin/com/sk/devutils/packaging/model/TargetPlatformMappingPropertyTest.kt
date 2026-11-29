package com.sk.devutils.packaging.model

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * **Validates: Requirements 1.6, 8.3**
 */
@DisplayName(
    "Feature: desktop-packaging, Property 9: For all supported operating-system and architecture pairs, " +
        "TargetPlatform.detect returns the matching Target_Platform and that platform maps to exactly one " +
        "DuckDB classifier token; for all pairs that are not supported targets, TargetPlatform.detect " +
        "returns null (Validates: Requirements 1.6, 8.3)",
)
class TargetPlatformMappingPropertyTest {

    /** A JVM-style (os.name, os.arch) pair plus the target the test expects, or null when unsupported. */
    private data class HostPair(val osName: String, val osArch: String, val expected: TargetPlatform?) {
        override fun toString(): String = "('$osName', '$osArch') -> $expected"
    }

    private val osSpellings: Map<OsFamily, List<String>> = mapOf(
        OsFamily.WINDOWS to listOf(
            "Windows 10", "Windows 11", "Windows Server 2019", "Windows Server 2022", "Windows Server 2025",
            "Windows",
        ),
        OsFamily.MACOS to listOf("Mac OS X", "macOS", "Darwin", "Mac OS"),
        OsFamily.LINUX to listOf("Linux"),
    )

    private val archSpellings: Map<Arch, List<String>> = mapOf(
        Arch.X64 to listOf("amd64", "x86_64"),
        Arch.ARM64 to listOf("aarch64", "arm64"),
    )

    /** Independent oracle for the expected target of a supported family/arch combination. */
    private val expectedTarget: Map<Pair<OsFamily, Arch>, TargetPlatform> = mapOf(
        (OsFamily.WINDOWS to Arch.X64) to TargetPlatform.WINDOWS_X64,
        (OsFamily.MACOS to Arch.X64) to TargetPlatform.MACOS_X64,
        (OsFamily.MACOS to Arch.ARM64) to TargetPlatform.MACOS_ARM64,
        (OsFamily.LINUX to Arch.X64) to TargetPlatform.LINUX_X64,
        (OsFamily.LINUX to Arch.ARM64) to TargetPlatform.LINUX_ARM64,
    )

    /** Independent oracle for the DuckDB JDBC native-jar classifier of each target. */
    private val expectedClassifier: Map<TargetPlatform, String> = mapOf(
        TargetPlatform.WINDOWS_X64 to "windows_amd64",
        TargetPlatform.MACOS_X64 to "macos_amd64",
        TargetPlatform.MACOS_ARM64 to "macos_arm64",
        TargetPlatform.LINUX_X64 to "linux_amd64",
        TargetPlatform.LINUX_ARM64 to "linux_arm64",
    )

    private fun osNameArb(family: OsFamily): Arb<String> =
        Arb.element(osSpellings.getValue(family)).flatMapVariant()

    private fun archArb(arch: Arch): Arb<String> =
        Arb.element(archSpellings.getValue(arch)).flatMapVariant()

    /** Applies a random per-character upper/lower case mix and optional surrounding whitespace. */
    private fun Arb<String>.flatMapVariant(): Arb<String> =
        Arb.bind(this, Arb.list(Arb.boolean(), 32..32), Arb.element("", " ", "\t")) { base, upper, pad ->
            val cased = base.mapIndexed { i, c -> if (upper[i % upper.size]) c.uppercaseChar() else c.lowercaseChar() }
                .joinToString("")
            pad + cased + pad
        }

    private val supportedPairArb: Arb<HostPair> = Arb.choice(
        expectedTarget.map { (key, target) ->
            Arb.bind(osNameArb(key.first), archArb(key.second)) { os, arch -> HostPair(os, arch, target) }
        },
    )

    /** True when [osName] would normalise to a supported OS family under the documented rules. */
    private fun looksLikeSupportedOs(osName: String): Boolean {
        val n = osName.trim().lowercase()
        return n.startsWith("windows") || n.startsWith("mac") || n == "darwin" || n == "linux"
    }

    /** True when [osArch] would normalise to a supported architecture under the documented rules. */
    private fun looksLikeSupportedArch(osArch: String): Boolean =
        osArch.trim().lowercase() in setOf("amd64", "x86_64", "aarch64", "arm64")

    private val unsupportedOsArb: Arb<String> = Arb.choice(
        Arb.element("FreeBSD", "OpenBSD", "NetBSD", "SunOS", "Solaris", "AIX", "HP-UX", "OS/400", "z/OS", "Haiku", "")
            .flatMapVariant(),
        Arb.string(0..12, Codepoint.alphanumeric()).filter { !looksLikeSupportedOs(it) },
    )

    private val unsupportedArchArb: Arb<String> = Arb.choice(
        Arb.element("x86", "i386", "i686", "ppc64le", "ppc64", "s390x", "riscv64", "arm", "armv7l", "sparcv9",
            "loongarch64", "mips64el", "")
            .flatMapVariant(),
        Arb.string(0..10, Codepoint.alphanumeric()).filter { !looksLikeSupportedArch(it) },
    )

    private val anyOsArb: Arb<String> = Arb.choice(
        osNameArb(OsFamily.WINDOWS), osNameArb(OsFamily.MACOS), osNameArb(OsFamily.LINUX), unsupportedOsArb,
    )

    private val anyArchArb: Arb<String> = Arb.choice(archArb(Arch.X64), archArb(Arch.ARM64), unsupportedArchArb)

    private val unsupportedPairArb: Arb<HostPair> = Arb.choice(
        // Unknown operating system with any architecture.
        Arb.bind(unsupportedOsArb, anyArchArb) { os, arch -> HostPair(os, arch, null) },
        // Any operating system with an unknown architecture.
        Arb.bind(anyOsArb, unsupportedArchArb) { os, arch -> HostPair(os, arch, null) },
        // Windows on arm64 is a recognised OS and arch but not a supported target.
        Arb.bind(osNameArb(OsFamily.WINDOWS), archArb(Arch.ARM64)) { os, arch -> HostPair(os, arch, null) },
    )

    @Test
    @OptIn(ExperimentalKotest::class)
    fun supportedPairsDetectMatchingTargetWithOneDuckdbClassifier(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 300), supportedPairArb) { pair ->
            val detected = TargetPlatform.detect(pair.osName, pair.osArch)
            assertEquals(pair.expected, detected, "detect for $pair")
            detected!!

            val classifier = TargetPlatform.duckdbClassifier[detected]
            assertNotNull(classifier, "DuckDB classifier for $detected")
            assertEquals(expectedClassifier.getValue(detected), classifier, "DuckDB classifier for $detected")
            val owners = TargetPlatform.duckdbClassifier.filterValues { it == classifier }.keys
            assertEquals(setOf(detected), owners, "targets sharing classifier '$classifier'")
        }
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    fun unsupportedPairsDetectNull(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 300), unsupportedPairArb) { pair ->
            assertNull(TargetPlatform.detect(pair.osName, pair.osArch), "detect for $pair")
        }
    }
}
