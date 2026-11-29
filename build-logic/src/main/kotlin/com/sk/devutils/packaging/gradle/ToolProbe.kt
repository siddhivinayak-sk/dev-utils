package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.OsFamily
import java.io.File

/**
 * Checks, before jpackage runs, that the external tools jpackage needs for a Native_Installer format exist on the
 * Host_Platform, and describes how to install a missing tool (Requirement 4.11).
 *
 * | Format    | Tool                                                  |
 * |-----------|-------------------------------------------------------|
 * | MSI, EXE  | WiX: `wix` (v4 or newer), or `candle` + `light` (v3)  |
 * | DEB       | `fakeroot` and `dpkg-deb`                             |
 * | RPM       | `rpmbuild`                                            |
 * | DMG, PKG  | none (`hdiutil`, `pkgbuild`, `productbuild` ship with macOS) |
 *
 * The search mirrors jpackage's own WiX lookup (JDK 25 `WixTool`): the `PATH`, then `~/.dotnet/tools` (where
 * `dotnet tool install --global wix` puts `wix.exe`), then `%ProgramFiles%\WiX Toolset v*\bin` and the x86
 * equivalent (WiX v3 installers). jpackage builds MSI and EXE with the `WixToolset.Util.wixext` extension and, because
 * the installers show the directory chooser and shortcut prompt dialogs, `WixToolset.UI.wixext`; WiX v4+ must have
 * both in its global extension cache ([missingWixExtensions] parses `wix extension list -g`).
 *
 * The search logic is pure: [SearchPath] receives the directories, the executable extensions, and an
 * `isExecutable` function, so tests need no real tools. [hostSearchPath] builds the host's [SearchPath].
 */
object ToolProbe {

    const val WIX_DOWNLOAD_PAGE = "https://wixtoolset.org"
    const val WIX_UTIL_EXTENSION = "WixToolset.Util.wixext"
    const val WIX_UI_EXTENSION = "WixToolset.UI.wixext"

    /** WiX extensions jpackage passes to `wix build` for the MSI and EXE installers of this build. */
    val requiredWixExtensions: List<String> = listOf(WIX_UTIL_EXTENSION, WIX_UI_EXTENSION)

    /** Executable extensions used on Windows when `PATHEXT` is not set. */
    const val DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD"

    /**
     * Ordered directories to search and the file extensions an executable may have (`PATHEXT` on Windows, the
     * empty string elsewhere). [isExecutable] decides whether a candidate file is a usable executable.
     */
    class SearchPath(
        val directories: List<File>,
        val executableExtensions: List<String>,
        private val isExecutable: (File) -> Boolean,
    ) {
        /** The first `<directory>/<tool><extension>` that [isExecutable] accepts, or `null`. */
        fun find(tool: String): File? = directories.asSequence()
            .flatMap { directory -> executableExtensions.asSequence().map { directory.resolve(tool + it) } }
            .firstOrNull(isExecutable)
    }

    /**
     * A tool jpackage needs. It is present when every tool of at least one entry of [alternatives] is found.
     * [tool] is the name shown in the failure message; [installHint] lists the install commands or download page.
     */
    data class Requirement(val tool: String, val alternatives: List<List<String>>, val installHint: String)

    /** Tools required to build [format]; empty for DMG, PKG, and the portable archive formats. */
    fun requirements(format: InstallerFormat, wixCliVersion: String): List<Requirement> = when (format) {
        InstallerFormat.MSI, InstallerFormat.EXE -> listOf(wixRequirement(wixCliVersion))
        InstallerFormat.DEB -> listOf(
            Requirement("fakeroot", listOf(listOf("fakeroot")), "sudo apt-get install fakeroot"),
            Requirement("dpkg-deb", listOf(listOf("dpkg-deb")), "sudo apt-get install dpkg"),
        )
        InstallerFormat.RPM -> listOf(
            Requirement(
                "rpmbuild",
                listOf(listOf("rpmbuild")),
                "sudo apt-get install rpm (Debian, Ubuntu) or sudo dnf install rpm-build (Fedora, RHEL)",
            ),
        )
        InstallerFormat.DMG, InstallerFormat.PKG, InstallerFormat.ZIP, InstallerFormat.TAR_GZ -> emptyList()
    }

    private fun wixRequirement(wixCliVersion: String) = Requirement(
        tool = "wix",
        alternatives = listOf(listOf("wix"), listOf("candle", "light")),
        installHint = "dotnet tool install --global wix --version $wixCliVersion\n" +
            "wix extension add -g ${wixExtensionCoordinates(wixCliVersion)}\n" +
            "or download WiX from $WIX_DOWNLOAD_PAGE and add its bin directory to PATH",
    )

