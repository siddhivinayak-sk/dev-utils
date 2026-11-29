package com.sk.devutils.ui.tab

import com.sk.devutils.ui.dnd.FileLoadConfirmer
import com.sk.devutils.ui.dnd.FileLoadMode
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.util.spi.TextPosition
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class TabFileIoTest {
    @TempDir
    lateinit var directory: Path

    private val accept = FileLoadConfirmer { _, _, _ -> true }
    private val decline = FileLoadConfirmer { _, _, _ -> false }

    @Test
    fun textLoadsWithTheSelectedCharsetAndBinaryLoadsRawBytes() {
        val file = directory.resolve("latin.txt")
        file.writeBytes("café".toByteArray(Charsets.ISO_8859_1))
        val text = assertIs<FileLoadResult.Text>(
            TabFileIo.load("u", file, FileLoadMode.TEXT, Charsets.ISO_8859_1, 1024, accept)
        )
        assertEquals("café", text.text)
        val binary = assertIs<FileLoadResult.Binary>(
            TabFileIo.load("u", file, FileLoadMode.BINARY, Charsets.UTF_8, 1024, accept)
        )
        assertEquals("latin.txt", binary.input.fileName)
        assertContentEquals(file.readBytes(), binary.input.bytes)
        val bom = directory.resolve("bom.txt")
        bom.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hi".toByteArray())
        assertEquals("hi", assertIs<FileLoadResult.Text>(TabFileIo.load("u", bom, FileLoadMode.TEXT, Charsets.UTF_8, 1024, accept)).text)
    }

    @Test
    fun unreadableOrMisencodedFilesProduceAResourceNotice() {
        val file = directory.resolve("bad.txt")
        file.writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
        val misencoded = assertIs<FileLoadResult.Failed>(
            TabFileIo.load("u", file, FileLoadMode.TEXT, Charsets.UTF_8, 1024, accept)
        )
        assertEquals(FailureKind.RESOURCE, misencoded.notice.kind)
        assertTrue(misencoded.notice.message.contains("bad.txt"))
        assertTrue(misencoded.notice.remediation.isNotBlank())
        val missing = assertIs<FileLoadResult.Failed>(
            TabFileIo.load("u", directory.resolve("none.txt"), FileLoadMode.TEXT, Charsets.UTF_8, 1024, accept)
        )
        assertEquals(FailureKind.RESOURCE, missing.notice.kind)
        assertFalse(missing.logLine.contains("none.txt"))
    }

    @Test
    fun largeFilesRequireConfirmation() {
        val file = directory.resolve("large.txt")
        file.writeBytes(ByteArray(64) { 'a'.code.toByte() })
        assertIs<FileLoadResult.Declined>(TabFileIo.load("u", file, FileLoadMode.TEXT, Charsets.UTF_8, 16, decline))
        assertIs<FileLoadResult.Text>(TabFileIo.load("u", file, FileLoadMode.TEXT, Charsets.UTF_8, 16, accept))
    }

    @Test
    fun saveEncodesWithTheSelectedCharsetAndRejectsUnrepresentableText() {
        val target = directory.resolve("out.txt")
        val saved = assertIs<FileSaveResult.Saved>(TabFileIo.save("u", target, "a\r\nb", Charsets.UTF_16LE))
        assertEquals(8, saved.byteCount)
        assertContentEquals("a\r\nb".toByteArray(Charsets.UTF_16LE), target.readBytes())
        val failed = assertIs<FileSaveResult.Failed>(TabFileIo.save("u", target, "ok\n€", Charsets.US_ASCII))
        assertEquals(TextPosition(2, 1), failed.notice.position)
        assertFalse(failed.logLine.contains("€"))
        val directoryTarget = assertIs<FileSaveResult.Failed>(TabFileIo.save("u", directory, "x", Charsets.UTF_8))
        assertEquals(FailureKind.RESOURCE, directoryTarget.notice.kind)
        assertTrue(Files.isDirectory(directory))
    }
}
