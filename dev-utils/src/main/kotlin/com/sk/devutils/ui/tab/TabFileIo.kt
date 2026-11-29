package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.dnd.FileLoadConfirmer
import com.sk.devutils.ui.dnd.FileLoadMode
import com.sk.devutils.ui.editor.EditorCharsets
import com.sk.devutils.ui.editor.ReencodeOutcome
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.util.spi.TextPosition
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

sealed interface FileLoadResult {
    data class Text(val path: Path, val text: String, val charset: Charset) : FileLoadResult
    data class Binary(val path: Path, val input: BinaryInput) : FileLoadResult
    data class Declined(val path: Path) : FileLoadResult
    data class Failed(val path: Path, val notice: ErrorNotice, val logLine: String) : FileLoadResult
}

sealed interface FileSaveResult {
    data class Saved(val path: Path, val byteCount: Int) : FileSaveResult
    data class Failed(val path: Path, val notice: ErrorNotice, val logLine: String) : FileSaveResult
}

object TabFileIo {
    private val UTF_8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun load(
        utilityId: String,
        path: Path,
        mode: FileLoadMode,
        charset: Charset,
        thresholdBytes: Long,
        confirmer: FileLoadConfirmer
    ): FileLoadResult {
        val name = nameOf(path)
        return try {
            val size = Files.size(path)
            if (size > thresholdBytes && !confirmer.confirmLargeFile(name, size, thresholdBytes)) {
                FileLoadResult.Declined(path)
            } else {
                val bytes = Files.readAllBytes(path)
                when (mode) {
                    FileLoadMode.TEXT -> FileLoadResult.Text(path, decodeStrict(bytes, charset), charset)
                    FileLoadMode.BINARY -> FileLoadResult.Binary(path, BinaryInput(name, bytes))
                }
            }
        } catch (failure: IOException) {
            readFailure(utilityId, path, failure)
        } catch (failure: RuntimeException) {
            readFailure(utilityId, path, failure)
        } catch (failure: OutOfMemoryError) {
            readFailure(utilityId, path, failure)
        }
    }

    fun save(utilityId: String, path: Path, text: String, charset: Charset): FileSaveResult {
        val encoded = EditorCharsets.reencode(text, charset)
        if (encoded is ReencodeOutcome.Unrepresentable) {
            val notice = unrepresentableNotice(encoded)
            val logLine = "utility=$utilityId error=unrepresentable kind=${FailureKind.RESOURCE} " +
                "line=${encoded.character.line} column=${encoded.character.column}"
            return FileSaveResult.Failed(path, notice, logLine)
        }
        val bytes = (encoded as ReencodeOutcome.Encoded).bytes
        return try {
            Files.write(path, bytes)
            FileSaveResult.Saved(path, bytes.size)
        } catch (failure: IOException) {
            writeFailure(utilityId, path, failure)
        } catch (failure: RuntimeException) {
            writeFailure(utilityId, path, failure)
        }
    }

    fun saveBytes(utilityId: String, path: Path, bytes: ByteArray): FileSaveResult =
        try {
            Files.write(path, bytes)
            FileSaveResult.Saved(path, bytes.size)
        } catch (failure: IOException) {
            writeFailure(utilityId, path, failure)
        } catch (failure: RuntimeException) {
            writeFailure(utilityId, path, failure)
        }

    fun decodeStrict(bytes: ByteArray, charset: Charset): String {
        val offset = if (charset == Charsets.UTF_8 && startsWithUtf8Bom(bytes)) UTF_8_BOM.size else 0
        return charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()
    }

    fun readFailure(utilityId: String, path: Path, error: Throwable): FileLoadResult.Failed {
        val notice = fileNotice("error.file.read", nameOf(path), RemediationCatalog.noticeFor(utilityId, error, null))
        return FileLoadResult.Failed(path, notice, RemediationCatalog.failureLogLine(utilityId, error, null))
    }

    fun writeFailure(utilityId: String, path: Path, error: Throwable): FileSaveResult.Failed {
        val notice = fileNotice("error.file.write", nameOf(path), RemediationCatalog.noticeFor(utilityId, error, null))
        return FileSaveResult.Failed(path, notice, RemediationCatalog.failureLogLine(utilityId, error, null))
    }

    fun nameOf(path: Path): String = path.fileName?.toString() ?: path.toString()

    private fun fileNotice(prefix: String, name: String, cause: ErrorNotice): ErrorNotice =
        ErrorNotice(
            Messages.text("$prefix.message", name, cause.message),
            Messages.text("$prefix.remediation", name, cause.remediation),
            cause.position,
            cause.kind
        )

    private fun unrepresentableNotice(outcome: ReencodeOutcome.Unrepresentable): ErrorNotice {
        val character = outcome.character
        val described = if (character.display.isEmpty()) {
            character.unicodeName
        } else {
            "\"" + character.display + "\" (" + character.unicodeName + ")"
        }
        val message = Messages.text(
            "error.resource.unrepresentable.message",
            described,
            character.line.toString(),
            character.column.toString(),
            outcome.target.name()
        )
        val remediation = outcome.suggestion
            ?.let { Messages.text("error.resource.unrepresentable.remediation", it.name()) }
            ?: Messages.text("editor.charset.noCompatible")
        return ErrorNotice(message, remediation, TextPosition(character.line, character.column), FailureKind.RESOURCE)
    }

    private fun startsWithUtf8Bom(bytes: ByteArray): Boolean =
        bytes.size >= UTF_8_BOM.size && UTF_8_BOM.indices.all { bytes[it] == UTF_8_BOM[it] }
}
