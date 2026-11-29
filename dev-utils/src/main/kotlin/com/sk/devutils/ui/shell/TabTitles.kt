package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.util.spi.Utility

object TabTitles {

    private val COPY_SUFFIX = Regex("""^(.*\S)\s+\((\d+)\)$""")

    fun nextCopyTitle(title: String, existingTitles: Collection<String>): String {
        val trimmed = title.trim()
        val base = COPY_SUFFIX.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
        val taken = existingTitles.toHashSet()
        var number = FIRST_COPY
        while (true) {
            val candidate = withSuffix(base, " ($number)")
            if (candidate !in taken) return candidate
            number += 1
        }
    }

    fun presetTitle(utilityName: String, presetKey: String): String {
        val title = Messages.text(PRESET_TITLE_KEY, utilityName.trim(), presetKey.trim()).trim()
        val length = title.codePointCount(0, title.length)
        if (length <= SessionPolicy.MAX_TITLE_LENGTH) return title
        return title.substring(0, title.offsetByCodePoints(0, SessionPolicy.MAX_TITLE_LENGTH)).trimEnd()
    }

    fun isAutomatic(title: String, utility: Utility): Boolean {
        val trimmed = title.trim()
        val base = COPY_SUFFIX.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
        val prefix = Messages.text(PRESET_TITLE_KEY, utility.descriptor.displayName.trim(), "")
        return base == TabManager.defaultTitle(utility) || trimmed.startsWith(prefix)
    }

    private fun withSuffix(base: String, suffix: String): String {
        val room = SessionPolicy.MAX_TITLE_LENGTH - suffix.length
        val length = base.codePointCount(0, base.length)
        val clipped = if (length <= room) base else base.substring(0, base.offsetByCodePoints(0, room)).trimEnd()
        return clipped + suffix
    }

    private const val FIRST_COPY = 2
    private const val PRESET_TITLE_KEY = "preset.tab.title"
}
