package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.util.HexFormat

class CombinedChecksumsTest {

    private val version = SemanticVersion.parse("1.0.0").getOrThrow()
    private val digestA = "a".repeat(64)
    private val digestB = "b".repeat(64)

    /** Distribution_Artifact formats each Target_Platform publishes (portable archive plus native installers). */
    private val formatsByOs = mapOf(
        OsFamily.WINDOWS to listOf(InstallerFormat.ZIP, InstallerFormat.MSI, InstallerFormat.EXE),
        OsFamily.MACOS to listOf(InstallerFormat.ZIP, InstallerFormat.DMG, InstallerFormat.PKG),
        OsFamily.LINUX to listOf(InstallerFormat.TAR_GZ, InstallerFormat.DEB, InstallerFormat.RPM),
    )

    /** A distinct, valid digest per artifact name. */
    private fun digestOf(name: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(name.toByteArray()))

    private fun entriesFor(platform: TargetPlatform): List<ChecksumEntry> =
        formatsByOs.getValue(platform.os).map { format ->
            val name = ArtifactNamer.name(version, platform, format)
            ChecksumEntry(digestOf(name), name)
        }

    /** The five per-platform Checksum_Files, each with its lines in format order (not name order). */
    private fun platformSources(): List<CombinedChecksums.Source> = TargetPlatform.entries.map { platform ->
        CombinedChecksums.Source(ArtifactNamer.checksumFileName(version, platform), ChecksumFile.write(entriesFor(platform)))
    }

    private fun failure(sources: List<CombinedChecksums.Source>): CombinedChecksumException {
        val error = CombinedChecksums.combine(sources, version).exceptionOrNull()
        assertTrue(error is CombinedChecksumException, error.toString())
        return error as CombinedChecksumException
    }

    @Test
    fun `combine merges sources sorted by artifact name`(): Unit {
        val sources = listOf(
            CombinedChecksums.Source("dev-utils-1.0.0-windows-x64.sha256", "$digestA  dev-utils-1.0.0-windows-x64.zip\n"),
            CombinedChecksums.Source("dev-utils-1.0.0-linux-x64.sha256", "$digestB  dev-utils-1.0.0-linux-x64.tar.gz\n"),
        )
        assertEquals(
            listOf(
                ChecksumEntry(digestB, "dev-utils-1.0.0-linux-x64.tar.gz"),
                ChecksumEntry(digestA, "dev-utils-1.0.0-windows-x64.zip"),
            ),
            CombinedChecksums.combine(sources, version).getOrThrow(),
        )
    }

    @Test
    fun `combine names the file and line of a malformed entry`(): Unit {
        val sources = listOf(
            CombinedChecksums.Source(
                "dev-utils-1.0.0-linux-x64.sha256",
                "$digestA  dev-utils-1.0.0-linux-x64.deb\nnot a checksum line\n",
            ),
        )
        val error = CombinedChecksums.combine(sources, version).exceptionOrNull() as CombinedChecksumException
        assertEquals("dev-utils-1.0.0-linux-x64.sha256", error.fileName)
        assertEquals(2, error.lineNumber)
        assertTrue("dev-utils-1.0.0-linux-x64.sha256" in error.message!! && "line 2" in error.message!!, error.message)
    }

    @Test
    fun `combine merges the five platform files into one sorted list of all fifteen artifacts`(): Unit {
        val combined = CombinedChecksums.combine(platformSources().reversed(), version).getOrThrow()

        val expected = TargetPlatform.entries.flatMap(::entriesFor).sortedBy { it.artifactName }
        assertEquals(15, combined.size)
        assertEquals(expected, combined)
        assertEquals(combined.map { it.artifactName }.sorted(), combined.map { it.artifactName })

        // The combined Checksum_File is written in the sha256sum format and reads back unchanged.
        val text = ChecksumFile.write(combined)
        assertEquals(15, text.lines().count { it.isNotEmpty() })
        assertEquals("${expected.first().digestHex}  dev-utils-1.0.0-linux-arm64.deb", text.lines().first())
        assertEquals(combined, ChecksumFile.read(text).getOrThrow())
    }

    @Test
    fun `a malformed line in one of the five files fails with that file name and line number`(): Unit {
        val linuxArm64 = ArtifactNamer.checksumFileName(version, TargetPlatform.LINUX_ARM64)
        val sources = platformSources().map { source ->
            if (source.fileName != linuxArm64) source else {
                val lines = source.text.lines().toMutableList()
                lines[1] = "${digestA.take(63)}  dev-utils-1.0.0-linux-arm64.rpm"
                source.copy(text = lines.joinToString("\n"))
            }
        }

        val error = failure(sources)
        assertEquals(linuxArm64, error.fileName)
        assertEquals(2, error.lineNumber)
        val message = error.message!!
        assertTrue(message.startsWith("Checksum file $linuxArm64 line 2 is malformed"), message)
    }

