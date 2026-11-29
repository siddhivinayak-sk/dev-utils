package com.sk.devutils.packaging.model

/**
 * The Launcher runs of the Packaging_Verifier (Requirements 14.5–14.8): which Launcher runs, the command line,
 * and how its outcome is judged. Pure value logic: no Gradle, no processes.
 *
 * - **Smoke test** ([smokeTestCommand]): the primary Launcher with [SMOKE_TEST_OPTION] and [DATA_DIR_ENV] set to a
 *   temporary User_Data_Directory. On Linux without a `DISPLAY` the command is wrapped in `xvfb-run -a`, because
 *   Swing look-and-feel initialization needs an X11 display (Requirement 14.7).
 * - **Version** ([versionCommand]): the primary Launcher with [VERSION_OPTION]; on Windows the `dev-utils-console`
 *   Launcher (Requirement 14.6). The first non-blank output line must start with `Dev Utils <App_Version> (`, the
 *   `VersionLine` format of the application.
 * - Each run gets [DEFAULT_TIMEOUT_SECONDS]; a run that does not exit in time is stopped and reported as a
 *   timeout (Requirement 14.8).
 */
object LauncherVerifier {

    const val SMOKE_TEST_OPTION: String = "--smoke-test"
    const val VERSION_OPTION: String = "--version"

    /** Environment variable that points the smoke test's User_Data_Directory at a temporary directory. */
    const val DATA_DIR_ENV: String = "DEV_UTILS_DATA_DIR"

    /** Seconds a Launcher run may take before the verifier stops it (Requirement 14.8). */
    const val DEFAULT_TIMEOUT_SECONDS: Long = 90

    const val XVFB_RUN: String = "xvfb-run"
    const val XVFB_INSTALL_HINT: String = "sudo apt-get install xvfb"

    /** Lines of captured output quoted in a failure message. */
    private const val QUOTED_LINES = 40

    /** Outcome of one Launcher run with its captured standard output and standard error. */
    sealed interface LaunchResult {
        val stdout: String
        val stderr: String

        data class Exited(val exitCode: Int, override val stdout: String, override val stderr: String) : LaunchResult

        data class TimedOut(override val stdout: String, override val stderr: String) : LaunchResult
    }

    /** App_Image-relative path of the Launcher used for the smoke test: the primary Launcher on every OS. */
    fun smokeTestLauncher(appName: String, os: OsFamily): String = AppImageLayout.launcherPath(appName, os)

    /** App_Image-relative path of the Launcher used for the version check: `dev-utils-console` on Windows. */
    fun versionLauncher(appName: String, consoleLauncherName: String, os: OsFamily): String =
        AppImageLayout.launcherPath(if (os == OsFamily.WINDOWS) consoleLauncherName else appName, os)

    /** Whether the smoke test needs a virtual display: Linux with `DISPLAY` unset or blank. */
    fun needsVirtualDisplay(os: OsFamily, display: String?): Boolean = os == OsFamily.LINUX && display.isNullOrBlank()

    /** `[launcher, --smoke-test]`, prefixed with `xvfb-run -a` when [needsVirtualDisplay]. */
    fun smokeTestCommand(launcher: String, os: OsFamily, display: String?): List<String> {
        val command = listOf(launcher, SMOKE_TEST_OPTION)
        return if (needsVirtualDisplay(os, display)) listOf(XVFB_RUN, "-a") + command else command
    }

    /** `[launcher, --version]`; printing the version needs no display. */
    fun versionCommand(launcher: String): List<String> = listOf(launcher, VERSION_OPTION)

    /** Failure text when `xvfb-run` is needed but not on `PATH`. */
    fun xvfbMissingMessage(): String =
        "The smoke test needs a virtual X display because DISPLAY is not set, but '$XVFB_RUN' was not found on PATH. " +
            "Install it with: $XVFB_INSTALL_HINT (or set DISPLAY to a running X server)."

    /** Product name at the start of the application's `VersionLine` (independent of the jpackage app name). */
    const val VERSION_LINE_PRODUCT: String = "Dev Utils"

    /** The line `--version` must start with: `Dev Utils <App_Version> (`. */
    fun expectedVersionPrefix(appVersion: String): String = "$VERSION_LINE_PRODUCT $appVersion ("

    /** Failure text of a smoke test run, or `null` when it exited with code 0. */
    fun smokeTestFailure(command: List<String>, result: LaunchResult, timeoutSeconds: Long): String? = when (result) {
        is LaunchResult.TimedOut -> timeoutMessage("Smoke test", command, result, timeoutSeconds)
        is LaunchResult.Exited -> if (result.exitCode == 0) {
            null
        } else {
            "Smoke test failed: ${render(command)} exited with code ${result.exitCode}." + quoted(result)
        }
    }

    /**
     * Failure text of a version run, or `null` when it exited with code 0 and its first non-blank output line
     * starts with [expectedVersionPrefix].
     */
    fun versionFailure(command: List<String>, result: LaunchResult, appVersion: String, timeoutSeconds: Long): String? {
        if (result is LaunchResult.TimedOut) return timeoutMessage("Version check", command, result, timeoutSeconds)
        result as LaunchResult.Exited
        if (result.exitCode != 0) return "Version check failed: ${render(command)} exited with code ${result.exitCode}." + quoted(result)
        val expected = expectedVersionPrefix(appVersion)
        val line = result.stdout.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        return if (line != null && line.startsWith(expected)) {
            null
        } else {
            "Version check failed: ${render(command)} printed '${line ?: ""}', expected a line starting with " +
                "'$expected' (App_Version $appVersion)." + quoted(result)
        }
    }

    private fun timeoutMessage(step: String, command: List<String>, result: LaunchResult, timeoutSeconds: Long): String =
        "$step timed out: ${render(command)} did not exit within $timeoutSeconds " +
            (if (timeoutSeconds == 1L) "second" else "seconds") + " and was stopped." + quoted(result)

    /** The command as one line, each argument with spaces in single quotes. */
    fun render(command: List<String>): String =
        command.joinToString(" ") { if (it.isEmpty() || it.any(Char::isWhitespace)) "'$it'" else it }

    private fun quoted(result: LaunchResult): String = buildString {
        appendSection("standard error", result.stderr)
        appendSection("standard output", result.stdout)
    }

    private fun StringBuilder.appendSection(name: String, text: String) {
        val lines = text.trimEnd().lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            append("\n$name: (empty)")
            return
        }
        val shown = lines.takeLast(QUOTED_LINES)
        append("\n$name")
        if (shown.size < lines.size) append(" (last ${shown.size} of ${lines.size} lines)")
        append(":")
        shown.forEach { append("\n    ").append(it) }
    }
}
