package com.sk.devutils.ui.dnd

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

class DropLoader(
    private val settings: DropSettings,
    private val confirmer: FileLoadConfirmer
) {
    fun load(item: DroppedItem, charset: Charset): DropOutcome = when (item) {
        is DroppedItem.Text -> loadText(item.text)
        is DroppedItem.Files -> loadFiles(item.paths, charset)
        is DroppedItem.Unsupported -> DropNotices.unsupported(settings.utilityId, item.name)
        is DroppedItem.Unreadable -> DropNotices.unreadable(settings.utilityId, item.name, item.error)
    }

    private fun loadText(text: String): DropOutcome =
        if (settings.acceptsText) {
            DropOutcome.TextLoaded(text, null)
        } else {
            DropNotices.unsupported(settings.utilityId, DropNotices.textLabel())
        }

    private fun loadFiles(paths: List<Path>, charset: Charset): DropOutcome {
        val first = paths.firstOrNull() ?: return DropNotices.unsupported(settings.utilityId, null)
        val report = if (paths.size > 1) DropNotices.firstFileOnly(nameOf(first), paths.size - 1) else null
        return loadFile(first, charset, report)
    }

    private fun loadFile(path: Path, charset: Charset, report: String?): DropOutcome {
        val name = nameOf(path)
        val mode = settings.fileMode
        if (mode == null || Files.isDirectory(path) || !settings.acceptsFileName(name)) {
            return DropNotices.unsupported(settings.utilityId, name)
        }
        return try {
            val size = Files.size(path)
            val threshold = settings.largeFileThresholdBytes
            if (size > threshold && !confirmer.confirmLargeFile(name, size, threshold)) {
                DropOutcome.Declined(name)
            } else {
                read(path, name, mode, charset, report)
            }
        } catch (error: Exception) {
            DropNotices.unreadable(settings.utilityId, name, error)
        } catch (error: OutOfMemoryError) {
            DropNotices.unreadable(settings.utilityId, name, error)
        }
    }

    private fun read(path: Path, name: String, mode: FileLoadMode, charset: Charset, report: String?): DropOutcome {
        val bytes = Files.readAllBytes(path)
        return when (mode) {
            FileLoadMode.TEXT -> DropOutcome.TextLoaded(decode(bytes, charset), report)
            FileLoadMode.BINARY -> DropOutcome.BinaryLoaded(bytes, name, report)
        }
    }

    private fun decode(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun nameOf(path: Path): String = path.fileName?.toString() ?: path.toString()
}
