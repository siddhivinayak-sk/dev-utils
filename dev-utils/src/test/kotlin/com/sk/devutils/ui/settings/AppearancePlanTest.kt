package com.sk.devutils.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class AppearancePlanTest {

    @Test
    fun firstApplicationDoesEverything() {
        val plan = AppearancePlan.between(null, applied(base))
        assertEquals(AppearancePlan(true, true, true, false), plan)
        assertTrue(plan.refreshWindows)
        assertTrue(plan.changesAnything)
    }

    @Test
    fun unchangedSettingsChangeNothing() {
        val plan = AppearancePlan.between(applied(base), applied(base.copy()))
        assertEquals(AppearancePlan(false, false, false, false), plan)
        assertFalse(plan.refreshWindows)
        assertFalse(plan.changesAnything)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changeCases")
    fun changeProducesExpectedPlan(case: ChangeCase) {
        val plan = AppearancePlan.between(applied(base), applied(case.change(base)))
        assertEquals(case.expected, plan)
        assertEquals(case.expected.resetLookAndFeel || case.expected.changeZoom, plan.refreshWindows)
    }

    @Test
    fun followSystemFlipToDarkReinstallsLookAndFeel() {
        val follow = base.copy(theme = ThemeChoice.FollowSystem, syntaxScheme = SyntaxSchemes.MATCH_THEME_ID)
        val plan = AppearancePlan.between(applied(follow, systemDark = false), applied(follow, systemDark = true))
        assertEquals(AppearancePlan(true, false, true, true), plan)
    }

    @Test
    fun schemeChangeResolvingToSameEntryChangesNothing() {
        val matching = base.copy(syntaxScheme = SyntaxSchemes.MATCH_THEME_ID)
        val explicit = base.copy(syntaxScheme = SyntaxSchemes.LIGHT_DEFAULT_ID)
        val plan = AppearancePlan.between(applied(matching), applied(explicit))
        assertFalse(plan.changesAnything)
    }

    @Test
    fun darkSchemeAppliesOnlyUnderDarkThemes() {
        val settings = base.copy(syntaxScheme = "eclipse", darkSyntaxScheme = "druid")
        assertEquals("eclipse", applied(settings).syntaxScheme.id)
        assertEquals("druid", applied(settings.copy(theme = ThemeChoice.Dark)).syntaxScheme.id)
        val follow = settings.copy(theme = ThemeChoice.FollowSystem)
        assertEquals("druid", applied(follow, systemDark = true).syntaxScheme.id)
        assertEquals("eclipse", applied(follow, systemDark = false).syntaxScheme.id)
    }

    @Test
    fun darkSchemeChangeUnderLightThemeChangesNothing() {
        val plan = AppearancePlan.between(applied(base), applied(base.copy(darkSyntaxScheme = "monokai")))
        assertFalse(plan.changesAnything)
        val dark = base.copy(theme = ThemeChoice.Dark)
        val darkPlan = AppearancePlan.between(applied(dark), applied(dark.copy(darkSyntaxScheme = "monokai")))
        assertEquals(AppearancePlan(false, false, true, false), darkPlan)
    }

    @Test
    fun extraDefaultsReflectDensityAccentAndUiFontSize() {
        assertEquals(
            mapOf(LafExtraDefaults.DEFAULT_FONT_KEY to "13"),
            LafExtraDefaults.forSettings(AppearanceSettings.DEFAULT)
        )
        val compact = LafExtraDefaults.forSettings(
            base.copy(accentColor = "#3366FF", uiFontSize = 12, density = Density(Compactness.COMPACT, 100))
        )
        assertEquals("#3366FF", compact[LafExtraDefaults.ACCENT_KEY])
        assertEquals("12", compact[LafExtraDefaults.DEFAULT_FONT_KEY])
        assertEquals("18", compact["Table.rowHeight"])
        assertEquals("26", LafExtraDefaults.forCompactness(Compactness.SPACIOUS)["Table.rowHeight"])
        assertTrue(LafExtraDefaults.forCompactness(Compactness.STANDARD).isEmpty())
    }

    data class ChangeCase(
        val label: String,
        val change: (AppearanceSettings) -> AppearanceSettings,
        val expected: AppearancePlan
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val base: AppearanceSettings = AppearanceSettings.DEFAULT.copy(
            theme = ThemeChoice.Light,
            syntaxScheme = SyntaxSchemes.LIGHT_DEFAULT_ID
        )

        private val laf = AppearancePlan(true, false, true, false)
        private val zoomOnly = AppearancePlan(false, true, true, false)
        private val editorOnly = AppearancePlan(false, false, true, false)

        private fun applied(settings: AppearanceSettings, systemDark: Boolean = false): AppliedAppearance =
            AppliedAppearance(settings, ThemeCatalog.resolve(settings.theme, systemDark))

        private fun case(
            label: String,
            expected: AppearancePlan,
            change: (AppearanceSettings) -> AppearanceSettings
        ): ChangeCase = ChangeCase(label, change, expected)

        @JvmStatic
        fun changeCases(): List<ChangeCase> = listOf(
            case("light to dark theme", laf) { it.copy(theme = ThemeChoice.Dark) },
            case("light to follow system", AppearancePlan(false, false, false, true)) {
                it.copy(theme = ThemeChoice.FollowSystem)
            },
            case("intellij theme", laf) { it.copy(theme = ThemeChoice.IntelliJTheme(firstIntelliJId())) },
            case("accent color", laf) { it.copy(accentColor = "#FF0000") },
            case("ui font family", laf) { it.copy(uiFontFamily = "Dialog") },
            case("ui font size", laf) { it.copy(uiFontSize = 16) },
            case("compactness", laf) { it.copy(density = Density(Compactness.SPACIOUS, 100)) },
            case("zoom", zoomOnly) { it.copy(density = Density(Compactness.STANDARD, 125)) },
            case("editor font family", editorOnly) { it.copy(editorFontFamily = "Consolas") },
            case("editor font size", editorOnly) { it.copy(editorFontSize = 18) },
            case("ligatures", editorOnly) { it.copy(ligatures = true) },
            case("syntax scheme", editorOnly) { it.copy(syntaxScheme = "monokai") }
        )

        private fun firstIntelliJId(): String =
            ThemeCatalog.choices.filterIsInstance<ThemeChoice.IntelliJTheme>().first().id
    }
}
