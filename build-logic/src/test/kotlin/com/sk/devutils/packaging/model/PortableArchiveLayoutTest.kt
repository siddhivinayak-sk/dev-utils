package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PortableArchiveLayoutTest {

    private val version = SemanticVersion.parse("1.2.3-rc.1").getOrThrow()

    @Test
    fun `zip on windows and macos, tar gz on linux`() {
        assertEquals(InstallerFormat.ZIP, PortableArchiveLayout.format(OsFamily.WINDOWS))
        assertEquals(InstallerFormat.ZIP, PortableArchiveLayout.format(OsFamily.MACOS))
        assertEquals(InstallerFormat.TAR_GZ, PortableArchiveLayout.format(OsFamily.LINUX))
    }

    @Test
    fun `archive name uses the full version and the root directory drops the extension`() {
        assertEquals("dev-utils-1.2.3-rc.1-windows-x64.zip", PortableArchiveLayout.archiveFileName(version, TargetPlatform.WINDOWS_X64))
        assertEquals("dev-utils-1.2.3-rc.1-linux-arm64.tar.gz", PortableArchiveLayout.archiveFileName(version, TargetPlatform.LINUX_ARM64))
        assertEquals("dev-utils-1.2.3-rc.1-linux-arm64", PortableArchiveLayout.rootDirectoryName(version, TargetPlatform.LINUX_ARM64))
        assertEquals("dev-utils-1.2.3-rc.1-macos-x64", PortableArchiveLayout.rootDirectoryName(version, TargetPlatform.MACOS_X64))
    }

    @Test
    fun `app image sits in the root directory, inside its app bundle on macos`() {
        assertEquals("dev-utils-1.2.3-rc.1-windows-x64", PortableArchiveLayout.appImagePath(version, TargetPlatform.WINDOWS_X64, "Dev Utils"))
        assertEquals("dev-utils-1.2.3-rc.1-linux-x64", PortableArchiveLayout.appImagePath(version, TargetPlatform.LINUX_X64, "Dev Utils"))
        assertEquals(
            "dev-utils-1.2.3-rc.1-macos-arm64/Dev Utils.app",
            PortableArchiveLayout.appImagePath(version, TargetPlatform.MACOS_ARM64, "Dev Utils"),
        )
    }

    @Test
    fun `windows launchers and runtime executables`() {
        val executable = listOf("Dev Utils.exe", "dev-utils-console.exe", "runtime/bin/java.exe", "runtime/bin/server/jvm.dll")
        val regular = listOf("app/Dev Utils.cfg", "app/x.jar", "runtime/lib/modules", "legal/runtime/java.base/LICENSE", "app/tool.exe", "runtime/bin")
        executable.forEach { assertTrue(PortableArchiveLayout.isExecutable(it, OsFamily.WINDOWS), it) }
        regular.forEach { assertFalse(PortableArchiveLayout.isExecutable(it, OsFamily.WINDOWS), it) }
    }

    @Test
    fun `linux launchers and runtime executables`() {
        val executable = listOf("bin/Dev Utils", "lib/runtime/bin/java", "lib/runtime/lib/jspawnhelper")
        val regular = listOf(
            "lib/app/Dev Utils.cfg", "lib/libapplauncher.so", "lib/runtime/lib/modules", "lib/runtime/lib/jspawnhelper.txt",
            "bin/sub/file", "runtime/bin/java", "lib/Dev Utils.png",
        )
        executable.forEach { assertTrue(PortableArchiveLayout.isExecutable(it, OsFamily.LINUX), it) }
        regular.forEach { assertFalse(PortableArchiveLayout.isExecutable(it, OsFamily.LINUX), it) }
    }

    @Test
    fun `macos launchers and runtime executables`() {
        val executable = listOf(
            "Contents/MacOS/Dev Utils",
            "Contents/runtime/Contents/Home/bin/java",
            "Contents/runtime/Contents/Home/lib/jspawnhelper",
        )
        val regular = listOf(
            "Contents/Info.plist", "Contents/app/x.jar", "Contents/Resources/Dev Utils.icns",
            "Contents/runtime/Contents/Home/lib/libjava.dylib", "Contents/runtime/Contents/Info.plist",
        )
        executable.forEach { assertTrue(PortableArchiveLayout.isExecutable(it, OsFamily.MACOS), it) }
        regular.forEach { assertFalse(PortableArchiveLayout.isExecutable(it, OsFamily.MACOS), it) }
    }

    @Test
    fun `backslashes and a leading slash are normalised`() {
        assertTrue(PortableArchiveLayout.isExecutable("runtime\\bin\\java.exe", OsFamily.WINDOWS))
        assertTrue(PortableArchiveLayout.isExecutable("/bin/Dev Utils", OsFamily.LINUX))
    }
}
