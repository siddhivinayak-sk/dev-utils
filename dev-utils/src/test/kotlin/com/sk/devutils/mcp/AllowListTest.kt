package com.sk.devutils.mcp

import com.sk.devutils.util.http.PrivateAddressGuard
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

class AllowListTest {

    @TempDir
    lateinit var root: Path

    private fun allowed(access: FileAccess): Path = assertIs<FileAccess.Allowed>(access).path

    @Test
    fun emptyFileListRefusesEveryPath() {
        val list = FileAllowList(emptyList())
        assertTrue(list.isEmpty)
        val file = Files.createFile(root.resolve("a.txt"))
        assertEquals(FileAccess.Refused(FileAllowList.EMPTY), list.resolveRead(file.toString()))
        assertEquals(FileAccess.Refused(FileAllowList.EMPTY), list.resolveWrite(file.toString()))
    }

    @Test
    fun readsInsideRootAndRefusesOutside() {
        val inside = Files.createDirectory(root.resolve("inside"))
        val outside = Files.createDirectory(root.resolve("outside"))
        val file = Files.createFile(inside.resolve("a.txt"))
        val other = Files.createFile(outside.resolve("b.txt"))
        val list = FileAllowList(listOf(inside.toString()))
        assertEquals(file.toRealPath(), allowed(list.resolveRead(file.toString())))
        assertEquals(FileAccess.Refused(FileAllowList.OUTSIDE), list.resolveRead(other.toString()))
        assertEquals(FileAccess.Refused(FileAllowList.NOT_ABSOLUTE), list.resolveRead("a.txt"))
    }

    @Test
    fun relativeSegmentsAreResolvedBeforeTheCheck() {
        val inside = Files.createDirectory(root.resolve("inside"))
        val outside = Files.createDirectory(root.resolve("outside"))
        val other = Files.createFile(outside.resolve("b.txt"))
        val list = FileAllowList(listOf(inside.toString()))
        val escape = inside.toString() + java.io.File.separator + ".." + java.io.File.separator + "outside" +
            java.io.File.separator + other.fileName
        assertEquals(FileAccess.Refused(FileAllowList.OUTSIDE), list.resolveRead(escape))
        val writeEscape = inside.toString() + java.io.File.separator + ".." + java.io.File.separator + "new.bin"
        assertEquals(FileAccess.Refused(FileAllowList.OUTSIDE), list.resolveWrite(writeEscape))
    }

    @Test
    fun symbolicLinkOutOfTheRootIsRefused() {
        val inside = Files.createDirectory(root.resolve("inside"))
        val outside = Files.createDirectory(root.resolve("outside"))
        val secret = Files.createFile(outside.resolve("secret.txt"))
        val link = inside.resolve("link.txt")
        val created = try {
            Files.createSymbolicLink(link, secret)
            true
        } catch (_: Exception) {
            false
        }
        assumeTrue(created)
        val list = FileAllowList(listOf(inside.toString()))
        assertEquals(FileAccess.Refused(FileAllowList.OUTSIDE), list.resolveRead(link.toString()))
        assertEquals(FileAccess.Refused(FileAllowList.OUTSIDE), list.resolveWrite(link.toString()))
    }

    @Test
    fun readAndWriteRootsAreIndependent() {
        val readDir = Files.createDirectory(root.resolve("in"))
        val writeDir = Files.createDirectory(root.resolve("out"))
        val file = Files.createFile(readDir.resolve("a.txt"))
        val list = FileAllowList(listOf(readDir.toString()), listOf(writeDir.toString()))
        assertIs<FileAccess.Allowed>(list.resolveRead(file.toString()))
        assertIs<FileAccess.Refused>(list.resolveWrite(readDir.resolve("new.bin").toString()))
        assertIs<FileAccess.Allowed>(list.resolveWrite(writeDir.resolve("new.bin").toString()))
        assertIs<FileAccess.Refused>(list.resolveRead(writeDir.resolve("new.bin").toString()))
    }

    private val guard = PrivateAddressGuard { emptyList() }

    @Test
    fun emptyHostListRefusesEveryHost() {
        val hosts = HostAllowList(emptyList(), guard = guard)
        assertEquals(HostAccess.Refused(HostAllowList.EMPTY), hosts.check("https://api.example.com/x"))
    }

    @Test
    fun exactAndWildcardHostsMatch() {
        val hosts = HostAllowList(listOf("api.example.com", "*.trusted.org"), guard = guard)
        assertIs<HostAccess.Allowed>(hosts.check("https://API.example.com:8443/x"))
        assertIs<HostAccess.Allowed>(hosts.check("https://a.b.trusted.org/"))
        assertIs<HostAccess.Refused>(hosts.check("https://trusted.org/"))
        assertIs<HostAccess.Refused>(hosts.check("https://evil-trusted.org/"))
        assertIs<HostAccess.Refused>(hosts.check("https://example.com/"))
        assertIs<HostAccess.Refused>(hosts.check("ftp://api.example.com/"))
    }

    @Test
    fun bareWildcardIsIgnored() {
        val hosts = HostAllowList(listOf("*"), guard = guard)
        assertTrue(hosts.isEmpty)
    }

    @Test
    fun privateAddressesNeedTheFlag() {
        val patterns = listOf("127.0.0.1", "localhost")
        val strict = HostAllowList(patterns, allowPrivateAddresses = false, guard = PrivateAddressGuard())
        assertEquals(HostAccess.Refused(HostAllowList.PRIVATE), strict.check("http://127.0.0.1:8080/"))
        val relaxed = HostAllowList(patterns, allowPrivateAddresses = true, guard = PrivateAddressGuard())
        assertFalse(relaxed.check("http://127.0.0.1:8080/") is HostAccess.Refused)
    }
}
