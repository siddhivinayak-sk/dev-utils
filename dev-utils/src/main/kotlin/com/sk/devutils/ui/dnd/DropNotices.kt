package com.sk.devutils.ui.dnd

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.error.ErrorNotice
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.ui.error.RemediationCatalog

object DropNotices {
    private const val UNSUPPORTED_ERROR = "unsupported-drop"
    private const val BYTES_PER_UNIT = 1024.0
    private val SIZE_UNITS = listOf("KB", "MB", "GB", "TB")

    fun textLabel(): String = Messages.text("drop.item.text")

    fun unknownLabel(): String = Messages.text("drop.item.unknown")

    fun unsupported(utilityId: String, itemName: String?): DropOutcome.Failed {
        val name = itemName ?: unknownLabel()
        val notice = ErrorNotice(
            Messages.text("error.drop.unsupported.message", name),
            Messages.text("error.drop.unsupported.remediation", name),
            null,
            FailureKind.VALIDATION
        )
        return DropOutcome.Failed(notice, "utility=$utilityId error=$UNSUPPORTED_ERROR kind=${FailureKind.VALIDATION}")
    }

    fun unreadable(utilityId: String, itemName: String?, error: Throwable): DropOutcome.Failed {
        val name = itemName ?: unknownLabel()
        val cause = RemediationCatalog.noticeFor(utilityId, error, null)
        val notice = ErrorNotice(
            Messages.text("error.drop.unreadable.message", name, cause.message),
            Messages.text("error.drop.unreadable.remediation", name, cause.remediation),
            cause.position,
            cause.kind
        )
        return DropOutcome.Failed(notice, RemediationCatalog.failureLogLine(utilityId, error, cause.position))
    }

    fun firstFileOnly(fileName: String, ignoredCount: Int): String =
        Messages.text("drop.report.first.only", fileName, ignoredCount)

    fun largeFilePrompt(fileName: String, sizeBytes: Long, thresholdBytes: Long): String =
        Messages.text("drop.confirm.message", fileName, formatSize(sizeBytes), formatSize(thresholdBytes))

    fun formatSize(bytes: Long): String {
        if (bytes < BYTES_PER_UNIT) return "$bytes B"
        var value = bytes / BYTES_PER_UNIT
        var unitIndex = 0
        while (value >= BYTES_PER_UNIT && unitIndex < SIZE_UNITS.lastIndex) {
            value /= BYTES_PER_UNIT
            unitIndex++
        }
        return String.format(Messages.activeLocale, "%.1f %s", value, SIZE_UNITS[unitIndex])
    }
}
