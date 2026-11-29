package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Properties
import java.util.UUID

/**
 * Missing installer tools fail with the tool name and its install command (Requirement 4.11), and the MSI and EXE
 * installers share the single `jpackageWinUpgradeUuid` value across App_Versions (Requirements 4.8, 4.9).
 */
class InstallerRequirementsTest {

    private val wixCliVersion = "5.0.2"

    /** A search path over a fake file system containing exactly [files] under `/bin`. */
    private fun searchPath(extension: String, vararg files: String) =
        ToolProbe.SearchPath(listOf(File("/bin")), listOf(extension)) { it in files.map { name -> File("/bin", name) }.toSet() }

    private fun failure(format: InstallerFormat, path: ToolProbe.SearchPath): String {
        val result = ToolProbe.check(format, path, wixCliVersion)
        assertTrue(result.isFailure, "$format check should fail")
        return result.exceptionOrNull()!!.message!!
    }

    @Test
    fun `missing wix names the tool, the dotnet install, the extension install, and the download page`(): Unit {
        listOf(InstallerFormat.MSI, InstallerFormat.EXE).forEach { format ->
            val message = failure(format, searchPath(".exe"))
            assertTrue("${format.name} Native_Installer" in message, message)
            assertTrue("'wix'" in message, message)
            assertTrue("dotnet tool install --global wix --version $wixCliVersion" in message, message)
            assertTrue(
                "wix extension add -g WixToolset.Util.wixext/$wixCliVersion WixToolset.UI.wixext/$wixCliVersion" in message,
                message,
            )
            assertTrue("https://wixtoolset.org" in message, message)
        }
    }

    @Test
    fun `missing deb tools are each named with their apt-get install command`(): Unit {
        val both = failure(InstallerFormat.DEB, searchPath(""))
        assertTrue("'fakeroot'" in both && "sudo apt-get install fakeroot" in both, both)
        assertTrue("'dpkg-deb'" in both && "sudo apt-get install dpkg" in both, both)
        assertTrue("required tools are missing" in both, both)

        val onlyDpkg = failure(InstallerFormat.DEB, searchPath("", "fakeroot"))
        assertTrue("'dpkg-deb'" in onlyDpkg && "sudo apt-get install dpkg" in onlyDpkg, onlyDpkg)
        assertFalse("'fakeroot'" in onlyDpkg, onlyDpkg)
        assertTrue("a required tool is missing" in onlyDpkg, onlyDpkg)

        val onlyFakeroot = failure(InstallerFormat.DEB, searchPath("", "dpkg-deb"))
        assertTrue("'fakeroot'" in onlyFakeroot && "sudo apt-get install fakeroot" in onlyFakeroot, onlyFakeroot)
        assertFalse("'dpkg-deb'" in onlyFakeroot, onlyFakeroot)
    }

    @Test
    fun `missing rpmbuild is named with the apt-get and dnf install commands`(): Unit {
        val message = failure(InstallerFormat.RPM, searchPath("", "fakeroot", "dpkg-deb"))
        assertTrue("RPM Native_Installer" in message, message)
        assertTrue("'rpmbuild'" in message, message)
        assertTrue("sudo apt-get install rpm" in message, message)
        assertTrue("sudo dnf install rpm-build" in message, message)
    }

    @Test
    fun `missing wix extensions are named with the wix extension add command`(): Unit {
        val missing = ToolProbe.missingWixExtensions("WixToolset.Util.wixext 5.0.2\n")
        val message = ToolProbe.wixExtensionMessage(InstallerFormat.EXE, missing, wixCliVersion)
        assertTrue("EXE Native_Installer" in message, message)
        assertTrue(ToolProbe.WIX_UI_EXTENSION in message, message)
        assertTrue("wix extension add -g ${ToolProbe.wixExtensionCoordinates(wixCliVersion)}" in message, message)
        assertTrue(ToolProbe.WIX_DOWNLOAD_PAGE in message, message)
    }

    @Test
    fun `a failure message needs at least one missing tool`(): Unit {
        assertThrows(IllegalArgumentException::class.java) { ToolProbe.failureMessage(InstallerFormat.MSI, emptyList()) }
    }

    @Test
    fun `msi and exe share the single upgrade uuid of the metadata across app versions`(@TempDir projectDir: File): Unit {
        val declared = declaredUpgradeUuid()
        UUID.fromString(declared)

        val project = ProjectBuilder.builder().withProjectDir(projectDir).build()
        project.pluginManager.apply("java")
        project.pluginManager.apply("devutils.packaging")
        val metadata = project.extensions.getByType(PackagingExtension::class.java).metadata
        metadata.winUpgradeUuid.set(declared)

        val arguments = listOf("1.2.3", "2.0.0").flatMap { version ->
            listOf(InstallerFormat.MSI, InstallerFormat.EXE).map { format ->
                NativeInstallerTask.jpackageArguments(spec(format, version, metadata.winUpgradeUuid.get()))
            }
        }
        assertNotEquals(arguments[0], arguments[2], "the App_Version should change the arguments")
        val uuids = arguments.map(::upgradeUuid)
        assertEquals(List(uuids.size) { declared }, uuids)
        arguments.forEach { list -> assertTrue(list.none { ".cryptographic_utils" in it }, list.toString()) }
    }

    /** The one value following `--win-upgrade-uuid` in [arguments]. */
    private fun upgradeUuid(arguments: List<String>): String {
        val positions = arguments.indices.filter { arguments[it] == "--win-upgrade-uuid" }
        assertEquals(1, positions.size, arguments.toString())
        return arguments[positions.single() + 1]
    }

    /** `jpackageWinUpgradeUuid` from `crypto-utils/gradle.properties`, the single declaration of the value. */
    private fun declaredUpgradeUuid(): String {
        val file = File("../gradle.properties").takeIf { it.isFile } ?: File("gradle.properties")
        val properties = Properties().apply { file.reader().use { load(it) } }
        return properties.getProperty(PackagingPlugin.Properties.WIN_UPGRADE_UUID)?.trim()
            ?: error("${PackagingPlugin.Properties.WIN_UPGRADE_UUID} missing from ${file.absolutePath}")
    }

    private fun spec(format: InstallerFormat, version: String, winUpgradeUuid: String): NativeInstallerTask.InstallerSpec {
        val dir = File("/work")
        return NativeInstallerTask.InstallerSpec(
            format = format,
            appName = "Dev Utils",
            appVersion = version,
            appImage = dir.resolve("jpackage/Dev Utils"),
            icon = dir.resolve("devutils.ico"),
            vendor = "SK",
            copyright = "Copyright 2026 SK",
            description = "Developer utilities",
            homepage = "https://example.com/dev-utils",
            license = "Proprietary",
            macBundleId = "com.sk.devutils",
            macInstallDirectory = "/Applications",
            winUpgradeUuid = winUpgradeUuid,
            winMenuGroup = "Dev Utils",
            linuxPackageName = "dev-utils",
            linuxMenuGroup = "Development",
            linuxAppCategory = "devel",
            destination = dir.resolve("out"),
        )
    }
}
