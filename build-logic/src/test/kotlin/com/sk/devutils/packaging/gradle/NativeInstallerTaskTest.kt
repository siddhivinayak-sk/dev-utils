package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NativeInstallerTaskTest {

    private val dir = File("/work")

    private fun spec(format: InstallerFormat) = NativeInstallerTask.InstallerSpec(
        format = format,
        appName = "Dev Utils",
        appVersion = "1.2.3",
        appImage = dir.resolve("jpackage/Dev Utils"),
        icon = dir.resolve("devutils.ico"),
        vendor = "SK",
        copyright = "Copyright 2026 SK",
        description = "Developer utilities",
        homepage = "https://example.com/dev-utils",
        license = "Proprietary",
        macBundleId = "com.sk.devutils",
        macInstallDirectory = "/Applications",
        winUpgradeUuid = "7e6c0b9a-0c2e-4e8d-9f3a-1b6d2c5a4e10",
        winMenuGroup = "Dev Utils",
        linuxPackageName = "dev-utils",
        linuxMenuGroup = "Development",
        linuxAppCategory = "devel",
        destination = dir.resolve("out"),
    )

    private fun common(type: String): List<String> = listOf(
        "--type", type,
        "--app-image", dir.resolve("jpackage/Dev Utils").absolutePath,
        "--name", "Dev Utils",
        "--app-version", "1.2.3",
        "--vendor", "SK",
        "--copyright", "Copyright 2026 SK",
        "--description", "Developer utilities",
        "--about-url", "https://example.com/dev-utils",
        "--icon", dir.resolve("devutils.ico").absolutePath,
        "--dest", dir.resolve("out").absolutePath,
    )

    private val windows = listOf(
        "--win-per-user-install", "--win-dir-chooser", "--win-menu", "--win-menu-group", "Dev Utils",
        "--win-shortcut-prompt", "--win-shortcut", "--win-upgrade-uuid", "7e6c0b9a-0c2e-4e8d-9f3a-1b6d2c5a4e10",
    )
    private val mac = listOf("--mac-package-identifier", "com.sk.devutils", "--mac-package-name", "Dev Utils")
    private val linux = listOf(
        "--linux-package-name", "dev-utils", "--linux-shortcut", "--linux-menu-group", "Development",
        "--linux-app-category", "devel",
    )

    @Test
    fun `windows installers are per user with chooser, menu, shortcut prompt, and the upgrade uuid`() {
        assertEquals(common("msi") + windows, NativeInstallerTask.jpackageArguments(spec(InstallerFormat.MSI)))
        assertEquals(common("exe") + windows, NativeInstallerTask.jpackageArguments(spec(InstallerFormat.EXE)))
    }

    @Test
    fun `macos installers carry the bundle identity and the pkg installs into Applications`() {
        assertEquals(common("dmg") + mac, NativeInstallerTask.jpackageArguments(spec(InstallerFormat.DMG)))
        assertEquals(
            common("pkg") + mac + listOf("--install-dir", "/Applications"),
            NativeInstallerTask.jpackageArguments(spec(InstallerFormat.PKG)),
        )
    }

    @Test
    fun `linux installers add the menu entry and the rpm license type`() {
        assertEquals(common("deb") + linux, NativeInstallerTask.jpackageArguments(spec(InstallerFormat.DEB)))
        assertEquals(
            common("rpm") + linux + listOf("--linux-rpm-license-type", "Proprietary"),
            NativeInstallerTask.jpackageArguments(spec(InstallerFormat.RPM)),
        )
    }

    @Test
    fun `no installer argument refers to the user data directory`() {
        InstallerFormat.entries.filter { it != InstallerFormat.ZIP && it != InstallerFormat.TAR_GZ }.forEach { format ->
            val arguments = NativeInstallerTask.jpackageArguments(spec(format))
            assertTrue(arguments.none { ".cryptographic_utils" in it || it == "--resource-dir" }, arguments.toString())
        }
    }

    @Test
    fun `formats, hosts, and task names`() {
        assertEquals(listOf(InstallerFormat.MSI, InstallerFormat.EXE), NativeInstallerTask.installerFormats(OsFamily.WINDOWS))
        assertEquals(listOf(InstallerFormat.DMG, InstallerFormat.PKG), NativeInstallerTask.installerFormats(OsFamily.MACOS))
        assertEquals(listOf(InstallerFormat.DEB, InstallerFormat.RPM), NativeInstallerTask.installerFormats(OsFamily.LINUX))
        assertEquals(OsFamily.LINUX, NativeInstallerTask.hostOs(InstallerFormat.RPM))
        assertEquals("msiInstaller", NativeInstallerTask.taskName(InstallerFormat.MSI))
        assertThrows(IllegalArgumentException::class.java) { NativeInstallerTask.hostOs(InstallerFormat.ZIP) }
        assertEquals("dev-utils-1.0.0-rc.1-linux-x64.deb", NativeInstallerTask.artifactFileName("1.0.0-rc.1", "Linux", "amd64", InstallerFormat.DEB))
        assertEquals("dev-utils-invalid-installer.msi", NativeInstallerTask.artifactFileName("1.0", "Windows 11", "amd64", InstallerFormat.MSI))
    }

    @Test
    fun `the single produced installer is found by extension`(@TempDir out: File) {
        assertThrows(GradleException::class.java) { NativeInstallerTask.singleInstaller(out, InstallerFormat.DEB) }
        out.resolve("dev-utils_1.0.0_amd64.deb").writeText("deb")
        out.resolve("notes.txt").writeText("x")
        assertEquals("dev-utils_1.0.0_amd64.deb", NativeInstallerTask.singleInstaller(out, InstallerFormat.DEB).name)
        out.resolve("other_1.0.0_amd64.deb").writeText("deb")
        assertThrows(GradleException::class.java) { NativeInstallerTask.singleInstaller(out, InstallerFormat.DEB) }
    }

    @Test
    fun `only the host installers are registered, with outputs in build dist`(@TempDir projectDir: File) {
        val project = project(projectDir)
        val host = TargetPlatform.detect(System.getProperty("os.name"), System.getProperty("os.arch"))!!
        val hostFormats = NativeInstallerTask.installerFormats(host.os)
        val build = project.layout.buildDirectory.get().asFile

        InstallerFormat.entries.filter { it != InstallerFormat.ZIP && it != InstallerFormat.TAR_GZ }.forEach { format ->
            val task = project.tasks.findByName(NativeInstallerTask.taskName(format))
            if (format !in hostFormats) {
                assertNull(task, format.name)
                return@forEach
            }
            task as NativeInstallerTask
            assertEquals(PackagingPlugin.TASK_GROUP, task.group)
            assertEquals(format, task.format.get())
            assertEquals(build.resolve("dist/dev-utils-2.0.0-${host.token}.${format.name.lowercase()}"), task.outputFile.get().asFile)
            assertEquals(build.resolve("jpackage-installers/${format.name.lowercase()}"), task.workDirectory.get().asFile)
            assertEquals(AppImageTask.iconFileName(host.os), task.icon.get().asFile.name)
            assertEquals("Dev Utils", task.winMenuGroup.get())
            assertEquals("5.0.2", task.wixCliVersion.get())
            assertTrue(AppImageTask.TASK_NAME in task.taskDependencies.getDependencies(task).map { it.name })
        }
        val lifecycle = project.tasks.getByName(NativeInstallerTask.LIFECYCLE_TASK_NAME)
        assertEquals(
            hostFormats.map(NativeInstallerTask::taskName).toSet(),
            lifecycle.taskDependencies.getDependencies(lifecycle).map { it.name }.toSet(),
        )
    }

    private fun project(dir: File): Project = ProjectBuilder.builder().withProjectDir(dir).build().also {
        it.pluginManager.apply("java")
        it.pluginManager.apply("devutils.packaging")
        it.extensions.getByType(PackagingExtension::class.java).apply {
            appVersion.set("2.0.0")
            metadata.appName.set("Dev Utils")
            wixCliVersion.set("5.0.2")
        }
    }
}
