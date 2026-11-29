package com.sk.devutils.ui.settings

import java.util.Locale

sealed interface SettingsChange {
    data class Theme(val choice: ThemeChoice) : SettingsChange
    data class UiFontFamily(val family: String) : SettingsChange
    data class UiFontSize(val size: Int) : SettingsChange
    data class EditorFontFamily(val family: String) : SettingsChange
    data class EditorFontSize(val size: Int) : SettingsChange
    data class AccentColor(val text: String) : SettingsChange
    data class LightSyntaxScheme(val id: String) : SettingsChange
    data class DarkSyntaxScheme(val id: String) : SettingsChange
    data class Ligatures(val enabled: Boolean) : SettingsChange
    data class DensityCompactness(val compactness: Compactness) : SettingsChange
    data class Zoom(val percent: Int) : SettingsChange
}

sealed interface SettingsFormResult {
    data class Accepted(val settings: AppearanceSettings) : SettingsFormResult
    data class Rejected(val messageKey: String) : SettingsFormResult
}

object SettingsForm {
    const val INVALID_THEME: String = "settings.invalid.theme"
    const val INVALID_FONT_FAMILY: String = "settings.invalid.fontFamily"
    const val INVALID_FONT_SIZE: String = "settings.invalid.fontSize"
    const val INVALID_ACCENT: String = "settings.invalid.accent"
    const val INVALID_SCHEME: String = "settings.invalid.scheme"
    const val INVALID_ZOOM: String = "settings.invalid.zoom"
    private val HEX_PATTERN = Regex("^#?[0-9A-Fa-f]{6}$")

    fun apply(
        current: AppearanceSettings,
        change: SettingsChange,
        themes: List<ThemeChoice> = ThemeCatalog.choices
    ): SettingsFormResult = when (change) {
        is SettingsChange.Theme ->
            if (change.choice in themes) accept(current.copy(theme = change.choice)) else reject(INVALID_THEME)
        is SettingsChange.UiFontFamily ->
            family(change.family, allowBlank = true)?.let { accept(current.copy(uiFontFamily = it)) }
                ?: reject(INVALID_FONT_FAMILY)
        is SettingsChange.UiFontSize ->
            size(change.size)?.let { accept(current.copy(uiFontSize = it)) } ?: reject(INVALID_FONT_SIZE)
        is SettingsChange.EditorFontFamily ->
            family(change.family, allowBlank = false)?.let { accept(current.copy(editorFontFamily = it)) }
                ?: reject(INVALID_FONT_FAMILY)
        is SettingsChange.EditorFontSize ->
            size(change.size)?.let { accept(current.copy(editorFontSize = it)) } ?: reject(INVALID_FONT_SIZE)
        is SettingsChange.AccentColor ->
            normalizeAccent(change.text)?.let { accept(current.copy(accentColor = it)) } ?: reject(INVALID_ACCENT)
        is SettingsChange.LightSyntaxScheme ->
            scheme(change.id)?.let { accept(current.copy(syntaxScheme = it)) } ?: reject(INVALID_SCHEME)
        is SettingsChange.DarkSyntaxScheme ->
            scheme(change.id)?.let { accept(current.copy(darkSyntaxScheme = it)) } ?: reject(INVALID_SCHEME)
        is SettingsChange.Ligatures -> accept(current.copy(ligatures = change.enabled))
        is SettingsChange.DensityCompactness ->
            accept(current.copy(density = Density(change.compactness, current.density.zoomPercent)))
        is SettingsChange.Zoom ->
            if (change.percent in Density.ZOOM_STEPS) {
                accept(current.copy(density = Density(current.density.compactness, change.percent)))
            } else {
                reject(INVALID_ZOOM)
            }
    }

    fun normalizeAccent(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return AppearanceSettings.THEME_ACCENT
        if (!HEX_PATTERN.matches(trimmed)) return null
        return "#" + trimmed.removePrefix("#").uppercase(Locale.ROOT)
    }

    fun accentHex(rgb: Int): String = "#%06X".format(Locale.ROOT, rgb and RGB_MASK)

    private const val RGB_MASK = 0xFFFFFF

    private fun family(raw: String, allowBlank: Boolean): String? {
        val trimmed = raw.trim()
        if (trimmed.length > AppearanceCodec.MAX_FAMILY_LENGTH) return null
        if (trimmed.isEmpty() && !allowBlank) return null
        return trimmed
    }

    private fun size(value: Int): Int? = value.takeIf { it in AppearanceSettings.FONT_SIZE_RANGE }

    private fun scheme(id: String): String? = id.trim().takeIf { SyntaxSchemes.isKnown(it) }

    private fun accept(settings: AppearanceSettings): SettingsFormResult = SettingsFormResult.Accepted(settings)

    private fun reject(key: String): SettingsFormResult = SettingsFormResult.Rejected(key)
}
