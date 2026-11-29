package com.sk.devutils.ui.settings

import com.sk.devutils.persist.PersistedAppearance

object AppearanceCodec {
    const val KEY_THEME: String = "theme"
    const val KEY_UI_FONT_FAMILY: String = "ui.font.family"
    const val KEY_UI_FONT_SIZE: String = "ui.font.size"
    const val KEY_EDITOR_FONT_FAMILY: String = "editor.font.family"
    const val KEY_EDITOR_FONT_SIZE: String = "editor.font.size"
    const val KEY_ACCENT_COLOR: String = "accent.color"
    const val KEY_SYNTAX_SCHEME: String = "syntax.scheme"
    const val KEY_DARK_SYNTAX_SCHEME: String = "syntax.scheme.dark"
    const val KEY_LIGATURES: String = "editor.ligatures"
    const val KEY_COMPACTNESS: String = "density.compactness"
    const val KEY_ZOOM_PERCENT: String = "density.zoom"
    const val MAX_FAMILY_LENGTH: Int = 128

    fun decode(persisted: PersistedAppearance): AppearanceSettings {
        val defaults = AppearanceSettings.DEFAULT
        val lightScheme = syntaxScheme(persisted.value(KEY_SYNTAX_SCHEME), defaults.syntaxScheme)
        val storedDark = persisted.value(KEY_DARK_SYNTAX_SCHEME)
        val darkScheme = if (storedDark == null) lightScheme else syntaxScheme(storedDark, defaults.darkSyntaxScheme)
        return AppearanceSettings(
            theme = ThemeChoice.fromKey(persisted.value(KEY_THEME)) ?: defaults.theme,
            uiFontFamily = family(persisted.value(KEY_UI_FONT_FAMILY), defaults.uiFontFamily, allowBlank = true),
            uiFontSize = fontSize(persisted.value(KEY_UI_FONT_SIZE), defaults.uiFontSize),
            editorFontFamily = family(
                persisted.value(KEY_EDITOR_FONT_FAMILY),
                defaults.editorFontFamily,
                allowBlank = false
            ),
            editorFontSize = fontSize(persisted.value(KEY_EDITOR_FONT_SIZE), defaults.editorFontSize),
            accentColor = accent(persisted.value(KEY_ACCENT_COLOR), defaults.accentColor),
            syntaxScheme = lightScheme,
            ligatures = persisted.value(KEY_LIGATURES)?.trim()?.toBooleanStrictOrNull() ?: defaults.ligatures,
            density = Density(
                compactness(persisted.value(KEY_COMPACTNESS), defaults.density.compactness),
                zoom(persisted.value(KEY_ZOOM_PERCENT), defaults.density.zoomPercent)
            ),
            darkSyntaxScheme = darkScheme
        )
    }

    fun encode(settings: AppearanceSettings): PersistedAppearance =
        PersistedAppearance(
            linkedMapOf(
                KEY_THEME to settings.theme.key,
                KEY_UI_FONT_FAMILY to settings.uiFontFamily,
                KEY_UI_FONT_SIZE to settings.uiFontSize.toString(),
                KEY_EDITOR_FONT_FAMILY to settings.editorFontFamily,
                KEY_EDITOR_FONT_SIZE to settings.editorFontSize.toString(),
                KEY_ACCENT_COLOR to settings.accentColor,
                KEY_SYNTAX_SCHEME to settings.syntaxScheme,
                KEY_DARK_SYNTAX_SCHEME to settings.darkSyntaxScheme,
                KEY_LIGATURES to settings.ligatures.toString(),
                KEY_COMPACTNESS to settings.density.compactness.name,
                KEY_ZOOM_PERCENT to settings.density.zoomPercent.toString()
            )
        )

    private fun family(raw: String?, fallback: String, allowBlank: Boolean): String {
        val trimmed = raw?.trim() ?: return fallback
        if (trimmed.length > MAX_FAMILY_LENGTH) return fallback
        if (trimmed.isEmpty() && !allowBlank) return fallback
        return trimmed
    }

    private fun fontSize(raw: String?, fallback: Int): Int =
        raw?.trim()?.toIntOrNull()?.takeIf { it in AppearanceSettings.FONT_SIZE_RANGE } ?: fallback

    private fun accent(raw: String?, fallback: String): String {
        val trimmed = raw?.trim() ?: return fallback
        return if (AppearanceSettings.isValidAccent(trimmed)) trimmed else fallback
    }

    private fun syntaxScheme(raw: String?, fallback: String): String {
        val trimmed = raw?.trim() ?: return fallback
        return if (SyntaxSchemes.isKnown(trimmed)) trimmed else fallback
    }

    private fun compactness(raw: String?, fallback: Compactness): Compactness {
        val trimmed = raw?.trim() ?: return fallback
        return Compactness.entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: fallback
    }

    private fun zoom(raw: String?, fallback: Int): Int =
        raw?.trim()?.toIntOrNull()?.takeIf { it in Density.ZOOM_STEPS } ?: fallback
}
