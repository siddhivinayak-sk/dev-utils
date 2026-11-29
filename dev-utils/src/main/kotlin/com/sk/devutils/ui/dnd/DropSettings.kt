package com.sk.devutils.ui.dnd

import com.sk.devutils.app.UtilityLimits
import com.sk.devutils.util.spi.InputKind
import java.util.Locale

enum class FileLoadMode { TEXT, BINARY }

data class DropSettings(
    val utilityId: String,
    val inputKind: InputKind,
    val largeFileThresholdBytes: Long = UtilityLimits.DEFAULT_MAX_INPUT_BYTES,
    val acceptedExtensions: Set<String> = emptySet()
) {
    private val normalizedExtensions: Set<String> = acceptedExtensions.map(::normalizeExtension).toSet()

    init {
        require(utilityId.isNotBlank()) { "utilityId must not be blank" }
        require(largeFileThresholdBytes > 0) { "largeFileThresholdBytes must be positive" }
    }

    val acceptsText: Boolean
        get() = inputKind != InputKind.IMAGE && inputKind != InputKind.NONE

    val fileMode: FileLoadMode?
        get() = when (inputKind) {
            InputKind.TEXT, InputKind.DUAL_TEXT -> FileLoadMode.TEXT
            InputKind.BINARY, InputKind.TEXT_OR_FILE, InputKind.IMAGE -> FileLoadMode.BINARY
            InputKind.NONE -> null
        }

    fun acceptsFileName(fileName: String): Boolean {
        if (normalizedExtensions.isEmpty()) return true
        val extension = fileName.substringAfterLast('.', "")
        return extension.isNotEmpty() && normalizeExtension(extension) in normalizedExtensions
    }

    companion object {
        fun forLimits(utilityId: String, inputKind: InputKind, limits: UtilityLimits): DropSettings =
            DropSettings(utilityId, inputKind, limits.maxInputBytes)

        private fun normalizeExtension(extension: String): String =
            extension.trim().removePrefix(".").lowercase(Locale.ROOT)
    }
}
