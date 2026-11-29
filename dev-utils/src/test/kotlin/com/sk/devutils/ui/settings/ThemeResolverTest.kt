package com.sk.devutils.ui.settings

import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLightLaf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ThemeResolverTest {

    private val lightLaf = FlatLightLaf::class.java.name
    private val darkLaf = FlatDarkLaf::class.java.name

    @Test
    fun unknownIntelliJThemeFallsBackToLight() {
        val resolved = ThemeCatalog.resolve(ThemeChoice.IntelliJTheme("NoSuchTheme"), systemDark = true)
        assertEquals(ResolvedTheme(ThemeChoice.Light, lightLaf, false), resolved)
    }

    @Test
    fun followSystemTracksTheSystemPreference() {
        assertEquals(
            ResolvedTheme(ThemeChoice.FollowSystem, darkLaf, true),
            ThemeCatalog.resolve(ThemeChoice.FollowSystem, systemDark = true)
        )
        assertEquals(
            ResolvedTheme(ThemeChoice.FollowSystem, lightLaf, false),
            ThemeCatalog.resolve(ThemeChoice.FollowSystem, systemDark = false)
        )
    }

    @Test
    fun explicitLightAndDarkIgnoreTheSystemPreference() {
        assertEquals(ResolvedTheme(ThemeChoice.Light, lightLaf, false), ThemeCatalog.resolve(ThemeChoice.Light, true))
        assertEquals(ResolvedTheme(ThemeChoice.Dark, darkLaf, true), ThemeCatalog.resolve(ThemeChoice.Dark, false))
    }

    @Test
    fun knownIntelliJThemesResolveToTheirOwnLookAndFeel() {
        val intelliJ = ThemeCatalog.entries.filter { it.choice is ThemeChoice.IntelliJTheme }
        assertTrue(intelliJ.any { it.dark == true })
        assertTrue(intelliJ.any { it.dark == false })
        intelliJ.forEach { entry ->
            val resolved = ThemeCatalog.resolve(entry.choice, systemDark = false)
            assertEquals(ResolvedTheme(entry.choice, assertNotNull(entry.lafClassName), entry.dark ?: false), resolved)
        }
    }

    @Test
    fun catalogOffersBuiltInsAndUniqueIntelliJChoices() {
        val choices = ThemeCatalog.choices
        assertEquals(listOf(ThemeChoice.Light, ThemeChoice.Dark, ThemeChoice.FollowSystem), choices.take(3))
        assertEquals(choices.size, choices.toSet().size)
        assertTrue(choices.size > 3)
        assertEquals("Follow System", ThemeCatalog.entryFor(ThemeChoice.FollowSystem)?.displayName)
        assertEquals("FlatNordIJTheme", ThemeCatalog.intelliJIdFor("com.example.themes.FlatNordIJTheme"))
        assertEquals("Inner", ThemeCatalog.intelliJIdFor("com.example.Outer\$Inner"))
    }

    @Test
    fun resolverRequiresConcreteLightAndDarkEntries() {
        val onlyDark = listOf(ThemeEntry(ThemeChoice.Dark, "Dark", true, darkLaf))
        assertFailsWith<IllegalArgumentException> {
            ThemeResolver.resolve(ThemeChoice.Dark, onlyDark, systemDark = false)
        }
    }

    @Test
    fun intelliJEntryWithoutLookAndFeelFallsBackToLight() {
        val ghost = ThemeChoice.IntelliJTheme("Ghost")
        val entries = listOf(
            ThemeEntry(ThemeChoice.Light, "Light", false, lightLaf),
            ThemeEntry(ThemeChoice.Dark, "Dark", true, darkLaf),
            ThemeEntry(ghost, "Ghost", true, null)
        )
        assertEquals(ResolvedTheme(ThemeChoice.Light, lightLaf, false), ThemeResolver.resolve(ghost, entries, true))
    }

    @Test
    fun syntaxSchemesResolveIndependentlyOfTheTheme() {
        assertEquals(SyntaxSchemes.DARK_DEFAULT_ID, SyntaxSchemes.resolve(SyntaxSchemes.MATCH_THEME_ID, true).id)
        assertEquals(SyntaxSchemes.LIGHT_DEFAULT_ID, SyntaxSchemes.resolve(SyntaxSchemes.MATCH_THEME_ID, false).id)
        assertEquals("monokai", SyntaxSchemes.resolve("monokai", darkTheme = false).id)
        assertEquals("eclipse", SyntaxSchemes.resolve("eclipse", darkTheme = true).id)
        assertEquals(SyntaxSchemes.DARK_DEFAULT_ID, SyntaxSchemes.resolve("unknown", darkTheme = true).id)
    }

    @Test
    fun bundledSyntaxSchemesExistOnTheClasspath() {
        assertTrue(SyntaxSchemes.lightSchemes.isNotEmpty())
        assertTrue(SyntaxSchemes.darkSchemes.isNotEmpty())
        (SyntaxSchemes.lightSchemes + SyntaxSchemes.darkSchemes).forEach { scheme ->
            val path = assertNotNull(scheme.resourcePath)
            assertNotNull(SyntaxSchemes::class.java.getResource(path), "missing $path")
        }
    }
}
