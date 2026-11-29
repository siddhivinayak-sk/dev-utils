package com.sk.devutils.ui.settings

import com.sk.devutils.i18n.Messages

data class SyntaxSchemeEntry(val id: String, val fallbackLabel: String, val dark: Boolean?, val resourcePath: String?) {
    val displayName: String
        get() = Messages.textOrNull(LABEL_KEY_PREFIX + id) ?: fallbackLabel

    val followsTheme: Boolean
        get() = resourcePath == null

    private companion object {
        const val LABEL_KEY_PREFIX = "settings.syntax."
    }
}

object SyntaxSchemes {
    const val MATCH_THEME_ID: String = "match-theme"
    const val LIGHT_DEFAULT_ID: String = "idea"
    const val DARK_DEFAULT_ID: String = "dark"
    private const val RESOURCE_ROOT = "/org/fife/ui/rsyntaxtextarea/themes/"
    private const val RESOURCE_SUFFIX = ".xml"

    val entries: List<SyntaxSchemeEntry> = listOf(
        SyntaxSchemeEntry(MATCH_THEME_ID, "Match Theme", null, null),
        bundled("default", "Default", false),
        bundled("default-alt", "Default Alternate", false),
        bundled("eclipse", "Eclipse", false),
        bundled(LIGHT_DEFAULT_ID, "IntelliJ IDEA", false),
        bundled("vs", "Visual Studio", false),
        bundled(DARK_DEFAULT_ID, "Dark", true),
        bundled("druid", "Druid", true),
        bundled("monokai", "Monokai", true)
    )

    val lightSchemes: List<SyntaxSchemeEntry>
        get() = entries.filter { it.dark == false }

    val darkSchemes: List<SyntaxSchemeEntry>
        get() = entries.filter { it.dark == true }

    fun find(id: String): SyntaxSchemeEntry? = entries.firstOrNull { it.id == id }

    fun isKnown(id: String): Boolean = find(id) != null

    fun resolve(id: String, darkTheme: Boolean): SyntaxSchemeEntry {
        val selected = find(id)
        if (selected != null && !selected.followsTheme) return selected
        val fallbackId = if (darkTheme) DARK_DEFAULT_ID else LIGHT_DEFAULT_ID
        return entries.first { it.id == fallbackId }
    }

    private fun bundled(id: String, label: String, dark: Boolean): SyntaxSchemeEntry =
        SyntaxSchemeEntry(id, label, dark, RESOURCE_ROOT + id + RESOURCE_SUFFIX)
}
