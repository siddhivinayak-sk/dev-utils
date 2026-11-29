package com.sk.devutils.app

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.ui.dnd.DropNotices
import com.sk.devutils.ui.shell.TabRestore
import java.nio.file.Path

object StartupNotices {

    fun of(restore: TabRestore, readOnlyDatabase: Path? = null): List<String> {
        val notices = ArrayList<String>()
        if (restore.outcome == RestoreOutcome.FALLBACK) notices.add(Messages.text("startup.notice.fallback"))
        if (readOnlyDatabase != null) {
            notices.add(Messages.text("startup.notice.readOnly", readOnlyDatabase.toAbsolutePath().toString()))
        }
        restore.truncatedTabs.forEach { tab ->
            val size = DropNotices.formatSize(tab.restoredTruncatedBytes ?: 0L)
            notices.add(Messages.text("startup.notice.truncated", tab.title, size))
        }
        restore.replacedUtilities.distinct().forEach { replaced ->
            notices.add(Messages.text("startup.notice.replaced", replaced.hiddenName, replaced.replacementName))
        }
        val skipped = restore.skippedUtilityIds.distinct()
        if (skipped.isNotEmpty()) notices.add(Messages.text("startup.notice.skipped", skipped.joinToString(", ")))
        val secretTabs = restore.secretTabs
        if (secretTabs.isNotEmpty()) {
            notices.add(Messages.text("startup.notice.secrets", secretTabs.joinToString(", ") { it.title }))
        }
        return notices
    }

    fun logLine(restore: TabRestore): String =
        "component=bootstrap stage=restore outcome=${restore.outcome} tabs=${restore.tabs.size} " +
            "active=${restore.activeIndex} truncated=${restore.truncatedTabs.size} " +
            "skipped=${restore.skippedUtilityIds.size} replaced=${restore.replacedUtilities.size} " +
            "secrets=${restore.secretTabs.size}"
}
