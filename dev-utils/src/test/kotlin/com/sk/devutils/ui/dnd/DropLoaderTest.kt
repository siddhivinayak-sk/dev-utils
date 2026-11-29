package com.sk.devutils.ui.dnd

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.util.spi.InputKind
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class DropLoaderTest {

    @TempDir
    lateinit var directory: Path

    private var previousLocale: Locale = Locale.ROOT
    private val prompts = mutableListOf<Triple<String, Long, Long>>()

    @BeforeEach
    fun useDefaultBundle() {
        previousLocale = Messages.activeLocale
        Messages.activeLocale = Locale.ROOT
    }

    @AfterEach
    fun restoreLocale() {
        Messages.activeLocale = previousLocale
    }

    private fun loader(settings: DropSettings, answer: Boolean = true): DropLoader =
        DropLoader(settings) { name, size, threshold ->
            prompts += Triple(name, size, threshold)
            answer
        }

    private fun settings(kind: InputKind, threshold: Long = 1024, extensions: Set<String> = emptySet()) =
        DropSettings(UTILITY_ID, kind, threshold, extensions)

    private fun file(name: String, bytes: ByteArray): Path = Files.write(directory.resolve(name), bytes)

    @ParameterizedTest
    @EnumSource(value = InputKind::class, names = ["TEXT", "DUAL_TEXT", "BINARY", "TEXT_OR_FILE"])
    fun droppedTextIsInsertedAsInput(kind: InputKind) {
        val outcome = loader(settings(kind)).load(DroppedItem.Text("hello\nworld"), StandardCharsets.UTF_8)
        assertEquals(DropOutcome.TextLoaded("hello\nworld", null), outcome)
    }

    @ParameterizedTest
    @EnumSource(value = InputKind::class, names = ["IMAGE", "NONE"])
    fun droppedTextIsUnsupportedWhereNoTextIsAccepted(kind: InputKind) {
        val outcome = assertIs<DropOutcome.Failed>(loader(settings(kind)).load(DroppedItem.Text("x"), UTF8))
        assertEquals(FailureKind.VALIDATION, outcome.notice.kind)
        assertEquals("The dropped item \"plain text\" is not supported by this utility.", outcome.notice.message)
        assertEquals("utility=$UTILITY_ID error=unsupported-drop kind=VALIDATION", outcome.logLine)
    }

    @Test
    fun textFileIsDecodedWithTheSelectedCharset() {
        val path = file("note.txt", "café".toByteArray(StandardCharsets.ISO_8859_1))
        val outcome = loader(settings(InputKind.TEXT)).load(DroppedItem.Files(listOf(path)), StandardCharsets.ISO_8859_1)
        assertEquals(DropOutcome.TextLoaded("café", null), outcome)
    }

    @Test
    fun undecodableTextFileFailsNamingTheFileWithoutLoggingContent() {
        val secret = "secret-é"
        val path = file("secret.txt", secret.toByteArray(StandardCharsets.ISO_8859_1))
        val outcome = assertIs<DropOutcome.Failed>(
            loader(settings(InputKind.TEXT)).load(DroppedItem.Files(listOf(path)), UTF8)
        )
        assertEquals(FailureKind.RESOURCE, outcome.notice.kind)
        assertTrue(outcome.notice.message.startsWith("The dropped item \"secret.txt\" could not be loaded."))
        assertEquals(Messages.text("error.resource.encoding.remediation"), outcome.notice.remediation)
        assertFalse(outcome.logLine.contains("secret"))
        assertTrue(outcome.logLine.startsWith("utility=$UTILITY_ID error=java.nio.charset.MalformedInputException"))
    }

    @ParameterizedTest
    @EnumSource(value = InputKind::class, names = ["BINARY", "IMAGE", "TEXT_OR_FILE"])
    fun binaryUtilitiesLoadTheFileBytesUnchanged(kind: InputKind) {
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0xFF.toByte())
        val path = file("image.png", bytes)
        val outcome = assertIs<DropOutcome.BinaryLoaded>(
            loader(settings(kind)).load(DroppedItem.Files(listOf(path)), UTF8)
        )
        assertContentEquals(bytes, outcome.bytes)
        assertEquals("image.png", outcome.fileName)
        assertNull(outcome.report)
    }

    @Test
    fun fileAtTheThresholdLoadsWithoutConfirmation() {
        val path = file("exact.txt", ByteArray(16) { 'a'.code.toByte() })
        val outcome = loader(settings(InputKind.TEXT, threshold = 16)).load(DroppedItem.Files(listOf(path)), UTF8)
        assertEquals(DropOutcome.TextLoaded("a".repeat(16), null), outcome)
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun largeFileIsConfirmedAndDeclinedWithoutLoading() {
        val path = file("big.bin", ByteArray(17))
        val outcome = loader(settings(InputKind.BINARY, threshold = 16), answer = false)
            .load(DroppedItem.Files(listOf(path)), UTF8)
        assertEquals(DropOutcome.Declined("big.bin"), outcome)
        assertEquals(listOf(Triple("big.bin", 17L, 16L)), prompts)
    }

    @Test
    fun largeFileIsLoadedOnceConfirmed() {
        val path = file("big.bin", ByteArray(17) { it.toByte() })
        val outcome = loader(settings(InputKind.BINARY, threshold = 16), answer = true)
            .load(DroppedItem.Files(listOf(path)), UTF8)
        assertContentEquals(ByteArray(17) { it.toByte() }, assertIs<DropOutcome.BinaryLoaded>(outcome).bytes)
        assertEquals(1, prompts.size)
    }

    @Test
    fun onlyTheFirstOfSeveralFilesIsLoadedAndReported() {
        val first = file("first.txt", "one".toByteArray())
        val second = file("second.txt", "two".toByteArray())
        val third = file("third.txt", "three".toByteArray())
        val two = loader(settings(InputKind.TEXT)).load(DroppedItem.Files(listOf(first, second)), UTF8)
        assertEquals(
            DropOutcome.TextLoaded("one", "Loaded only the first dropped file, \"first.txt\"; 1 other dropped file was ignored."),
            two
        )
        val three = assertIs<DropOutcome.TextLoaded>(
            loader(settings(InputKind.TEXT)).load(DroppedItem.Files(listOf(first, second, third)), UTF8)
        )
        assertEquals(
            "Loaded only the first dropped file, \"first.txt\"; 2 other dropped files were ignored.",
            three.report
        )
    }

    @Test
    fun missingFileIsReportedAsUnreadable() {
        val missing = directory.resolve("gone.txt")
        val outcome = assertIs<DropOutcome.Failed>(
            loader(settings(InputKind.TEXT)).load(DroppedItem.Files(listOf(missing)), UTF8)
        )
        assertEquals(FailureKind.RESOURCE, outcome.notice.kind)
        assertEquals(
            "The dropped item \"gone.txt\" could not be loaded. ${Messages.text("error.resource.missing.message")}",
            outcome.notice.message
        )
        assertEquals(Messages.text("error.resource.missing.remediation"), outcome.notice.remediation)
        assertFalse(outcome.logLine.contains("gone.txt"))
    }

    @Test
    fun folderUnsupportedExtensionAndNoInputUtilityAreUnsupported() {
        val folder = Files.createDirectory(directory.resolve("folder"))
        val text = file("notes.txt", "x".toByteArray())
        val cases = listOf(
            settings(InputKind.TEXT) to folder,
            settings(InputKind.IMAGE, extensions = setOf(".PNG", "jpg")) to text,
            settings(InputKind.NONE) to text
        )
        cases.forEach { (settings, path) ->
            val outcome = assertIs<DropOutcome.Failed>(loader(settings).load(DroppedItem.Files(listOf(path)), UTF8))
            val name = path.fileName.toString()
            assertEquals("The dropped item \"$name\" is not supported by this utility.", outcome.notice.message)
            assertEquals(FailureKind.VALIDATION, outcome.notice.kind)
        }
        val image = file("photo.png", byteArrayOf(1))
        val accepted = loader(settings(InputKind.IMAGE, extensions = setOf(".PNG"))).load(DroppedItem.Files(listOf(image)), UTF8)
        assertIs<DropOutcome.BinaryLoaded>(accepted)
    }

    @Test
    fun unknownAndUnreadableItemsAreNamed() {
        val loader = loader(settings(InputKind.TEXT))
        val unknown = assertIs<DropOutcome.Failed>(loader.load(DroppedItem.Unsupported(null), UTF8))
        assertEquals("The dropped item \"unknown item\" is not supported by this utility.", unknown.notice.message)
        val empty = assertIs<DropOutcome.Failed>(loader.load(DroppedItem.Files(emptyList()), UTF8))
        assertEquals(unknown.notice, empty.notice)
        val named = assertIs<DropOutcome.Failed>(loader.load(DroppedItem.Unsupported("image/png"), UTF8))
        assertEquals("The dropped item \"image/png\" is not supported by this utility.", named.notice.message)
        val unreadable = assertIs<DropOutcome.Failed>(
            loader.load(DroppedItem.Unreadable(null, java.io.IOException("C:\\private\\data")), UTF8)
        )
        assertEquals(FailureKind.RESOURCE, unreadable.notice.kind)
        assertTrue(unreadable.notice.message.startsWith("The dropped item \"unknown item\" could not be loaded."))
        assertEquals("utility=$UTILITY_ID error=java.io.IOException kind=RESOURCE", unreadable.logLine)
    }

    @Test
    fun settingsValidateAndDeriveFromLimits() {
        val derived = DropSettings.forLimits(UTILITY_ID, InputKind.TEXT, com.sk.devutils.app.UtilityLimits(42, null))
        assertEquals(42L, derived.largeFileThresholdBytes)
        assertTrue(DropSettings(UTILITY_ID, InputKind.TEXT).acceptsFileName("no-extension"))
        assertFalse(settings(InputKind.IMAGE, extensions = setOf("png")).acceptsFileName("archive"))
        kotlin.test.assertFailsWith<IllegalArgumentException> { DropSettings(" ", InputKind.TEXT) }
        kotlin.test.assertFailsWith<IllegalArgumentException> { DropSettings(UTILITY_ID, InputKind.TEXT, 0) }
    }

    @Test
    fun sizesAndPromptAreHumanReadable() {
        assertEquals("512 B", DropNotices.formatSize(512))
        assertEquals("1.0 KB", DropNotices.formatSize(1024))
        assertEquals("10.0 MB", DropNotices.formatSize(10L * 1024 * 1024))
        assertEquals("2.5 GB", DropNotices.formatSize(5L * 512 * 1024 * 1024))
        assertEquals(
            "The file \"big.log\" is 12.0 MB, which is larger than the 10.0 MB limit. Loading it may be slow. Load it anyway?",
            DropNotices.largeFilePrompt("big.log", 12L * 1024 * 1024, 10L * 1024 * 1024)
        )
    }

    companion object {
        private const val UTILITY_ID = "sample-utility"
        private val UTF8 = StandardCharsets.UTF_8
    }
}
