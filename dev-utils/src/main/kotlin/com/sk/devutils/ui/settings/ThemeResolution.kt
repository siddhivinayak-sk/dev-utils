package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages

data class ThemeEntry(
    val choice: ThemeChoice,
    val fallbackLabel: String,
    val dark: Boolean?,
    val lafClassName: String?
) {
    val displayName: String
        get() = Messages.textOrNull(LABEL_KEY_PREFIX + choice.key) ?: fallbackLabel

    private companion object {
        const val LABEL_KEY_PREFIX = "settings.theme."
    }
}

data class ResolvedTheme(val choice: ThemeChoice, val lafClassName: String, val dark: Boolean)

object ThemeResolver {

    fun resolve(choice: ThemeChoice, entries: List<ThemeEntry>, systemDark: Boolean): ResolvedTheme {
        val light = concrete(entries, ThemeChoice.Light)
        val dark = concrete(entries, ThemeChoice.Dark)
        return when (choice) {
            ThemeChoice.Light -> resolved(choice, light)
            ThemeChoice.Dark -> resolved(choice, dark)
            ThemeChoice.FollowSystem -> resolved(choice, if (systemDark) dark else light)
            is ThemeChoice.IntelliJTheme -> {
                val entry = entries.firstOrNull { it.choice == choice && it.lafClassName != null }
                if (entry == null) resolved(ThemeChoice.Light, light) else resolved(choice, entry)
            }
        }
    }

    private fun concrete(entries: List<ThemeEntry>, choice: ThemeChoice): ThemeEntry {
        val entry = entries.firstOrNull { it.choice == choice && it.lafClassName != null }
        return requireNotNull(entry) { "Theme catalog has no look and feel for ${choice.key}" }
    }

    private fun resolved(choice: ThemeChoice, entry: ThemeEntry): ResolvedTheme =
        ResolvedTheme(choice, requireNotNull(entry.lafClassName), entry.dark ?: false)
}