    @Test
    fun `a file not named for the App_Version and a Target_Platform is rejected`(): Unit {
        for (fileName in listOf("dev-utils-0.9.0-linux-x64.sha256", "dev-utils-1.0.0-freebsd-x64.sha256", "SHA256SUMS")) {
            val error = failure(listOf(CombinedChecksums.Source(fileName, "$digestA  dev-utils-1.0.0-linux-x64.deb\n")))
            assertEquals(fileName, error.fileName)
            assertNull(error.lineNumber)
            val message = error.message!!
            assertTrue("$fileName is not a Checksum_File of Dev Utils 1.0.0" in message, message)
            assertTrue("dev-utils-1.0.0-linux-x64.sha256" in message, message)
        }
    }

    @Test
    fun `an entry of another version, another platform, or no Artifact_Name is rejected with its line`(): Unit {
        val fileName = ArtifactNamer.checksumFileName(version, TargetPlatform.LINUX_X64)
        val first = "$digestA  dev-utils-1.0.0-linux-x64.deb\n"
        val cases = mapOf(
            "dev-utils-0.9.0-linux-x64.rpm" to "has version 0.9.0 but appVersion is 1.0.0",
            "dev-utils-1.0.0-linux-arm64.rpm" to "is for linux-arm64 but the file is for linux-x64",
            "notes.txt" to "is not an Artifact_Name",
        )
        for ((name, problem) in cases) {
            val error = failure(listOf(CombinedChecksums.Source(fileName, "$first$digestB  $name\n")))
            assertEquals(fileName, error.fileName)
            assertEquals(2, error.lineNumber)
            val message = error.message!!
            assertTrue(message.startsWith("Checksum file $fileName line 2: $name"), message)
            assertTrue(problem in message, message)
        }
    }

    @Test
    fun `conflicting digests for one artifact fail and name both files and lines`(): Unit {
        val fileName = ArtifactNamer.checksumFileName(version, TargetPlatform.WINDOWS_X64)
        val zip = "dev-utils-1.0.0-windows-x64.zip"

        // Within one file.
        val sameFile = failure(
            listOf(CombinedChecksums.Source(fileName, "$digestA  $zip\n$digestA  dev-utils-1.0.0-windows-x64.msi\n$digestB  $zip\n")),
        )
        assertEquals(fileName, sameFile.fileName)
        assertEquals(3, sameFile.lineNumber)
        assertEquals(
            "Conflicting SHA-256 digests for $zip: $digestA in $fileName line 1 but $digestB in $fileName line 3",
            sameFile.message,
        )

        // Across two copies of the platform file (for example the same artifact downloaded twice).
        val twoFiles = failure(
            listOf(
                CombinedChecksums.Source(fileName, "$digestA  $zip\n"),
                CombinedChecksums.Source(fileName, "$digestA  dev-utils-1.0.0-windows-x64.exe\n$digestB  $zip\n"),
            ),
        )
        assertEquals(2, twoFiles.lineNumber)
        val message = twoFiles.message!!
        assertTrue("$digestA in $fileName line 1" in message && "$digestB in $fileName line 2" in message, message)
    }

    @Test
    fun `an identical duplicate entry is listed once`(): Unit {
        val fileName = ArtifactNamer.checksumFileName(version, TargetPlatform.MACOS_ARM64)
        val dmg = "dev-utils-1.0.0-macos-arm64.dmg"
        val sources = listOf(
            CombinedChecksums.Source(fileName, "$digestA  $dmg\n$digestA  $dmg\n"),
            CombinedChecksums.Source(fileName, "$digestA  $dmg\n"),
        )
        assertEquals(listOf(ChecksumEntry(digestA, dmg)), CombinedChecksums.combine(sources, version).getOrThrow())
    }

    @Test
    fun `no sources or an empty file fail clearly`(): Unit {
        val none = failure(emptyList())
        assertNull(none.fileName)
        assertTrue("No Checksum_Files (*.sha256) of Dev Utils 1.0.0" in none.message!!, none.message)

        val fileName = ArtifactNamer.checksumFileName(version, TargetPlatform.LINUX_X64)
        val empty = failure(listOf(CombinedChecksums.Source(fileName, "")))
        assertEquals(fileName, empty.fileName)
        assertNull(empty.lineNumber)
        assertEquals("Checksum file $fileName lists no artifacts", empty.message)
    }

    @Test
    fun `unlistedArtifacts returns artifacts of the App_Version missing from the entries, sorted and once`(): Unit {
        val entries = listOf(ChecksumEntry(digestA, "dev-utils-1.0.0-linux-x64.tar.gz"))
        val fileNames = listOf(
            "dev-utils-1.0.0-windows-x64.zip",
            "dev-utils-1.0.0-linux-x64.tar.gz",
            "dev-utils-1.0.0-linux-x64.deb",
            "dev-utils-1.0.0-linux-x64.deb",
            "dev-utils-0.9.0-linux-x64.rpm",
            "dev-utils-1.0.0-linux-x64.sha256",
            "dev-utils-1.0.0-SHA256SUMS.txt",
            "notes.txt",
        )
        assertEquals(
            listOf("dev-utils-1.0.0-linux-x64.deb", "dev-utils-1.0.0-windows-x64.zip"),
            CombinedChecksums.unlistedArtifacts(entries, fileNames, version),
        )
        assertEquals(emptyList<String>(), CombinedChecksums.unlistedArtifacts(entries, listOf(entries.single().artifactName), version))
    }
}
