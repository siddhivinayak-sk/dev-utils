package com.sk.devutils.packaging.model

/**
 * Directory layout of the App_Image that `jpackage --type app-image` writes on each operating system, relative to
 * the App_Image root (`Dev Utils/` on Windows and Linux, `Dev Utils.app/` on macOS). Paths use `/`.
 *
 * The values mirror the JDK 25 jpackage `ApplicationLayoutUtils`:
 *
 * | Role                  | Windows    | Linux         | macOS                            |
 * |-----------------------|------------|---------------|----------------------------------|
 * | Launchers             | (root)     | `bin`         | `Contents/MacOS`                 |
 * | Application (`app`)   | `app`      | `lib/app`     | `Contents/app`                   |
 * | Bundled_Runtime home  | `runtime`  | `lib/runtime` | `Contents/runtime/Contents/Home` |
 * | Desktop integration   | (root)     | `lib`         | `Contents/Resources`             |
 * | `--app-content` target| (root)     | `lib`         | `Contents`                       |
 *
 * Pure value logic: no Gradle and no I/O.
 */
object AppImageLayout {

    /** Directory holding the Launchers; empty for the App_Image root. */
    fun launchersDirectory(os: OsFamily): String = when (os) {
        OsFamily.WINDOWS -> ""
        OsFamily.LINUX -> "bin"
        OsFamily.MACOS -> "Contents/MacOS"
    }

    /** Directory holding the class-path JARs and the launcher `.cfg` files. */
    fun appDirectory(os: OsFamily): String = when (os) {
        OsFamily.WINDOWS -> "app"
        OsFamily.LINUX -> "lib/app"
        OsFamily.MACOS -> "Contents/app"
    }

    /** The Bundled_Runtime home (the directory holding `release`, `lib/`, and `legal/`). */
    fun runtimeDirectory(os: OsFamily): String = when (os) {
        OsFamily.WINDOWS -> "runtime"
        OsFamily.LINUX -> "lib/runtime"
        OsFamily.MACOS -> "Contents/runtime/Contents/Home"
    }

    /** Directory into which jpackage copies each `--app-content` directory; empty for the App_Image root. */
    fun contentDirectory(os: OsFamily): String = when (os) {
        OsFamily.WINDOWS -> ""
        OsFamily.LINUX -> "lib"
        OsFamily.MACOS -> "Contents"
    }

    /** File name of the Launcher [launcherName]: `<name>.exe` on Windows, `<name>` elsewhere. */
    fun launcherFileName(launcherName: String, os: OsFamily): String =
        if (os == OsFamily.WINDOWS) "$launcherName.exe" else launcherName

    /** Path of the Launcher [launcherName]. */
    fun launcherPath(launcherName: String, os: OsFamily): String =
        join(launchersDirectory(os), launcherFileName(launcherName, os))

    /**
     * Names of the Launchers jpackage creates: [appName] everywhere, plus [consoleLauncherName] on Windows
     * (the `--add-launcher` with `win-console=true`).
     */
    fun launcherNames(appName: String, consoleLauncherName: String, os: OsFamily): List<String> =
        if (os == OsFamily.WINDOWS) listOf(appName, consoleLauncherName) else listOf(appName)

    /** Path of the `.cfg` file of the Launcher [launcherName] (class path, main class, Java options). */
    fun launcherConfigPath(launcherName: String, os: OsFamily): String = join(appDirectory(os), "$launcherName.cfg")

    /** The Bundled_Runtime `release` file, whose `MODULES` line lists the linked modules. */
    fun runtimeReleasePath(os: OsFamily): String = join(runtimeDirectory(os), "release")

    /** The `legal/` directory added with `--app-content` (layout in [LegalNotices]). */
    fun legalDirectory(os: OsFamily): String = join(contentDirectory(os), LegalNotices.DIRECTORY)

    /**
     * Path of the App_Icon_Set icon jpackage copies into the image: `Contents/Resources/<appName>.icns` on macOS,
     * `lib/<appName>.png` on Linux. `null` on Windows, where jpackage embeds the `.ico` images into each Launcher
     * executable instead of copying the file.
     */
    fun iconPath(appName: String, os: OsFamily): String? = when (os) {
        OsFamily.WINDOWS -> null
        OsFamily.LINUX -> "lib/$appName.png"
        OsFamily.MACOS -> "Contents/Resources/$appName.icns"
    }

    /** Joins [directory] (possibly empty for the root) and [name] with `/`. */
    fun join(directory: String, name: String): String = if (directory.isEmpty()) name else "$directory/$name"
}
