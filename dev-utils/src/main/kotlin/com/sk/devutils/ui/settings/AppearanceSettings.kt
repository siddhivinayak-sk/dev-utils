package com.sk.devutils.ui.settings

sealed interface ThemeChoice {
    val key: String

    data object Light : ThemeChoice {
        override val key: String = "light"
    }

    data object Dark : ThemeChoice {
        override val key: String = "dark"
    }

    data object FollowSystem : ThemeChoice {
        override val key: String = "follow-system"
    }

    data class IntelliJTheme(val id: String) : ThemeChoice {
        init {
            require(id.isNotBlank()) { "IntelliJ theme id must not be blank" }
        }

        override val key: String
            get() = INTELLIJ_PREFIX + id
    }

    companion object {
        const val INTELLIJ_PREFIX: String = "intellij:"

        fun fromKey(key: String?): ThemeChoice? {
            val trimmed = key?.trim() ?: return null
            return when {
                trimmed == Light.key -> Light
                trimmed == Dark.key -> Dark
                trimmed == FollowSystem.key -> FollowSystem
                trimmed.startsWith(INTELLIJ_PREFIX) ->
                    trimmed.removePrefix(INTELLIJ_PREFIX).takeIf { it.isNotBlank() }?.let { IntelliJTheme(it) }
                else -> null
            }
        }
    }
}

enum class Compactness { COMPACT, STANDARD, SPACIOUS }

data class Density(val compactness: Compactness, val zoomPercent: Int) {
    init {
        require(zoomPercent in ZOOM_STEPS) { "Zoom $zoomPercent% is not one of $ZOOM_STEPS" }
    }

    val zoomFactor: Float
        get() = zoomPercent / PERCENT

    companion object {
        const val DEFAULT_ZOOM_PERCENT: Int = 100
        val ZOOM_STEPS: List<Int> = listOf(80, 90, 100, 110, 125, 150, 175, 200)
        val DEFAULT: Density = Density(Compactness.STANDARD, DEFAULT_ZOOM_PERCENT)
        private const val PERCENT = 100f
    }
}

data class AppearanceSettings(
    val theme: ThemeChoice,
    val uiFontFamily: String,
    val uiFontSize: Int,
    val editorFontFamily: String,
    val editorFontSize: Int,
    val accentColor: String,
    val syntaxScheme: String,
    val ligatures: Boolean,
    val density: Density,
    val darkSyntaxScheme: String = SyntaxSchemes.MATCH_THEME_ID
) {
    init {
        require(uiFontSize in FONT_SIZE_RANGE) { "UI font size $uiFontSize is outside $FONT_SIZE_RANGE" }
        require(editorFontSize in FONT_SIZE_RANGE) { "Editor font size $editorFontSize is outside $FONT_SIZE_RANGE" }
        require(isValidAccent(accentColor)) { "Accent color must be blank or #RRGGBB" }
        require(syntaxScheme.isNotBlank()) { "Syntax scheme must not be blank" }
        require(darkSyntaxScheme.isNotBlank()) { "Dark syntax scheme must not be blank" }
    }

    val lightSyntaxScheme: String
        get() = syntaxScheme

    fun syntaxSchemeFor(darkTheme: Boolean): String = if (darkTheme) darkSyntaxScheme else syntaxScheme

    val usesThemeAccent: Boolean
        get() = accentColor.isBlank()

    val usesDefaultUiFamily: Boolean
        get() = uiFontFamily.isBlank()

    companion object {
        const val MIN_FONT_SIZE: Int = 8
        const val MAX_FONT_SIZE: Int = 48
        const val DEFAULT_UI_FONT_SIZE: Int = 13
        const val DEFAULT_EDITOR_FONT_SIZE: Int = 13
        const val DEFAULT_EDITOR_FONT_FAMILY: String = "Monospaced"
        const val THEME_ACCENT: String = ""
        val FONT_SIZE_RANGE: IntRange = MIN_FONT_SIZE..MAX_FONT_SIZE
        private val ACCENT_PATTERN = Regex("^#[0-9A-Fa-f]{6}$")

        val DEFAULT: AppearanceSettings = AppearanceSettings(
            theme = ThemeChoice.FollowSystem,
            uiFontFamily = "",
            uiFontSize = DEFAULT_UI_FONT_SIZE,
            editorFontFamily = DEFAULT_EDITOR_FONT_FAMILY,
            editorFontSize = DEFAULT_EDITOR_FONT_SIZE,
            accentColor = THEME_ACCENT,
            syntaxScheme = SyntaxSchemes.MATCH_THEME_ID,
            ligatures = false,
            density = Density.DEFAULT,
            darkSyntaxScheme = SyntaxSchemes.MATCH_THEME_ID
        )

        fun isValidAccent(value: String): Boolean = value.isEmpty() || ACCENT_PATTERN.matches(value)
    }
}
