package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.TargetPlatform
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PackagingPreconditionsTest {

    @Test
    fun `host platform is detected for a supported host`() {
        assertEquals(TargetPlatform.WINDOWS_X64, PackagingPreconditions.hostPlatform("Windows 11", "amd64").getOrThrow())
        assertEquals(TargetPlatform.LINUX_ARM64, PackagingPreconditions.hostPlatform("Linux", "aarch64").getOrThrow())
    }

    @Test
    fun `unsupported host fails with the unsupported-host message`() {
        val failure = PackagingPreconditions.hostPlatform("Windows 11", "aarch64").exceptionOrNull()!!
        assertEquals(TargetPlatform.unsupportedHostMessage("Windows 11", "aarch64"), failure.message)
    }

    @Test
    fun `valid App_Version is mapped for every format`() {
        val mapped = PackagingPreconditions.mappedVersion("1.2.3-rc.1").getOrThrow()
        assertEquals("1.2.3", mapped.byFormat[InstallerFormat.MSI])
        assertEquals("1.2.3~rc.1", mapped.byFormat[InstallerFormat.RPM])
        assertEquals("1.2.3-rc.1", mapped.byFormat[InstallerFormat.ZIP])
    }

    @Test
    fun `rejected App_Version fails with the VersionMapper message`() {
        listOf("1.0" to "expected pattern", "256.0.0" to "MAJOR", "0.1.0" to "macOS bundle versions").forEach { (raw, text) ->
            val message = PackagingPreconditions.mappedVersion(raw).exceptionOrNull()!!.message!!
            assertTrue("'$raw'" in message && text in message, message)
        }
    }

    @Test
    fun `toolchain tools resolve under bin with the Windows exe suffix`(@TempDir javaHome: File) {
        val bin = javaHome.resolve("bin").apply { mkdirs() }
        listOf("jlink.exe", "jpackage.exe", "jdeps.exe").forEach { bin.resolve(it).writeText("") }

        val windows = ToolchainTools(javaHome, OsFamily.WINDOWS)
        assertEquals(bin.resolve("jlink.exe"), windows.jlink)
        assertEquals(bin.resolve("jpackage.exe"), windows.jpackage)
        assertEquals(bin.resolve("jdeps.exe"), windows.jdeps)
        assertEquals(bin.resolve("jlink"), ToolchainTools(javaHome, OsFamily.LINUX).path("jlink"))
    }

    @Test
    fun `missing toolchain tool fails naming the tool and the toolchain`(@TempDir javaHome: File) {
        val failure = assertThrows(IllegalStateException::class.java) { ToolchainTools(javaHome, OsFamily.MACOS).jpackage }
        val message = failure.message!!
        assertTrue("'jpackage'" in message && javaHome.toString() in message, message)
    }
}
