package com.sk.devutils.ui.settings

import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.intellijthemes.FlatAllIJThemes

object ThemeCatalog {

    val entries: List<ThemeEntry> by lazy { builtInEntries() + intelliJEntries() }

    val choices: List<ThemeChoice>
        get() = entries.map { it.choice }

    val syntaxSchemes: List<SyntaxSchemeEntry>
        get() = SyntaxSchemes.entries

    fun entryFor(choice: ThemeChoice): ThemeEntry? = entries.firstOrNull { it.choice == choice }

    fun contains(choice: ThemeChoice): Boolean = entryFor(choice) != null

    fun resolve(choice: ThemeChoice, systemDark: Boolean): ResolvedTheme =
        ThemeResolver.resolve(choice, entries, systemDark)

    fun intelliJIdFor(lafClassName: String): String =
        lafClassName.substringAfterLast('.').substringAfterLast('$')

    private fun builtInEntries(): List<ThemeEntry> = listOf(
        ThemeEntry(ThemeChoice.Light, "Light", false, FlatLightLaf::class.java.name),
        ThemeEntry(ThemeChoice.Dark, "Dark", true, FlatDarkLaf::class.java.name),
        ThemeEntry(ThemeChoice.FollowSystem, "Follow System", null, null)
    )

    private fun intelliJEntries(): List<ThemeEntry> =
        FlatAllIJThemes.INFOS
            .map { info ->
                ThemeEntry(
                    ThemeChoice.IntelliJTheme(intelliJIdFor(info.className)),
                    info.name,
                    info.isDark,
                    info.className
                )
            }
            .distinctBy { it.choice }
}
