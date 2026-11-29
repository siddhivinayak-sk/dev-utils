package com.sk.devutils.ui.settings

data class AppliedAppearance(val settings: AppearanceSettings, val theme: ResolvedTheme) {
    val syntaxScheme: SyntaxSchemeEntry
        get() = SyntaxSchemes.resolve(settings.syntaxSchemeFor(theme.dark), theme.dark)

    val extraDefaults: Map<String, String>
        get() = LafExtraDefaults.forSettings(settings)
}

data class AppearancePlan(
    val resetLookAndFeel: Boolean,
    val changeZoom: Boolean,
    val notifyEditors: Boolean,
    val watchSystemTheme: Boolean
) {
    val refreshWindows: Boolean
        get() = resetLookAndFeel || changeZoom

    val changesAnything: Boolean
        get() = refreshWindows || notifyEditors

    companion object {

        fun between(previous: AppliedAppearance?, next: AppliedAppearance): AppearancePlan {
            val watch = next.settings.theme == ThemeChoice.FollowSystem
            if (previous == null) return AppearancePlan(true, true, true, watch)
            val before = previous.settings
            val after = next.settings
            val reset = previous.theme.lafClassName != next.theme.lafClassName ||
                previous.extraDefaults != next.extraDefaults ||
                before.uiFontFamily != after.uiFontFamily
            val zoom = before.density.zoomPercent != after.density.zoomPercent
            val editors = reset || zoom ||
                previous.theme.dark != next.theme.dark ||
                before.editorFontFamily != after.editorFontFamily ||
                before.editorFontSize != after.editorFontSize ||
                before.ligatures != after.ligatures ||
                previous.syntaxScheme != next.syntaxScheme
            return AppearancePlan(reset, zoom, editors, watch)
        }
    }
}

object LafExtraDefaults {
    const val ACCENT_KEY: String = "@accentColor"
    const val DEFAULT_FONT_KEY: String = "defaultFont"

    private val compactDefaults: Map<String, String> = linkedMapOf(
        "Button.margin" to "1,10,1,10",
        "TextField.margin" to "1,4,1,4",
        "ComboBox.padding" to "1,4,1,4",
        "MenuItem.margin" to "1,6,1,6",
        "Table.rowHeight" to "18",
        "Tree.rowHeight" to "18",
        "TabbedPane.tabHeight" to "26"
    )

    private val spaciousDefaults: Map<String, String> = linkedMapOf(
        "Button.margin" to "4,16,4,16",
        "TextField.margin" to "4,8,4,8",
        "ComboBox.padding" to "4,8,4,8",
        "MenuItem.margin" to "4,8,4,8",
        "Table.rowHeight" to "26",
        "Tree.rowHeight" to "24",
        "TabbedPane.tabHeight" to "38"
    )

    fun forSettings(settings: AppearanceSettings): Map<String, String> {
        val defaults = LinkedHashMap<String, String>()
        defaults.putAll(forCompactness(settings.density.compactness))
        if (!settings.usesThemeAccent) defaults[ACCENT_KEY] = settings.accentColor
        defaults[DEFAULT_FONT_KEY] = settings.uiFontSize.toString()
        return defaults
    }

    fun forCompactness(compactness: Compactness): Map<String, String> = when (compactness) {
        Compactness.COMPACT -> compactDefaults
        Compactness.STANDARD -> emptyMap()
        Compactness.SPACIOUS -> spaciousDefaults
    }
}
