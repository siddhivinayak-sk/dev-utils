package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ArtifactNamerTest {

    private val v100 = SemanticVersion(1, 0, 0)

    @Test
    fun `name uses the documented grammar and extension map`(): Unit {
        assertEquals("dev-utils-1.0.0-linux-arm64.tar.gz", ArtifactNamer.name(v100, TargetPlatform.LINUX_ARM64, InstallerFormat.TAR_GZ))
        assertEquals("dev-utils-1.0.0-windows-x64.msi", ArtifactNamer.name(v100, TargetPlatform.WINDOWS_X64, InstallerFormat.MSI))
        assertEquals(
            mapOf(
                InstallerFormat.ZIP to "zip", InstallerFormat.TAR_GZ to "tar.gz", InstallerFormat.MSI to "msi",
                InstallerFormat.EXE to "exe", InstallerFormat.DMG to "dmg", InstallerFormat.PKG to "pkg",
                InstallerFormat.DEB to "deb", InstallerFormat.RPM to "rpm",
            ),
            InstallerFormat.entries.associateWith { ArtifactNamer.extension(it) },
        )
    }

    @Test
    fun `checksum file names follow the grammar`(): Unit {
        val version = SemanticVersion(2, 3, 4, "rc.1")
        assertEquals("dev-utils-2.3.4-rc.1-macos-x64.sha256", ArtifactNamer.checksumFileName(version, TargetPlatform.MACOS_X64))
        assertEquals("dev-utils-2.3.4-rc.1-SHA256SUMS.txt", ArtifactNamer.combinedChecksumFileName(version))
    }

    @Test
    fun `parse recovers suffixes containing dashes dots and platform-like fragments`(): Unit {
        val version = SemanticVersion(1, 0, 0, "linux-x64")
        val name = ArtifactNamer.name(version, TargetPlatform.MACOS_ARM64, InstallerFormat.ZIP)
        assertEquals("dev-utils-1.0.0-linux-x64-macos-arm64.zip", name)
        assertEquals(
            ArtifactNamer.ArtifactCoordinates(version, TargetPlatform.MACOS_ARM64, InstallerFormat.ZIP),
            ArtifactNamer.parse(name),
        )

        val tricky = SemanticVersion(3, 1, 4, "beta.2-a.tar.gz-x64")
        assertEquals(
            ArtifactNamer.ArtifactCoordinates(tricky, TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ),
            ArtifactNamer.parse(ArtifactNamer.name(tricky, TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ)),
        )
    }

    @Test
    fun `parse rejects names that are not Artifact_Names`(): Unit {
        assertNull(ArtifactNamer.parse("dev-utils-1.0.0-linux-x64.sha256"))
        assertNull(ArtifactNamer.parse("dev-utils-1.0.0-windows-arm64.msi"))
        assertNull(ArtifactNamer.parse("other-1.0.0-linux-x64.deb"))
        assertNull(ArtifactNamer.parse("dev-utils-01.0.0-linux-x64.deb"))
        assertNull(ArtifactNamer.parse("dev-utils-linux-x64.deb"))
        assertNull(ArtifactNamer.parse(""))
    }
}
