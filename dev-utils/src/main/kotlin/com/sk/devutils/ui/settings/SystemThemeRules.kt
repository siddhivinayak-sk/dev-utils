package com.sk.devutils.ui.settings

data class CommandOutput(val exitCode: Int, val text: String) {
    val succeeded: Boolean
        get() = exitCode == 0
}

fun interface CommandRunner {
    fun run(command: List<String>): CommandOutput?
}

enum class OsFamily {
    WINDOWS, MAC, LINUX, OTHER;

    companion object {
        fun fromOsName(osName: String): OsFamily {
            val name = osName.lowercase()
            return when {
                name.startsWith("windows") -> WINDOWS
                name.startsWith("mac") || name.contains("darwin") -> MAC
                name.contains("linux") || name.contains("bsd") || name.contains("sunos") -> LINUX
                else -> OTHER
            }
        }
    }
}

enum class ThemeProbe(val command: List<String>) {
    WINDOWS_REGISTRY(
        listOf(
            "reg", "query",
            "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
            "/v", "AppsUseLightTheme"
        )
    ),
    MAC_DEFAULTS(listOf("defaults", "read", "-g", "AppleInterfaceStyle")),
    GNOME_COLOR_SCHEME(listOf("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")),
    GNOME_GTK_THEME(listOf("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme")),
    KDE6_COLOR_SCHEME(listOf("kreadconfig6", "--group", "General", "--key", "ColorScheme")),
    KDE5_COLOR_SCHEME(listOf("kreadconfig5", "--group", "General", "--key", "ColorScheme"));

    fun interpret(output: CommandOutput): Boolean? = when (this) {
        WINDOWS_REGISTRY -> SystemThemeRules.windowsDark(output)
        MAC_DEFAULTS -> SystemThemeRules.macDark(output)
        GNOME_COLOR_SCHEME -> SystemThemeRules.gnomeColorSchemeDark(output)
        GNOME_GTK_THEME, KDE6_COLOR_SCHEME, KDE5_COLOR_SCHEME -> SystemThemeRules.namedSchemeDark(output)
    }
}

object SystemThemeRules {
    const val FALLBACK_DARK: Boolean = false
    private const val DARK_MARKER = "dark"
    private const val MAC_DARK_VALUE = "Dark"
    private const val GNOME_PREFER_DARK = "prefer-dark"
    private const val GNOME_PREFER_LIGHT = "prefer-light"
    private const val KDE_DESKTOP_MARKER = "kde"
    private val WINDOWS_VALUE = Regex("AppsUseLightTheme\\s+REG_DWORD\\s+0x([0-9a-fA-F]+)")

    fun probesFor(os: OsFamily, desktop: String?): List<ThemeProbe> = when (os) {
        OsFamily.WINDOWS -> listOf(ThemeProbe.WINDOWS_REGISTRY)
        OsFamily.MAC -> listOf(ThemeProbe.MAC_DEFAULTS)
        OsFamily.LINUX -> linuxProbes(desktop)
        OsFamily.OTHER -> emptyList()
    }

    fun decide(probes: List<ThemeProbe>, runner: CommandRunner): Boolean {
        for (probe in probes) {
            val output = runner.run(probe.command) ?: continue
            val dark = probe.interpret(output)
            if (dark != null) return dark
        }
        return FALLBACK_DARK
    }

    fun windowsDark(output: CommandOutput): Boolean? {
        if (!output.succeeded) return null
        val digits = WINDOWS_VALUE.find(output.text)?.groupValues?.get(1) ?: return null
        val value = digits.toLongOrNull(HEX_RADIX) ?: return null
        return value == 0L
    }

    fun macDark(output: CommandOutput): Boolean =
        output.succeeded && output.text.trim().equals(MAC_DARK_VALUE, ignoreCase = true)

    fun gnomeColorSchemeDark(output: CommandOutput): Boolean? {
        if (!output.succeeded) return null
        val value = unquote(output.text)
        return when {
            value.contains(GNOME_PREFER_DARK) -> true
            value.contains(GNOME_PREFER_LIGHT) -> false
            else -> null
        }
    }

    fun namedSchemeDark(output: CommandOutput): Boolean? {
        if (!output.succeeded) return null
        val value = unquote(output.text)
        if (value.isEmpty()) return null
        return value.contains(DARK_MARKER)
    }

    private fun linuxProbes(desktop: String?): List<ThemeProbe> {
        val gnome = listOf(ThemeProbe.GNOME_COLOR_SCHEME, ThemeProbe.GNOME_GTK_THEME)
        val kde = listOf(ThemeProbe.KDE6_COLOR_SCHEME, ThemeProbe.KDE5_COLOR_SCHEME)
        val onKde = desktop?.lowercase()?.contains(KDE_DESKTOP_MARKER) == true
        return if (onKde) kde + gnome else gnome + kde
    }

    private fun unquote(text: String): String = text.trim().trim('\'', '"').trim().lowercase()

    private const val HEX_RADIX = 16
}
