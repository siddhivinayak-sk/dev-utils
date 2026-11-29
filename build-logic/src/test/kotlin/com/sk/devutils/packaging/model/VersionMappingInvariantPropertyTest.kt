package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.VersionMapper.Outcome
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/** **Validates: Requirements 5.2, 6.5, 6.6** */
@DisplayName(
    "Feature: desktop-packaging, Property 4: Installer version mapping preserves numeric components " +
        "(Validates: Requirements 5.2, 6.5, 6.6)",
)
class VersionMappingInvariantPropertyTest {

    @OptIn(ExperimentalKotest::class)
    @Test
    @DisplayName(
        "Feature: desktop-packaging, Property 4: For all valid App_Versions, VersionMapper.map produces, for every " +
            "InstallerFormat, a version string that the format accepts and whose MAJOR.MINOR.PATCH numeric " +
            "components are the unchanged components of the App_Version",
    )
    fun mappingPreservesNumericComponentsForEveryFormat(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = 200), validAppVersion) { raw ->
            val expected = SemanticVersion.parse(raw).getOrThrow()
            val outcome = assertInstanceOf(Outcome.Mapped::class.java, VersionMapper.map(raw), raw)
            assertEquals(expected, outcome.version, raw)
            assertEquals(InstallerFormat.entries.toSet(), outcome.byFormat.keys, raw)

            val triple = "${expected.major}.${expected.minor}.${expected.patch}"
            InstallerFormat.entries.forEach { format ->
                val mapped = outcome.byFormat.getValue(format)
                val context = "$raw -> $format: '$mapped'"
                when (format) {
                    in NUMERIC_ONLY -> {
                        assertTrue(NUMERIC_TRIPLE.matches(mapped), context)
                        assertEquals(triple, mapped, context)
                    }
                    in LINUX_PACKAGE -> {
                        // RPM Version and Debian upstream version: no '-', pre-release introduced by '~'.
                        assertTrue(LINUX_PACKAGE_VERSION.matches(mapped), context)
                        val expectedLinux = expected.preRelease?.let { "$triple~${it.replace('-', '.')}" } ?: triple
                        assertEquals(expectedLinux, mapped, context)
                    }
                    else -> {
                        assertTrue(mapped.startsWith(triple), context)
                        assertEquals(raw, mapped, context)
                    }
                }
                val (major, minor, patch) = LEADING_TRIPLE.find(mapped)!!.groupValues.drop(1).map { it.toInt() }
                assertEquals(listOf(expected.major, expected.minor, expected.patch), listOf(major, minor, patch), context)
            }
        }
    }

    private companion object {
        val NUMERIC_ONLY = setOf(InstallerFormat.MSI, InstallerFormat.EXE, InstallerFormat.DMG, InstallerFormat.PKG)
        val LINUX_PACKAGE = setOf(InstallerFormat.DEB, InstallerFormat.RPM)
        val NUMERIC_TRIPLE = Regex("""^\d+\.\d+\.\d+$""")
        val LINUX_PACKAGE_VERSION = Regex("""^\d+\.\d+\.\d+(~[0-9A-Za-z.]+)?$""")
        val LEADING_TRIPLE = Regex("""^(\d+)\.(\d+)\.(\d+)""")

        val PRE_RELEASE_CHARS: List<Char> = ('0'..'9') + ('A'..'Z') + ('a'..'z') + listOf('.', '-')

        /** App_Versions accepted by [VersionMapper]: MAJOR 1..255, MINOR 0..255, PATCH 0..65535, optional suffix. */
        val validAppVersion: Arb<String> = arbitrary {
            val major = Arb.int(1..VersionMapper.WINDOWS_MAJOR_LIMIT).bind()
            val minor = Arb.int(0..VersionMapper.WINDOWS_MINOR_LIMIT).bind()
            val patch = Arb.int(0..VersionMapper.WINDOWS_PATCH_LIMIT).bind()
            val preRelease = Arb.list(Arb.element(PRE_RELEASE_CHARS), 1..20)
                .map { it.joinToString("") }
                .orNull(0.3)
                .bind()
            if (preRelease == null) "$major.$minor.$patch" else "$major.$minor.$patch-$preRelease"
        }
    }
}
