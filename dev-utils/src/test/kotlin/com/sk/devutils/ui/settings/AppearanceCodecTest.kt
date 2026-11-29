package com.sk.devutils.ui.settings

import com.sk.devutils.persist.PersistedAppearance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class AppearanceCodecTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("settingsCases")
    fun encodedSettingsDecodeToEqualSettings(case: SettingsCase) {
        val encoded = AppearanceCodec.encode(case.settings)
        assertEquals(case.settings, AppearanceCodec.decode(encoded))
        assertEquals(case.settings.theme, ThemeChoice.fromKey(encoded.value(AppearanceCodec.KEY_THEME)))
    }

    @Test
    fun emptyPersistedAppearanceDecodesToDefaults() {
        assertEquals(AppearanceSettings.DEFAULT, AppearanceCodec.decode(PersistedAppearance.EMPTY))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidValueCases")
    fun invalidStoredValueFallsBackToDefault(case: InvalidCase) {
        val persisted = PersistedAppearance(mapOf(case.key to case.value))
        assertEquals(AppearanceSettings.DEFAULT, AppearanceCodec.decode(persisted))
    }

    @Test
    fun invalidValueKeepsTheOtherStoredValues() {
        val stored = sample()
        val persisted = AppearanceCodec.encode(stored)
            .with(AppearanceCodec.KEY_ZOOM_PERCENT, "95")
            .with(AppearanceCodec.KEY_ACCENT_COLOR, "orange")
        val expected = stored.copy(
            accentColor = AppearanceSettings.THEME_ACCENT,
            density = Density(stored.density.compactness, Density.DEFAULT_ZOOM_PERCENT)
        )
        assertEquals(expected, AppearanceCodec.decode(persisted))
    }

    @Test
    fun storedValuesAreTrimmedAndCompactnessIgnoresCase() {
        val persisted = PersistedAppearance(
            mapOf(
                AppearanceCodec.KEY_THEME to "  dark ",
                AppearanceCodec.KEY_UI_FONT_SIZE to " 15 ",
                AppearanceCodec.KEY_EDITOR_FONT_FAMILY to " JetBrains Mono ",
                AppearanceCodec.KEY_LIGATURES to " true",
                AppearanceCodec.KEY_COMPACTNESS to "compact",
                AppearanceCodec.KEY_ZOOM_PERCENT to "125 "
            )
        )
        val expected = AppearanceSettings.DEFAULT.copy(
            theme = ThemeChoice.Dark,
            uiFontSize = 15,
            editorFontFamily = "JetBrains Mono",
            ligatures = true,
            density = Density(Compactness.COMPACT, 125)
        )
        assertEquals(expected, AppearanceCodec.decode(persisted))
    }

    @Test
    fun legacySingleSchemeAppliesToBothLightAndDarkThemes() {
        val persisted = PersistedAppearance(mapOf(AppearanceCodec.KEY_SYNTAX_SCHEME to "monokai"))
        val decoded = AppearanceCodec.decode(persisted)
        assertEquals("monokai", decoded.syntaxSchemeFor(darkTheme = false))
        assertEquals("monokai", decoded.syntaxSchemeFor(darkTheme = true))
    }

    @Test
    fun storedDarkSchemeIsIndependentOfTheLightScheme() {
        val persisted = PersistedAppearance(
            mapOf(
                AppearanceCodec.KEY_SYNTAX_SCHEME to "vs",
                AppearanceCodec.KEY_DARK_SYNTAX_SCHEME to " monokai "
            )
        )
        val decoded = AppearanceCodec.decode(persisted)
        assertEquals("vs", decoded.lightSyntaxScheme)
        assertEquals("monokai", decoded.darkSyntaxScheme)
    }

    @Test
    fun themeKeysParseBackToTheirChoice() {
        val choices = listOf(
            ThemeChoice.Light,
            ThemeChoice.Dark,
            ThemeChoice.FollowSystem,
            ThemeChoice.IntelliJTheme("FlatNordIJTheme")
        )
        choices.forEach { assertEquals(it, ThemeChoice.fromKey(it.key)) }
        assertNull(ThemeChoice.fromKey(null))
        assertNull(ThemeChoice.fromKey("intellij:"))
        assertNull(ThemeChoice.fromKey("solarized"))
    }

    @Test
    fun settingsRejectOutOfRangeValues() {
        val defaults = AppearanceSettings.DEFAULT
        assertFailsWith<IllegalArgumentException> { defaults.copy(uiFontSize = AppearanceSettings.MAX_FONT_SIZE + 1) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(editorFontSize = AppearanceSettings.MIN_FONT_SIZE - 1) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(accentColor = "#12345") }
        assertFailsWith<IllegalArgumentException> { defaults.copy(syntaxScheme = " ") }
        assertFailsWith<IllegalArgumentException> { defaults.copy(darkSyntaxScheme = "") }
        assertFailsWith<IllegalArgumentException> { Density(Compactness.STANDARD, 95) }
        assertFailsWith<IllegalArgumentException> { ThemeChoice.IntelliJTheme(" ") }
    }

    data class SettingsCase(val label: String, val settings: AppearanceSettings) {
        override fun toString(): String = label
    }

    data class InvalidCase(val key: String, val value: String) {
        override fun toString(): String = "$key='$value'"
    }

    companion object {

        private fun sample(): AppearanceSettings = AppearanceSettings(
            theme = ThemeChoice.Dark,
            uiFontFamily = "Segoe UI",
            uiFontSize = 14,
            editorFontFamily = "JetBrains Mono",
            editorFontSize = 16,
            accentColor = "#FF8800",
            syntaxScheme = "monokai",
            ligatures = true,
            density = Density(Compactness.SPACIOUS, 150)
        )

        @JvmStatic
        fun settingsCases(): List<SettingsCase> = listOf(
            SettingsCase("defaults", AppearanceSettings.DEFAULT),
            SettingsCase("dark with custom fonts and accent", sample()),
            SettingsCase(
                "intellij theme at minimum sizes",
                sample().copy(
                    theme = ThemeChoice.IntelliJTheme("FlatOneDarkIJTheme"),
                    uiFontSize = AppearanceSettings.MIN_FONT_SIZE,
                    editorFontSize = AppearanceSettings.MIN_FONT_SIZE,
                    density = Density(Compactness.COMPACT, 80)
                )
            ),
            SettingsCase(
                "light at maximum sizes and zoom",
                sample().copy(
                    theme = ThemeChoice.Light,
                    uiFontFamily = "",
                    uiFontSize = AppearanceSettings.MAX_FONT_SIZE,
                    editorFontSize = AppearanceSettings.MAX_FONT_SIZE,
                    accentColor = "#00aa7f",
                    syntaxScheme = SyntaxSchemes.LIGHT_DEFAULT_ID,
                    ligatures = false,
                    density = Density(Compactness.STANDARD, 200)
                )
            ),
            SettingsCase(
                "follow system with match theme scheme",
                sample().copy(
                    theme = ThemeChoice.FollowSystem,
                    syntaxScheme = SyntaxSchemes.MATCH_THEME_ID,
                    darkSyntaxScheme = SyntaxSchemes.MATCH_THEME_ID
                )
            ),
            SettingsCase(
                "independent light and dark schemes",
                sample().copy(syntaxScheme = "eclipse", darkSyntaxScheme = "druid")
            )
        )

        @JvmStatic
        fun invalidValueCases(): List<InvalidCase> = listOf(
            InvalidCase(AppearanceCodec.KEY_THEME, "neon"),
            InvalidCase(AppearanceCodec.KEY_THEME, "intellij:  "),
            InvalidCase(AppearanceCodec.KEY_UI_FONT_SIZE, "7"),
            InvalidCase(AppearanceCodec.KEY_UI_FONT_SIZE, "49"),
            InvalidCase(AppearanceCodec.KEY_UI_FONT_SIZE, "twelve"),
            InvalidCase(AppearanceCodec.KEY_UI_FONT_FAMILY, "F".repeat(AppearanceCodec.MAX_FAMILY_LENGTH + 1)),
            InvalidCase(AppearanceCodec.KEY_EDITOR_FONT_FAMILY, "   "),
            InvalidCase(AppearanceCodec.KEY_EDITOR_FONT_SIZE, "-1"),
            InvalidCase(AppearanceCodec.KEY_ACCENT_COLOR, "red"),
            InvalidCase(AppearanceCodec.KEY_ACCENT_COLOR, "#GGGGGG"),
            InvalidCase(AppearanceCodec.KEY_SYNTAX_SCHEME, "solarized"),
            InvalidCase(AppearanceCodec.KEY_DARK_SYNTAX_SCHEME, "solarized"),
            InvalidCase(AppearanceCodec.KEY_LIGATURES, "yes"),
            InvalidCase(AppearanceCodec.KEY_COMPACTNESS, "tiny"),
            InvalidCase(AppearanceCodec.KEY_ZOOM_PERCENT, "95"),
            InvalidCase(AppearanceCodec.KEY_ZOOM_PERCENT, "1e2")
        )
    }
}
