package com.sk.devutils.ui.settings

import java.awt.Font
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class EditorFontsTest {

    @ParameterizedTest(name = "{0}")
    @MethodSource("advanceCases")
    fun monospaceRuleComparesProbeAdvances(case: AdvanceCase) {
        assertEquals(case.monospaced, MonospaceRule.isMonospaced(case.advances))
    }

    @Test
    fun choicesListBundledFontsFirstThenSortedSystemFamilies() {
        val choices = EditorFontChoices.compose(
            bundled = listOf("JetBrains Mono"),
            systemMonospaced = listOf("Консоль", "consolas", "Courier New", "jetbrains mono", " ")
        )
        assertEquals(listOf("JetBrains Mono", "Monospaced", "consolas", "Courier New", "Консоль"), choices)
    }

    @Test
    fun choicesWithoutBundledFontStillOfferTheLogicalMonospacedFamily() {
        assertEquals(listOf("Monospaced"), EditorFontChoices.compose(emptyList(), emptyList()))
        assertEquals(listOf("Monospaced", "Menlo"), EditorFontChoices.compose(emptyList(), listOf("Menlo", "monospaced")))
    }

    @Test
    fun onlyTrueTypeAndOpenTypeResourcesAreFontResources() {
        assertTrue(EditorFontChoices.isFontResource("JetBrainsMono-Regular.ttf"))
        assertTrue(EditorFontChoices.isFontResource("Font.OTF"))
        assertFalse(EditorFontChoices.isFontResource("OFL.txt"))
        assertFalse(EditorFontChoices.isFontResource("font.woff2"))
    }

    @Test
    fun missingFontDirectoryRegistersNothing() {
        assertEquals(emptyList(), BundledFonts.resourcePaths("/no-such-font-directory/"))
        assertEquals(emptyList(), BundledFonts.registerAll("/no-such-font-directory/"))
    }

    @Test
    fun logicalMonospacedFontIsDetectedAndProportionalFontIsNot() {
        assertTrue(EditorFontCatalog.isMonospaced(Font(Font.MONOSPACED, Font.PLAIN, 12)))
        assertFalse(EditorFontCatalog.isMonospaced(Font(Font.SANS_SERIF, Font.PLAIN, 12)))
    }

    @Test
    fun editorFamiliesContainOnlyMonospacedOrBundledFamilies() {
        val families = EditorFontCatalog.families
        val bundled = BundledFonts.families.toSet()
        assertTrue(AppearanceSettings.DEFAULT_EDITOR_FONT_FAMILY in families)
        assertTrue(families.all { it in bundled || EditorFontCatalog.isMonospacedFamily(it) })
    }

    data class AdvanceCase(val label: String, val advances: List<Float>, val monospaced: Boolean) {
        override fun toString(): String = label
    }

    companion object {
        @JvmStatic
        fun advanceCases(): List<AdvanceCase> = listOf(
            AdvanceCase("equal advances", listOf(7.2f, 7.2f, 7.2f, 7.2f), true),
            AdvanceCase("within tolerance", listOf(10f, 10.05f, 9.98f), true),
            AdvanceCase("narrow i and wide W", listOf(3.1f, 11.4f, 9.0f), false),
            AdvanceCase("single advance", listOf(7f), false),
            AdvanceCase("zero advance", listOf(0f, 0f), false),
            AdvanceCase("not a number", listOf(Float.NaN, 7f), false)
        )
    }
}