    /** `WixToolset.Util.wixext/<v> WixToolset.UI.wixext/<v>`, matching the WiX CLI version. */
    fun wixExtensionCoordinates(wixCliVersion: String): String =
        requiredWixExtensions.joinToString(" ") { "$it/$wixCliVersion" }

    /** The requirements of [format] that [searchPath] does not satisfy. */
    fun missing(format: InstallerFormat, searchPath: SearchPath, wixCliVersion: String): List<Requirement> =
        requirements(format, wixCliVersion).filterNot { requirement ->
            requirement.alternatives.any { tools -> tools.all { searchPath.find(it) != null } }
        }

    /** Failure text naming each missing tool and how to install it; [missing] must not be empty. */
    fun failureMessage(format: InstallerFormat, missing: List<Requirement>): String {
        require(missing.isNotEmpty()) { "No missing tools" }
        return buildString {
            append("Cannot build the ${format.name} Native_Installer: ")
            append(if (missing.size == 1) "a required tool is missing." else "required tools are missing.")
            missing.forEach { requirement ->
                append("\n- '${requirement.tool}' was not found on PATH. Install it with:")
                requirement.installHint.lines().forEach { append("\n    ").append(it) }
            }
        }
    }

    /** Succeeds when every tool of [format] is present, otherwise fails with [failureMessage]. */
    fun check(format: InstallerFormat, searchPath: SearchPath, wixCliVersion: String): Result<Unit> {
        val missing = missing(format, searchPath, wixCliVersion)
        return if (missing.isEmpty()) Result.success(Unit) else Result.failure(IllegalStateException(failureMessage(format, missing)))
    }

    /**
     * The [requiredWixExtensions] that `wix extension list -g` output [listOutput] does not show as installed.
     * An entry marked `(damaged)` (for example an extension of another WiX major version) counts as missing.
     */
    fun missingWixExtensions(listOutput: String): List<String> {
        val lines = listOutput.lines().map { it.trim() }
        return requiredWixExtensions.filter { extension ->
            lines.none { line ->
                line.startsWith(extension, ignoreCase = true) &&
                    line.getOrNull(extension.length)?.isWhitespace() != false &&
                    !line.contains("damaged", ignoreCase = true)
            }
        }
    }

    /** Failure text for WiX extensions missing from the global cache. */
    fun wixExtensionMessage(format: InstallerFormat, missing: List<String>, wixCliVersion: String): String =
        "Cannot build the ${format.name} Native_Installer: the WiX extension(s) ${missing.joinToString(", ")} " +
            "required by jpackage are not installed in the global WiX extension cache. Install them with:\n" +
            "    wix extension add -g ${wixExtensionCoordinates(wixCliVersion)}\n" +
            "The extension version must match the WiX CLI version (`wix --version`); see $WIX_DOWNLOAD_PAGE."

    /**
     * The host [SearchPath] for [os] from [environment] (`System.getenv()`) and [userHome] (`user.home`).
     * On Windows the directories are the `PATH` entries, `%USERPROFILE%\.dotnet\tools`, `<userHome>\.dotnet\tools`,
     * and the `WiX Toolset v*\bin` directories under `%ProgramFiles%` and `%ProgramFiles(x86)%` (newest first), and
     * the extensions come from `PATHEXT`. Elsewhere only the `PATH` entries are searched and files must be
     * executable. [listDirectories] lists the sub-directories of a directory (used for the WiX v3 locations).
     */
    fun hostSearchPath(
        os: OsFamily,
        environment: Map<String, String>,
        userHome: String?,
        listDirectories: (File) -> List<File> = { dir -> dir.listFiles { file -> file.isDirectory }?.toList().orEmpty() },
        isExecutable: (File) -> Boolean = { file -> file.isFile && (os == OsFamily.WINDOWS || file.canExecute()) },
    ): SearchPath {
        val windows = os == OsFamily.WINDOWS
        fun env(name: String): String? =
            if (windows) environment.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value else environment[name]

        val separator = if (windows) ';' else ':'
        val pathEntries = env("PATH").orEmpty().split(separator)
            .map { it.trim().removeSurrounding("\"") }
            .filter { it.isNotEmpty() }
            .map(::File)
        if (!windows) return SearchPath(pathEntries, listOf(""), isExecutable)

        val dotnetTools = listOfNotNull(env("USERPROFILE"), userHome).map { File(it).resolve(".dotnet").resolve("tools") }
        val wix3Directories = listOfNotNull(env("ProgramFiles"), env("ProgramFiles(x86)"))
            .flatMap { programFiles -> listDirectories(File(programFiles)).filter { it.name.startsWith("WiX Toolset v") } }
            .sortedByDescending { it.name }
            .map { it.resolve("bin") }
        val extensions = (env("PATHEXT") ?: DEFAULT_PATHEXT).split(';')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return SearchPath((pathEntries + dotnetTools + wix3Directories).distinct(), extensions, isExecutable)
    }
}
