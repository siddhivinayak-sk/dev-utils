package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.Project
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.bundling.Compression
import org.gradle.api.tasks.bundling.Tar
import org.gradle.api.tasks.bundling.Zip
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.gradle.api.provider.Provider
import java.io.File

class PortableArchiveTaskTest {

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
        it.extensions.getByType(PackagingExtension::class.java).apply {
            appVersion.set("1.0.0-rc.1")
            metadata.appName.set("Dev Utils")
        }
    }

    @Test
    fun `archive is named after the artifact and written to build dist with the host format`(@TempDir dir: File) {
        val project = project(dir)
        val task = project.tasks.getByName(PortableArchiveTask.TASK_NAME) as AbstractArchiveTask
        val host = TargetPlatform.detect(System.getProperty("os.name"), System.getProperty("os.arch"))!!
        val extension = if (host.os == OsFamily.LINUX) "tar.gz" else "zip"

        assertEquals(PackagingPlugin.TASK_GROUP, task.group)
        assertEquals("dev-utils-1.0.0-rc.1-${host.token}.$extension", task.archiveFileName.get())
        assertEquals(project.layout.buildDirectory.dir("dist").get().asFile, task.destinationDirectory.get().asFile)
        if (host.os == OsFamily.LINUX) {
            assertTrue(task is Tar)
            assertEquals(Compression.GZIP, (task as Tar).compression)
        } else {
            assertTrue(task is Zip)
        }
        assertTrue(AppImageTask.TASK_NAME in task.taskDependencies.getDependencies(task).map { it.name })
    }

    @Test
    fun `names and paths follow the host and fall back when invalid`() {
        assertEquals("dev-utils-2.0.0-windows-x64.zip", PortableArchiveTask.archiveFileName("2.0.0", "Windows 11", "amd64"))
        assertEquals("dev-utils-2.0.0-linux-arm64.tar.gz", PortableArchiveTask.archiveFileName("2.0.0", "Linux", "aarch64"))
        assertEquals(
            "dev-utils-2.0.0-macos-arm64/Dev Utils.app",
            PortableArchiveTask.appImagePath("2.0.0", "Mac OS X", "aarch64", "Dev Utils"),
        )
        assertEquals(PortableArchiveTask.INVALID_ARCHIVE_NAME, PortableArchiveTask.archiveFileName("2.0", "Linux", "amd64"))
        assertEquals(PortableArchiveTask.INVALID_ARCHIVE_NAME, PortableArchiveTask.archiveFileName("2.0.0", "FreeBSD", "amd64"))
    }

    @Test
    fun `validation fails with the unsupported-host and VersionMapper messages`(@TempDir dir: File) {
        val project = project(dir)
        fun validate(version: String, osName: String, osArch: String): String {
            val action = PortableArchiveTask.ValidateHostAndVersion(constant(project, version), constant(project, osName), constant(project, osArch))
            val failure = assertThrows(Throwable::class.java) { action.execute(project.tasks.getByName(PortableArchiveTask.TASK_NAME)) }
            return failure.message.orEmpty()
        }
        val host = validate("1.0.0", "FreeBSD", "amd64")
        assertTrue("FreeBSD" in host && "linux-arm64" in host, host)
        val version = validate("1.0", "Linux", "amd64")
        assertTrue("'1.0'" in version && "MAJOR.MINOR.PATCH" in version, version)
    }

    private fun constant(project: Project, value: String): Provider<String> = project.providers.provider { value }
}
