package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.VersionMapper.Outcome
import com.sk.devutils.packaging.model.VersionMapper.VersionRejection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VersionMapperTest {

    @Test
    fun `parse accepts valid versions and toString reconstructs them`() {
        listOf("1.0.0", "0.0.0", "1.2.3-rc.1", "10.20.30-alpha-2", "2147483647.0.0").forEach { raw ->
            val version = SemanticVersion.parse(raw).getOrThrow()
            assertEquals(raw, version.toString())
        }
        assertEquals(SemanticVersion(1, 2, 3, "beta"), SemanticVersion.parse("1.2.3-beta").getOrThrow())
        assertEquals("1.2.3", SemanticVersion(1, 2, 3, "beta").numericString())
    }

    @Test
    fun `parse rejects invalid versions with the raw value and expected pattern`() {
        listOf("", "1.0", "1.0.0.0", "1.0.0-", "-1.0.0", "v1.0.0", "1.a.0", "01.0.0", "1.0.0+build", "2147483648.0.0",
            "99999999999999999999.0.0").forEach { raw ->
            val failure = SemanticVersion.parse(raw).exceptionOrNull()
            assertInstanceOf(IllegalArgumentException::class.java, failure, raw)
            val message = failure!!.message!!
            assertTrue("'$raw'" in message && SemanticVersion.EXPECTED_FORMAT in message, message)
        }
    }

    @Test
    fun `map rejects pattern failures`() {
        val outcome = assertInstanceOf(Outcome.Rejected::class.java, VersionMapper.map("1.0"))
        assertEquals(VersionRejection.PATTERN, outcome.reason)
        assertTrue("'1.0'" in outcome.message && SemanticVersion.EXPECTED_FORMAT in outcome.message, outcome.message)
    }

    @Test
    fun `map rejects Windows limit violations naming component and limit`() {
        mapOf("256.0.0" to ("MAJOR" to 255), "1.256.0" to ("MINOR" to 255), "1.0.65536" to ("PATCH" to 65535))
            .forEach { (raw, expected) ->
                val outcome = assertInstanceOf(Outcome.Rejected::class.java, VersionMapper.map(raw))
                assertEquals(VersionRejection.WINDOWS_LIMIT, outcome.reason)
                assertTrue(expected.first in outcome.message && "${expected.second}" in outcome.message, outcome.message)
            }
        assertInstanceOf(Outcome.Mapped::class.java, VersionMapper.map("255.255.65535"))
    }

    @Test
    fun `map rejects major zero with the macOS message`() {
        val outcome = assertInstanceOf(Outcome.Rejected::class.java, VersionMapper.map("0.9.1"))
        assertEquals(VersionRejection.MACOS_MAJOR_ZERO, outcome.reason)
        assertTrue("macOS bundle versions require a MAJOR component of at least 1" in outcome.message, outcome.message)
    }

    @Test
    fun `map gives numeric versions to Windows and macOS, tilde versions to DEB and RPM, full versions to archives`() {
        val outcome = assertInstanceOf(Outcome.Mapped::class.java, VersionMapper.map("1.4.2-rc.1"))
        assertEquals(SemanticVersion(1, 4, 2, "rc.1"), outcome.version)
        assertEquals(InstallerFormat.entries.toSet(), outcome.byFormat.keys)
        listOf(InstallerFormat.MSI, InstallerFormat.EXE, InstallerFormat.DMG, InstallerFormat.PKG)
            .forEach { assertEquals("1.4.2", outcome.byFormat[it], it.name) }
        listOf(InstallerFormat.DEB, InstallerFormat.RPM)
            .forEach { assertEquals("1.4.2~rc.1", outcome.byFormat[it], it.name) }
        listOf(InstallerFormat.ZIP, InstallerFormat.TAR_GZ)
            .forEach { assertEquals("1.4.2-rc.1", outcome.byFormat[it], it.name) }
    }

    @Test
    fun `map replaces hyphens inside the pre-release suffix for DEB and RPM`() {
        val outcome = assertInstanceOf(Outcome.Mapped::class.java, VersionMapper.map("2.0.1-alpha-2.x-y"))
        listOf(InstallerFormat.DEB, InstallerFormat.RPM)
            .forEach { assertEquals("2.0.1~alpha.2.x.y", outcome.byFormat[it], it.name) }
        assertEquals("2.0.1-alpha-2.x-y", outcome.byFormat[InstallerFormat.TAR_GZ])
    }

    @Test
    fun `map gives the numeric version to DEB and RPM when there is no suffix`() {
        val outcome = assertInstanceOf(Outcome.Mapped::class.java, VersionMapper.map("3.1.4"))
        assertEquals(setOf("3.1.4"), outcome.byFormat.values.toSet())
    }
}
