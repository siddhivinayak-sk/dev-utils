package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ArtifactNamer
import com.sk.devutils.packaging.model.ChecksumEntry
import com.sk.devutils.packaging.model.ChecksumFile
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.SemanticVersion
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.random.Random

class ChecksumTaskTest {

    private val version = SemanticVersion.parse("1.0.0-rc.1").getOrThrow()
    private val host = TargetPlatform.detect(System.getProperty("os.name"), System.getProperty("os.arch"))!!

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
        it.extensions.getByType(PackagingExtension::class.java).apply {
            appVersion.set(version.toString())
            metadata.appName.set("Dev Utils")
        }
    }

    private fun Project.checksumTask(): ChecksumTask = tasks.getByName(ChecksumTask.TASK_NAME) as ChecksumTask

    @Test
    fun `sha256Hex streams the file and matches the known digests`(@TempDir dir: File) {
        val abc = dir.resolve("abc").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ChecksumTask.sha256Hex(abc))
        val empty = dir.resolve("empty").apply { writeBytes(ByteArray(0)) }
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ChecksumTask.sha256Hex(empty))

        // Larger than the read buffer, so several chunks are digested.
        val bytes = Random(42).nextBytes(200_003)
        val large = dir.resolve("large").apply { writeBytes(bytes) }
        val expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        assertEquals(expected, ChecksumTask.sha256Hex(large))
    }

    @Test
    fun `artifact names are the portable archive and the host installers, sorted`() {
        assertEquals(
            listOf("dev-utils-1.0.0-rc.1-windows-x64.exe", "dev-utils-1.0.0-rc.1-windows-x64.msi", "dev-utils-1.0.0-rc.1-windows-x64.zip"),
            ChecksumTask.artifactFileNames(version, TargetPlatform.WINDOWS_X64),
        )
        assertEquals(
            listOf("dev-utils-1.0.0-rc.1-linux-arm64.deb", "dev-utils-1.0.0-rc.1-linux-arm64.rpm", "dev-utils-1.0.0-rc.1-linux-arm64.tar.gz"),
            ChecksumTask.artifactFileNames(version, TargetPlatform.LINUX_ARM64),
        )
        assertEquals(emptyList<String>(), ChecksumTask.artifactFileNames("1.0", "Linux", "amd64"))
        assertEquals("dev-utils-1.0.0-rc.1-macos-arm64.sha256", ChecksumTask.checksumFileName("1.0.0-rc.1", "Mac OS X", "aarch64"))
        assertEquals(ChecksumTask.INVALID_CHECKSUM_FILE_NAME, ChecksumTask.checksumFileName("1.0.0", "FreeBSD", "amd64"))
    }

    @Test
    fun `selection keeps existing artifacts of the App_Version and host only`(@TempDir dir: File) {
        val windows = TargetPlatform.WINDOWS_X64
        fun file(name: String, create: Boolean = true) = dir.resolve(name).also { if (create) it.writeText(name) }
        val zip = file(ArtifactNamer.name(version, windows, InstallerFormat.ZIP))
        val msi = file(ArtifactNamer.name(version, windows, InstallerFormat.MSI))
        val missingExe = file(ArtifactNamer.name(version, windows, InstallerFormat.EXE), create = false)
        val staleZip = file(ArtifactNamer.name(SemanticVersion(0, 9, 0), windows, InstallerFormat.ZIP))
        val otherPlatform = file(ArtifactNamer.name(version, TargetPlatform.LINUX_X64, InstallerFormat.TAR_GZ))
        val foreignFormat = file("dev-utils-1.0.0-rc.1-windows-x64.deb")
        val checksum = file(ArtifactNamer.checksumFileName(version, windows))
        val unrelated = file("notes.txt")

        val selected = ChecksumTask.selectArtifacts(
            listOf(zip, checksum, staleZip, missingExe, msi, otherPlatform, foreignFormat, unrelated),
            version,
            windows,
        )
        assertEquals(listOf(msi.name, zip.name), selected.map { it.name })
        assertTrue(ChecksumTask.isHostArtifact(missingExe.name, version, windows))
        assertFalse(ChecksumTask.isHostArtifact("dev-utils-1.0.0-windows-x64.zip", version, windows))
    }

    @Test
    fun `checksums writes the host checksum file into build dist and packageAll is finalised by it`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.checksumTask()
        val dist = project.layout.buildDirectory.dir("dist").get().asFile

        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals(dist.resolve(ArtifactNamer.checksumFileName(version, host)), task.checksumFile.get().asFile)
        assertEquals(ChecksumTask.artifactFileNames(version, host).map { dist.resolve(it) }.toSet(), task.artifacts.files)
        // Inputs are plain paths: running checksums alone must not pull in the producing tasks.
        assertEquals(emptySet<Task>(), task.taskDependencies.getDependencies(task))
        val ordering = task.mustRunAfter.getDependencies(task).map { it.name }
        assertTrue(PortableArchiveTask.TASK_NAME in ordering, ordering.toString())
        assertTrue(NativeInstallerTask.LIFECYCLE_TASK_NAME in ordering, ordering.toString())
        NativeInstallerTask.installerFormats(host.os).forEach {
            assertTrue(NativeInstallerTask.taskName(it) in ordering, ordering.toString())
        }

        val packageAll = project.tasks.getByName(ChecksumTask.PACKAGE_ALL_TASK_NAME)
        assertEquals(PackagingPlugin.TASK_GROUP, packageAll.group)
        assertEquals(
            setOf(PortableArchiveTask.TASK_NAME, NativeInstallerTask.LIFECYCLE_TASK_NAME),
            packageAll.taskDependencies.getDependencies(packageAll).map { it.name }.toSet(),
        )
        assertEquals(setOf(task), packageAll.finalizedBy.getDependencies(packageAll))
    }

    @Test
    fun `execution hashes the existing artifacts with bare names sorted by name`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.checksumTask()
        val dist = project.layout.buildDirectory.dir("dist").get().asFile.apply { mkdirs() }
        val names = ChecksumTask.artifactFileNames(version, host)
        // Create the last two expected artifacts in reverse order; the first stays missing.
        val created = names.drop(1).reversed().map { name -> dist.resolve(name).apply { writeText("content of $name") } }
        dist.resolve(ArtifactNamer.name(SemanticVersion(0, 9, 0), host, InstallerFormat.ZIP)).writeText("stale")

        task.actions.forEach { it.execute(task) }

        val written = task.checksumFile.get().asFile.readText()
        val expected = created.sortedBy { it.name }.map { ChecksumEntry(ChecksumTask.sha256Hex(it), it.name) }
        assertEquals(ChecksumFile.write(expected), written)
        assertEquals(expected, ChecksumFile.read(written).getOrThrow())
    }

    @Test
    fun `execution fails clearly when no artifact exists`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.checksumTask()
        val failure = assertThrows(Throwable::class.java) { task.actions.forEach { it.execute(task) } }
        val message = generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
        assertTrue("No Distribution_Artifacts" in message && host.token in message, message)
        assertTrue(ChecksumTask.artifactFileNames(version, host).first() in message, message)
        assertFalse(task.checksumFile.get().asFile.exists())
    }
}
