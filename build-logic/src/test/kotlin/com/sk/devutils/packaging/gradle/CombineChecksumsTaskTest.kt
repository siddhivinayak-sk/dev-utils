package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ArtifactNamer
import com.sk.devutils.packaging.model.ChecksumEntry
import com.sk.devutils.packaging.model.ChecksumFile
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.SemanticVersion
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CombineChecksumsTaskTest {

    private val version = SemanticVersion.parse("1.0.0").getOrThrow()
    private val combinedName = "dev-utils-1.0.0-SHA256SUMS.txt"

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
        it.extensions.getByType(PackagingExtension::class.java).appVersion.set(version.toString())
    }

    private fun Project.combineTask(directory: File): CombineChecksumsTask =
        (tasks.getByName(CombineChecksumsTask.TASK_NAME) as CombineChecksumsTask).also {
            it.checksumsDirectory.set(directory)
        }

    private fun CombineChecksumsTask.run() = actions.forEach { it.execute(this) }

    private fun failureMessage(task: CombineChecksumsTask): String {
        val failure = assertThrows(Throwable::class.java) { task.run() }
        return generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
    }

    /** Writes the artifacts of [platform] into [directory] and its per-platform Checksum_File listing them. */
    private fun writePlatform(directory: File, platform: TargetPlatform, vararg formats: InstallerFormat): List<ChecksumEntry> {
        directory.mkdirs()
        val entries = formats.map { format ->
            val artifact = directory.resolve(ArtifactNamer.name(version, platform, format)).apply { writeText("content of $name") }
            ChecksumEntry(ChecksumTask.sha256Hex(artifact), artifact.name)
        }
        directory.resolve(ArtifactNamer.checksumFileName(version, platform)).writeText(ChecksumFile.write(entries))
        return entries
    }

    @Test
    fun `combineChecksums writes the combined file into the input directory by default`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        val task = project(dir).combineTask(artifacts)
        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(artifacts.resolve(combinedName), task.combinedChecksumsFile.get().asFile)
    }

    @Test
    fun `execution verifies every artifact and writes the sorted combined checksum file`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        val entries = writePlatform(artifacts, TargetPlatform.WINDOWS_X64, InstallerFormat.ZIP, InstallerFormat.MSI, InstallerFormat.EXE) +
            writePlatform(artifacts, TargetPlatform.LINUX_ARM64, InstallerFormat.TAR_GZ, InstallerFormat.DEB, InstallerFormat.RPM)
        artifacts.resolve("dev-utils-0.9.0-linux-arm64.deb").writeText("stale artifact of another version")
        val task = project(dir).combineTask(artifacts)

        task.run()

        val written = artifacts.resolve(combinedName).readText()
        assertEquals(ChecksumFile.write(entries.sortedBy { it.artifactName }), written)
        assertEquals(6, ChecksumFile.read(written).getOrThrow().size)
    }

    @Test
    fun `an artifact whose digest differs from its checksum file fails with both digests`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        val entries = writePlatform(artifacts, TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ, InstallerFormat.DEB)
        val deb = artifacts.resolve(entries.last().artifactName).apply { writeText("corrupted download") }
        val task = project(dir).combineTask(artifacts)

        val message = failureMessage(task)
        assertTrue("do not match their Checksum_Files" in message, message)
        assertTrue("${deb.name} has SHA-256 ${ChecksumTask.sha256Hex(deb)} but the Checksum_File lists ${entries.last().digestHex}" in message, message)
        assertFalse(artifacts.resolve(combinedName).exists())
    }

    @Test
    fun `a listed artifact that is missing fails`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        val entries = writePlatform(artifacts, TargetPlatform.MACOS_ARM64, InstallerFormat.ZIP, InstallerFormat.DMG)
        artifacts.resolve(entries.first().artifactName).delete()

        val message = failureMessage(project(dir).combineTask(artifacts))
        assertTrue("${entries.first().artifactName} is missing" in message, message)
    }

    @Test
    fun `an artifact of the App_Version that no checksum file lists fails`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        writePlatform(artifacts, TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ)
        artifacts.resolve("dev-utils-1.0.0-linux-x64.rpm").writeText("unlisted")

        val message = failureMessage(project(dir).combineTask(artifacts))
        assertTrue("not listed in any Checksum_File: dev-utils-1.0.0-linux-x64.rpm" in message, message)
        assertFalse(artifacts.resolve(combinedName).exists())
    }

    @Test
    fun `a malformed checksum file fails with its file name and line number`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        writePlatform(artifacts, TargetPlatform.LINUX_ARM64, InstallerFormat.TAR_GZ)
        val checksumFile = artifacts.resolve(ArtifactNamer.checksumFileName(version, TargetPlatform.LINUX_ARM64))
        checksumFile.appendText("garbage\n")

        val message = failureMessage(project(dir).combineTask(artifacts))
        assertTrue("Checksum file ${checksumFile.name} line 2 is malformed" in message, message)
    }

    @Test
    fun `artifacts downloaded into subdirectories fail with the merge-multiple hint`(@TempDir dir: File): Unit {
        val artifacts = dir.resolve("artifacts")
        writePlatform(artifacts.resolve("dev-utils-windows-x64"), TargetPlatform.WINDOWS_X64, InstallerFormat.ZIP)
        writePlatform(artifacts.resolve("dev-utils-linux-x64"), TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ)

        val message = failureMessage(project(dir).combineTask(artifacts))
        assertTrue("No Checksum_Files (*.sha256) found in $artifacts" in message, message)
        assertTrue("(dev-utils-linux-x64, dev-utils-windows-x64)" in message, message)
        assertTrue("merge-multiple: true" in message, message)
    }

    @Test
    fun `a missing input directory fails with the download hint`(@TempDir dir: File): Unit {
        val message = failureMessage(project(dir).combineTask(dir.resolve("absent")))
        assertTrue("does not exist" in message && "merge-multiple: true" in message, message)
        assertTrue("-P${CombineChecksumsTask.CHECKSUMS_DIR_PROPERTY}=<dir>" in message, message)
    }
}
