package com.sk.devutils.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SettingsFormTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("acceptedCases")
    fun acceptedChangeProducesExpectedSettings(case: FormCase) {
        val result = assertIs<SettingsFormResult.Accepted>(SettingsForm.apply(base, case.change))
        assertEquals(case.expected(base), result.settings)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedCases")
    fun rejectedChangeNamesTheProblem(case: RejectedCase) {
        val result = assertIs<SettingsFormResult.Rejected>(SettingsForm.apply(base, case.change))
        assertEquals(case.messageKey, result.messageKey)
    }

    @Test
    fun accentTextIsNormalized() {
        assertEquals("", SettingsForm.normalizeAccent("  "))
        assertEquals("#00AA7F", SettingsForm.normalizeAccent("00aa7f"))
        assertEquals("#FF8800", SettingsForm.normalizeAccent(" #ff8800 "))
        assertNull(SettingsForm.normalizeAccent("#FFF"))
        assertNull(SettingsForm.normalizeAccent("orange"))
        assertEquals("#0080FF", SettingsForm.accentHex(0xFF0080FF.toInt()))
    }

    data class FormCase(
        val label: String,
        val change: SettingsChange,
        val expected: (AppearanceSettings) -> AppearanceSettings
    ) {
        override fun toString(): String = label
    }

    data class RejectedCase(val label: String, val change: SettingsChange, val messageKey: String) {
        override fun toString(): String = label
    }

    companion object {
        private val base: AppearanceSettings = AppearanceSettings.DEFAULT.copy(theme = ThemeChoice.Light)

        @JvmStatic
        fun acceptedCases(): List<FormCase> = listOf(
            FormCase("theme", SettingsChange.Theme(ThemeChoice.Dark)) { it.copy(theme = ThemeChoice.Dark) },
            FormCase("ui font family trimmed", SettingsChange.UiFontFamily(" Segoe UI ")) { it.copy(uiFontFamily = "Segoe UI") },
            FormCase("ui font default", SettingsChange.UiFontFamily("")) { it.copy(uiFontFamily = "") },
            FormCase("ui font size", SettingsChange.UiFontSize(16)) { it.copy(uiFontSize = 16) },
            FormCase("editor font family", SettingsChange.EditorFontFamily("Consolas")) { it.copy(editorFontFamily = "Consolas") },
            FormCase("editor font size", SettingsChange.EditorFontSize(48)) { it.copy(editorFontSize = 48) },
            FormCase("accent", SettingsChange.AccentColor("3366ff")) { it.copy(accentColor = "#3366FF") },
            FormCase("theme accent", SettingsChange.AccentColor("")) { it.copy(accentColor = "") },
            FormCase("light scheme", SettingsChange.LightSyntaxScheme("eclipse")) { it.copy(syntaxScheme = "eclipse") },
            FormCase("dark scheme", SettingsChange.DarkSyntaxScheme("monokai")) { it.copy(darkSyntaxScheme = "monokai") },
            FormCase("ligatures", SettingsChange.Ligatures(true)) { it.copy(ligatures = true) },
            FormCase("compactness keeps zoom", SettingsChange.DensityCompactness(Compactness.COMPACT)) {
                it.copy(density = Density(Compactness.COMPACT, it.density.zoomPercent))
            },
            FormCase("zoom keeps compactness", SettingsChange.Zoom(125)) {
                it.copy(density = Density(it.density.compactness, 125))
            }
        )

        @JvmStatic
        fun rejectedCases(): List<RejectedCase> = listOf(
            RejectedCase("unknown theme", SettingsChange.Theme(ThemeChoice.IntelliJTheme("NoSuchTheme")), SettingsForm.INVALID_THEME),
            RejectedCase("blank editor font", SettingsChange.EditorFontFamily("  "), SettingsForm.INVALID_FONT_FAMILY),
            RejectedCase(
                "overlong font",
                SettingsChange.UiFontFamily("F".repeat(AppearanceCodec.MAX_FAMILY_LENGTH + 1)),
                SettingsForm.INVALID_FONT_FAMILY
            ),
            RejectedCase("tiny ui font", SettingsChange.UiFontSize(7), SettingsForm.INVALID_FONT_SIZE),
            RejectedCase("huge editor font", SettingsChange.EditorFontSize(49), SettingsForm.INVALID_FONT_SIZE),
            RejectedCase("bad accent", SettingsChange.AccentColor("#12345G"), SettingsForm.INVALID_ACCENT),
            RejectedCase("unknown light scheme", SettingsChange.LightSyntaxScheme("solarized"), SettingsForm.INVALID_SCHEME),
            RejectedCase("unknown dark scheme", SettingsChange.DarkSyntaxScheme(""), SettingsForm.INVALID_SCHEME),
            RejectedCase("unlisted zoom", SettingsChange.Zoom(95), SettingsForm.INVALID_ZOOM)
        )
    }
}
