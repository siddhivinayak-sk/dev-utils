package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ToolProbeTest {

    /** A search path over a fake file system containing exactly [files]. */
    private fun searchPath(directories: List<String>, extensions: List<String>, vararg files: String) =
        ToolProbe.SearchPath(directories.map(::File), extensions) { it in files.map(::File).toSet() }

    @Test
    fun `find returns the first directory and extension that matches`() {
        val path = searchPath(listOf("/a", "/b"), listOf(".com", ".exe"), "/b/wix.exe", "/b/wix.com", "/a/tool.exe")
        assertEquals(File("/b/wix.com"), path.find("wix"))
        assertEquals(File("/a/tool.exe"), path.find("tool"))
        assertNull(path.find("candle"))
    }

    @Test
    fun `windows search uses PATH, PATHEXT, dotnet tools, and WiX v3 install directories`() {
        val programFiles = File("C:/Program Files")
        val environment = mapOf(
            "Path" to "C:\\bin;\"C:\\quoted dir\";;",
            "PATHEXT" to ".COM;.EXE",
            "USERPROFILE" to "C:/Users/me",
            "ProgramFiles" to programFiles.path,
        )
        val v3 = listOf("WiX Toolset v3.11", "WiX Toolset v3.14", "Other").map(programFiles::resolve)
        val path = ToolProbe.hostSearchPath(
            OsFamily.WINDOWS, environment, "C:/Users/me",
            listDirectories = { if (it == programFiles) v3 else emptyList() },
            isExecutable = { false },
        )
        assertEquals(
            listOf(
                File("C:\\bin"), File("C:\\quoted dir"), File("C:/Users/me/.dotnet/tools"),
                programFiles.resolve("WiX Toolset v3.14/bin"), programFiles.resolve("WiX Toolset v3.11/bin"),
            ),
            path.directories,
        )
        assertEquals(listOf(".com", ".exe"), path.executableExtensions)
    }

    @Test
    fun `unix search uses only PATH entries without extensions`() {
        val path = ToolProbe.hostSearchPath(OsFamily.LINUX, mapOf("PATH" to "/usr/local/bin:/usr/bin"), "/home/me") { false }
        assertEquals(listOf(File("/usr/local/bin"), File("/usr/bin")), path.directories)
        assertEquals(listOf(""), path.executableExtensions)
    }

    @Test
    fun `wix v4 or a complete WiX v3 pair satisfies the windows installers`() {
        val dirs = listOf("/bin")
        val exts = listOf(".exe")
        assertTrue(ToolProbe.missing(InstallerFormat.MSI, searchPath(dirs, exts, "/bin/wix.exe"), "5.0.2").isEmpty())
        assertTrue(ToolProbe.missing(InstallerFormat.EXE, searchPath(dirs, exts, "/bin/candle.exe", "/bin/light.exe"), "5.0.2").isEmpty())
        assertEquals(
            listOf("wix"),
            ToolProbe.missing(InstallerFormat.MSI, searchPath(dirs, exts, "/bin/candle.exe"), "5.0.2").map { it.tool },
        )
    }

    @Test
    fun `linux installers need their own tools and macos installers need none`() {
        val dirs = listOf("/usr/bin")
        val exts = listOf("")
        assertEquals(listOf("fakeroot"), ToolProbe.missing(InstallerFormat.DEB, searchPath(dirs, exts, "/usr/bin/dpkg-deb"), "5.0.2").map { it.tool })
        assertEquals(listOf("rpmbuild"), ToolProbe.missing(InstallerFormat.RPM, searchPath(dirs, exts, "/usr/bin/fakeroot"), "5.0.2").map { it.tool })
        assertTrue(ToolProbe.check(InstallerFormat.RPM, searchPath(dirs, exts, "/usr/bin/rpmbuild"), "5.0.2").isSuccess)
        assertTrue(ToolProbe.check(InstallerFormat.DMG, searchPath(dirs, exts), "5.0.2").isSuccess)
        assertTrue(ToolProbe.check(InstallerFormat.PKG, searchPath(dirs, exts), "5.0.2").isSuccess)
    }

    @Test
    fun `wix extension listing is parsed for the util and ui extensions`() {
        val both = "WixToolset.UI.wixext 5.0.2\nWixToolset.Util.wixext 5.0.2\n"
        assertEquals(emptyList<String>(), ToolProbe.missingWixExtensions(both))
        assertEquals(listOf(ToolProbe.WIX_UI_EXTENSION), ToolProbe.missingWixExtensions("WixToolset.Util.wixext 5.0.2\n"))
        assertEquals(
            listOf(ToolProbe.WIX_UI_EXTENSION),
            ToolProbe.missingWixExtensions("WixToolset.UI.wixext 6.0.0 (damaged)\r\nWixToolset.Util.wixext 5.0.2\r\n"),
        )
        assertEquals(ToolProbe.requiredWixExtensions, ToolProbe.missingWixExtensions(""))
    }
}
