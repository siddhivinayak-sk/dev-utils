package com.sk.devutils.ui.settings

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class SystemThemeRulesTest {

    @Test
    fun osNamesMapToFamilies() {
        assertEquals(OsFamily.WINDOWS, OsFamily.fromOsName("Windows 11"))
        assertEquals(OsFamily.MAC, OsFamily.fromOsName("Mac OS X"))
        assertEquals(OsFamily.MAC, OsFamily.fromOsName("Darwin"))
        assertEquals(OsFamily.LINUX, OsFamily.fromOsName("Linux"))
        assertEquals(OsFamily.LINUX, OsFamily.fromOsName("FreeBSD"))
        assertEquals(OsFamily.OTHER, OsFamily.fromOsName("AIX"))
    }

    @Test
    fun probesFollowThePlatformAndDesktop() {
        val gnome = listOf(ThemeProbe.GNOME_COLOR_SCHEME, ThemeProbe.GNOME_GTK_THEME)
        val kde = listOf(ThemeProbe.KDE6_COLOR_SCHEME, ThemeProbe.KDE5_COLOR_SCHEME)
        assertEquals(listOf(ThemeProbe.WINDOWS_REGISTRY), SystemThemeRules.probesFor(OsFamily.WINDOWS, null))
        assertEquals(listOf(ThemeProbe.MAC_DEFAULTS), SystemThemeRules.probesFor(OsFamily.MAC, null))
        assertEquals(gnome + kde, SystemThemeRules.probesFor(OsFamily.LINUX, "ubuntu:GNOME"))
        assertEquals(gnome + kde, SystemThemeRules.probesFor(OsFamily.LINUX, null))
        assertEquals(kde + gnome, SystemThemeRules.probesFor(OsFamily.LINUX, "KDE"))
        assertTrue(SystemThemeRules.probesFor(OsFamily.OTHER, "KDE").isEmpty())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("outputCases")
    fun probeOutputIsInterpreted(case: OutputCase) {
        assertEquals(case.expected, case.probe.interpret(case.output))
    }

    @Test
    fun windowsRegistryValueDecidesDarkMode() {
        val runner = FakeRunner(mapOf(ThemeProbe.WINDOWS_REGISTRY to ok(windowsOutput("0x0"))))
        assertTrue(SystemThemeRules.decide(SystemThemeRules.probesFor(OsFamily.WINDOWS, null), runner))
        val light = FakeRunner(mapOf(ThemeProbe.WINDOWS_REGISTRY to ok(windowsOutput("0x1"))))
        assertFalse(SystemThemeRules.decide(SystemThemeRules.probesFor(OsFamily.WINDOWS, null), light))
    }

    @Test
    fun macDefaultsDecidesDarkMode() {
        val probes = SystemThemeRules.probesFor(OsFamily.MAC, null)
        assertTrue(SystemThemeRules.decide(probes, FakeRunner(mapOf(ThemeProbe.MAC_DEFAULTS to ok("Dark\n")))))
        val missingKey = CommandOutput(1, "The domain/default pair does not exist")
        assertFalse(SystemThemeRules.decide(probes, FakeRunner(mapOf(ThemeProbe.MAC_DEFAULTS to missingKey))))
    }

    @Test
    fun gnomeFallsThroughToGtkThemeWhenSchemeIsDefault() {
        val runner = FakeRunner(
            mapOf(
                ThemeProbe.GNOME_COLOR_SCHEME to ok("'default'\n"),
                ThemeProbe.GNOME_GTK_THEME to ok("'Adwaita-dark'\n")
            )
        )
        assertTrue(SystemThemeRules.decide(SystemThemeRules.probesFor(OsFamily.LINUX, "GNOME"), runner))
        assertEquals(listOf(ThemeProbe.GNOME_COLOR_SCHEME, ThemeProbe.GNOME_GTK_THEME), runner.calls)
    }

    @Test
    fun gnomeColorSchemeStopsAtFirstDecisiveProbe() {
        val runner = FakeRunner(
            mapOf(
                ThemeProbe.GNOME_COLOR_SCHEME to ok("'prefer-light'"),
                ThemeProbe.GNOME_GTK_THEME to ok("'Adwaita-dark'")
            )
        )
        assertFalse(SystemThemeRules.decide(SystemThemeRules.probesFor(OsFamily.LINUX, "GNOME"), runner))
        assertEquals(listOf(ThemeProbe.GNOME_COLOR_SCHEME), runner.calls)
    }

    @Test
    fun kdeFallsBackToPlasmaFiveWhenSixIsMissing() {
        val runner = FakeRunner(mapOf(ThemeProbe.KDE5_COLOR_SCHEME to ok("BreezeDark\n")))
        assertTrue(SystemThemeRules.decide(SystemThemeRules.probesFor(OsFamily.LINUX, "KDE"), runner))
        assertEquals(listOf(ThemeProbe.KDE6_COLOR_SCHEME, ThemeProbe.KDE5_COLOR_SCHEME), runner.calls)
    }

    @Test
    fun noDecisiveProbeFallsBackToLight() {
        val runner = FakeRunner(mapOf(ThemeProbe.GNOME_COLOR_SCHEME to CommandOutput(127, "not found")))
        val probes = SystemThemeRules.probesFor(OsFamily.LINUX, null)
        assertEquals(SystemThemeRules.FALLBACK_DARK, SystemThemeRules.decide(probes, runner))
        assertEquals(probes, runner.calls)
        assertEquals(SystemThemeRules.FALLBACK_DARK, SystemThemeRules.decide(emptyList(), runner))
    }

    @Test
    fun detectorRecordsTheDetectedPreference() {
        val detector = SystemThemeDetector(listOf(ThemeProbe.MAC_DEFAULTS), { ok("Dark") }, pollMillis = 1_000)
        assertNull(detector.lastKnownDark)
        assertTrue(detector.detectDark())
        assertEquals(true, detector.lastKnownDark)
        detector.shutdown()
    }

    @Test
    fun detectorWatchReportsAChangedPreference() {
        val dark = AtomicBoolean(false)
        val runner = CommandRunner { ok(if (dark.get()) "Dark" else "Light") }
        val detector = SystemThemeDetector(listOf(ThemeProbe.MAC_DEFAULTS), runner, pollMillis = 20)
        detector.detectDark()
        val changed = CountDownLatch(1)
        val reported = AtomicBoolean(false)
        try {
            detector.startWatching { value ->
                reported.set(value)
                changed.countDown()
            }
            assertTrue(detector.isWatching)
            dark.set(true)
            assertTrue(changed.await(5, TimeUnit.SECONDS))
            assertTrue(reported.get())
            detector.stopWatching()
            assertFalse(detector.isWatching)
        } finally {
            detector.shutdown()
        }
    }

    private class FakeRunner(private val outputs: Map<ThemeProbe, CommandOutput>) : CommandRunner {
        val calls = mutableListOf<ThemeProbe>()

        override fun run(command: List<String>): CommandOutput? {
            val probe = ThemeProbe.entries.first { it.command == command }
            calls.add(probe)
            return outputs[probe]
        }
    }

    data class OutputCase(val label: String, val probe: ThemeProbe, val output: CommandOutput, val expected: Boolean?) {
        override fun toString(): String = label
    }

    companion object {

        private fun ok(text: String): CommandOutput = CommandOutput(0, text)

        private fun windowsOutput(value: String): String =
            "\r\nHKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize\r\n" +
                "    AppsUseLightTheme    REG_DWORD    $value\r\n\r\n"

        @JvmStatic
        fun outputCases(): List<OutputCase> = listOf(
            OutputCase("windows dark", ThemeProbe.WINDOWS_REGISTRY, ok(windowsOutput("0x0")), true),
            OutputCase("windows light", ThemeProbe.WINDOWS_REGISTRY, ok(windowsOutput("0x1")), false),
            OutputCase("windows failed query", ThemeProbe.WINDOWS_REGISTRY, CommandOutput(1, "ERROR"), null),
            OutputCase("windows unexpected text", ThemeProbe.WINDOWS_REGISTRY, ok("nothing here"), null),
            OutputCase("mac dark", ThemeProbe.MAC_DEFAULTS, ok("Dark\n"), true),
            OutputCase("mac light value", ThemeProbe.MAC_DEFAULTS, ok("Light"), false),
            OutputCase("mac key missing", ThemeProbe.MAC_DEFAULTS, CommandOutput(1, ""), false),
            OutputCase("gnome prefer dark", ThemeProbe.GNOME_COLOR_SCHEME, ok("'prefer-dark'\n"), true),
            OutputCase("gnome prefer light", ThemeProbe.GNOME_COLOR_SCHEME, ok("'prefer-light'"), false),
            OutputCase("gnome default", ThemeProbe.GNOME_COLOR_SCHEME, ok("'default'"), null),
            OutputCase("gnome failed", ThemeProbe.GNOME_COLOR_SCHEME, CommandOutput(1, "'prefer-dark'"), null),
            OutputCase("gtk dark theme", ThemeProbe.GNOME_GTK_THEME, ok("'Adwaita-dark'"), true),
            OutputCase("gtk light theme", ThemeProbe.GNOME_GTK_THEME, ok("'Adwaita'"), false),
            OutputCase("kde6 dark scheme", ThemeProbe.KDE6_COLOR_SCHEME, ok("BreezeDark\n"), true),
            OutputCase("kde5 light scheme", ThemeProbe.KDE5_COLOR_SCHEME, ok("BreezeLight"), false),
            OutputCase("kde empty value", ThemeProbe.KDE6_COLOR_SCHEME, ok("  \n"), null)
        )
    }
}
