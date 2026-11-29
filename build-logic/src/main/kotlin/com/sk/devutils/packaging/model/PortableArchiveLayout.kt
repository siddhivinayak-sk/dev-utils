package com.sk.devutils.packaging.model

/**
 * Layout of the Portable_Archive (Requirements 3.1–3.5, 11.1).
 *
 * Pure value logic: no Gradle and no I/O.
 *
 * - Format: `zip` on Windows and macOS, `tar.gz` on Linux ([format]).
 * - File name: the Artifact_Name for the full App_Version (including any pre-release suffix) ([archiveFileName]).
 * - One top-level directory named after the Artifact_Name without its extension ([rootDirectoryName]). On Windows
 *   and Linux the App_Image content sits directly in it (`<root>/Dev Utils.exe`, `<root>/bin/Dev Utils`); on macOS
 *   it holds the `.app` bundle (`<root>/Dev Utils.app/Contents/...`) ([appImagePath]).
 * - Unix mode [EXECUTABLE_MODE] for the Launchers and the Bundled_Runtime executables ([isExecutable]).
 */
object PortableArchiveLayout {

    /** Unix mode written for executables (`rwxr-xr-x`, octal `0755`). */
    const val EXECUTABLE_MODE: String = "rwxr-xr-x"

    /** `zip` on Windows and macOS, `tar.gz` on Linux. */
    fun format(os: OsFamily): InstallerFormat = when (os) {
        OsFamily.WINDOWS, OsFamily.MACOS -> InstallerFormat.ZIP
        OsFamily.LINUX -> InstallerFormat.TAR_GZ
    }

    /** `dev-utils-<version>-<platform>.zip` or `.tar.gz`. */
    fun archiveFileName(version: SemanticVersion, platform: TargetPlatform): String =
        ArtifactNamer.name(version, platform, format(platform.os))

    /** [archiveFileName] without its extension: the single top-level directory of the archive. */
    fun rootDirectoryName(version: SemanticVersion, platform: TargetPlatform): String =
        archiveFileName(version, platform).removeSuffix(".${ArtifactNamer.extension(format(platform.os))}")

    /**
     * Path of the App_Image root inside the archive: [rootDirectoryName] on Windows and Linux,
     * `<rootDirectoryName>/<appName>.app` on macOS.
     */
    fun appImagePath(version: SemanticVersion, platform: TargetPlatform, appName: String): String {
        val root = rootDirectoryName(version, platform)
        return if (platform.os == OsFamily.MACOS) "$root/$appName.app" else root
    }

    /**
     * Whether the file at [relativePath] (relative to the App_Image root, `/`-separated) gets [EXECUTABLE_MODE].
     *
     * jpackage app-image layouts:
     * - Windows: Launchers `<name>.exe` and `<console>.exe` at the root, runtime under `runtime/`.
     * - Linux: Launchers under `bin/`, runtime under `lib/runtime/`.
     * - macOS: Launchers under `Contents/MacOS/`, runtime under `Contents/runtime/Contents/Home/`.
     *
     * Executables are every Launcher, every file under `<runtime>/bin/`, and `<runtime>/lib/jspawnhelper`.
     */
    fun isExecutable(relativePath: String, os: OsFamily): Boolean {
        val path = relativePath.replace('\\', '/').trimStart('/')
        val runtime = runtimeDirectory(os)
        val launcher = when (os) {
            OsFamily.WINDOWS -> '/' !in path && path.endsWith(".exe", ignoreCase = true)
            OsFamily.LINUX, OsFamily.MACOS -> isDirectChild(path, AppImageLayout.launchersDirectory(os))
        }
        return launcher || isBelow(path, "$runtime/bin") || path == "$runtime/lib/jspawnhelper"
    }

    /** The Bundled_Runtime directory relative to the App_Image root ([AppImageLayout.runtimeDirectory]). */
    fun runtimeDirectory(os: OsFamily): String = AppImageLayout.runtimeDirectory(os)

    private fun isBelow(path: String, directory: String): Boolean =
        path.startsWith("$directory/") && path.length > directory.length + 1

    private fun isDirectChild(path: String, directory: String): Boolean =
        isBelow(path, directory) && '/' !in path.substring(directory.length + 1)
}
