package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.AppImageLayout
import com.sk.devutils.packaging.model.AppImageVerifier
import com.sk.devutils.packaging.model.LauncherVerifier
import com.sk.devutils.packaging.model.LauncherVerifier.LaunchResult
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.UntrackedTask
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * `verifyPackage`: the Packaging_Verifier for the App_Image of the Host_Platform (Requirements 14.1, 14.2,
 * 14.5–14.8). It runs three steps and fails on the first step that finds a problem:
 *
 * 1. **Contents** ([AppImageVerifier.contentProblems]): the Bundled_Runtime `release` file lists every
 *    Required_Module_Set module; the Launchers, the App_Icon_Set icon, the `legal/` notices, the single DuckDB
 *    Platform_Native_Jar (and no default or foreign DuckDB JAR) exist; and every Launcher `.cfg` class path points
 *    at existing JARs, lists the main JAR, and covers every JAR in `app/`. On Windows jpackage embeds the `.ico`
 *    images into the Launcher executables rather than copying the file, so the check is that every image of the
 *    App_Icon_Set `.ico` ([icon]) occurs byte for byte in each Launcher ([AppImageVerifier.missingIconImages]).
 *    Every problem is listed in one failure.
 * 2. **Smoke test**: the primary Launcher runs with `--smoke-test` and `DEV_UTILS_DATA_DIR` pointing at
 *    `build/tmp/verifyPackage/data` (deleted before and after). On Linux without `DISPLAY` it runs under
 *    `xvfb-run -a` (failing with the install command when `xvfb-run` is missing). On Windows the primary Launcher
 *    is a GUI-subsystem executable without a console, but a process started with redirected standard handles
 *    still writes to them and reports its exit code, so the Launcher users start is the one tested.
 * 3. **Version**: the Launcher (`dev-utils-console.exe` on Windows) runs with `--version`; its first line must
 *    start with `Dev Utils <App_Version> (` for the full App_Version including any pre-release suffix.
 *
 * Launchers are started with [ProcessBuilder] (not `ExecOperations`) so the task controls the watchdog: standard
 * output and error go to files under `build/tmp/verifyPackage`, and a run still alive after [timeoutSeconds]
 * (90) is stopped together with its descendant processes (the JVM under `xvfb-run`, `Xvfb`) and reported as a
 * timeout. Failures quote the captured standard error and output.
 *
 * The task is [UntrackedTask]: it verifies behavior (the packaged application starting on this machine), not a
 * file transformation, so it has no outputs and runs every time it is requested. Its inputs are still declared, so
 * it depends on `appImage` and stays configuration-cache compatible (no `Project` access at execution time).
 */
@UntrackedTask(because = "Verification runs the packaged Launchers; it must run every time it is requested")
abstract class VerifyPackageTask : PackagingTask() {

    /** The App_Image root (`build/jpackage/Dev Utils` or `Dev Utils.app`); from `appImage`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appImageDirectory: DirectoryProperty

    /** jpackage `--name` of the App_Image (`jpackageAppName`). */
    @get:Input
    abstract val appName: Property<String>

    /** Name of the Windows console Launcher; from `appImage`. */
    @get:Input
    abstract val consoleLauncherName: Property<String>

    /** File name of the plain JAR that must be on the class path; from `appImage`. */
    @get:Input
    abstract val mainJarName: Property<String>

    /** Main class every Launcher `.cfg` must name; from `appImage`. */
    @get:Input
    abstract val mainClass: Property<String>

    /** The Required_Module_Set; from `jlinkRuntime`. */
    @get:Input
    abstract val requiredModules: ListProperty<String>

    /** The App_Icon_Set icon of the Host_Platform given to jpackage; used for the Windows embedded-icon check. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val icon: RegularFileProperty

    /** Seconds each Launcher run may take before it is stopped; convention [LauncherVerifier.DEFAULT_TIMEOUT_SECONDS]. */
    @get:Input
    abstract val timeoutSeconds: Property<Long>

    /** The `DISPLAY` environment variable; when unset on Linux the smoke test runs under `xvfb-run`. */
    @get:Internal
    abstract val display: Property<String>

    override fun packagingAction(context: PackagingContext) {
        val platform = context.hostPlatform
        val os = platform.os
        val image = appImageDirectory.get().asFile
        val appVersion = context.appVersion.toString()

        verifyContents(image, platform)
        logger.lifecycle("verifyPackage: contents of {} match the App_Image contract", image)

        val timeout = timeoutSeconds.get()
        val work = temporaryDir
        val dataDirectory = work.resolve(DATA_DIRECTORY)
        val smokeCommand = LauncherVerifier.smokeTestCommand(
            image.resolve(LauncherVerifier.smokeTestLauncher(appName.get(), os)).absolutePath,
            os,
            display.orNull,
        )
        if (smokeCommand.first() == LauncherVerifier.XVFB_RUN) requireXvfbRun()
        dataDirectory.deleteRecursively()
        dataDirectory.mkdirs()
        try {
            val result = LauncherProcess.run(
                smokeCommand, work, mapOf(LauncherVerifier.DATA_DIR_ENV to dataDirectory.absolutePath), work, "smoke-test", timeout,
            )
            LauncherVerifier.smokeTestFailure(smokeCommand, result, timeout)?.let { throw GradleException(it) }
        } finally {
            if (!dataDirectory.deleteRecursively()) logger.warn("verifyPackage: could not delete {}", dataDirectory)
        }
        logger.lifecycle("verifyPackage: smoke test passed ({})", LauncherVerifier.render(smokeCommand))

        val versionCommand = LauncherVerifier.versionCommand(
            image.resolve(LauncherVerifier.versionLauncher(appName.get(), consoleLauncherName.get(), os)).absolutePath,
        )
        val versionResult = LauncherProcess.run(versionCommand, work, emptyMap(), work, "version", timeout)
        LauncherVerifier.versionFailure(versionCommand, versionResult, appVersion, timeout)?.let { throw GradleException(it) }
        logger.lifecycle("verifyPackage: {} reports {}", LauncherVerifier.render(versionCommand), versionResult.stdout.trim().lines().first())
    }

    private fun verifyContents(image: File, platform: TargetPlatform) {
        val os = platform.os
        if (!image.isDirectory) throw GradleException("The App_Image $image does not exist; run ${AppImageTask.TASK_NAME} first.")
        val expectations = AppImageVerifier.Expectations(
            os = os,
            appName = appName.get(),
            consoleLauncherName = consoleLauncherName.get(),
            mainJarName = mainJarName.get(),
            mainClass = mainClass.get(),
            requiredModules = requiredModules.get(),
            duckdbClassifier = TargetPlatform.duckdbClassifier.getValue(platform),
        )
        val files = relativeFiles(image)
        val problems = AppImageVerifier.contentProblems(expectations, files) { path ->
            runCatching { image.resolve(path).readText(Charsets.UTF_8) }.getOrNull()
        }.toMutableList()
        if (os == OsFamily.WINDOWS) problems += windowsIconProblems(image, files, expectations)
        if (problems.isNotEmpty()) throw GradleException(AppImageVerifier.failureMessage(image.absolutePath, problems))
    }

    private fun windowsIconProblems(image: File, files: Set<String>, expectations: AppImageVerifier.Expectations): List<String> {
        val ico = icon.get().asFile
        val images = try {
            AppImageVerifier.icoImages(ico.readBytes())
        } catch (e: IllegalArgumentException) {
            return listOf("App_Icon_Set icon '$ico' cannot be read: ${e.message}")
        }
        return AppImageLayout.launcherNames(expectations.appName, expectations.consoleLauncherName, OsFamily.WINDOWS)
            .map { AppImageLayout.launcherPath(it, OsFamily.WINDOWS) }
            .filter { it in files }
            .mapNotNull { launcher ->
                val missing = AppImageVerifier.missingIconImages(image.resolve(launcher).readBytes(), images)
                missing.takeIf { it.isNotEmpty() }?.let {
                    "Launcher '$launcher' does not embed the App_Icon_Set icon '${ico.name}' " +
                        "(${it.size} of ${images.size} icon images missing)."
                }
            }
    }

    private fun requireXvfbRun() {
        val searchPath = ToolProbe.hostSearchPath(OsFamily.LINUX, System.getenv(), System.getProperty("user.home"))
        if (searchPath.find(LauncherVerifier.XVFB_RUN) == null) throw GradleException(LauncherVerifier.xvfbMissingMessage())
    }

    companion object {
        const val TASK_NAME = "verifyPackage"

        /** User_Data_Directory of the smoke test, under the task's temporary directory. */
        const val DATA_DIRECTORY = "data"

        /** Regular files below [root] as `/`-separated relative paths. */
        fun relativeFiles(root: File): Set<String> =
            root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet()

        /** Registers [TASK_NAME] in [project] over the App_Image of [appImage]. */
        fun register(
            project: Project,
            appImage: TaskProvider<AppImageTask>,
            jlinkRuntime: TaskProvider<JlinkRuntimeTask>,
            extension: PackagingExtension,
        ): TaskProvider<VerifyPackageTask> =
            PackagingPlugin.registerPackagingTask(project, TASK_NAME, VerifyPackageTask::class.java) {
                description = "Verifies the App_Image: runtime modules, contents, class path, a --smoke-test run, " +
                    "and the --version output."
                dependsOn(appImage)
                appImageDirectory.convention(appImage.flatMap { it.appImageDirectory })
                appName.convention(extension.metadata.appName)
                consoleLauncherName.convention(appImage.flatMap { it.consoleLauncherName })
                mainJarName.convention(appImage.flatMap { it.mainJarName })
                mainClass.convention(appImage.flatMap { it.mainClass })
                requiredModules.convention(jlinkRuntime.flatMap { it.requiredModules })
                icon.convention(appImage.flatMap { it.icon })
                timeoutSeconds.convention(LauncherVerifier.DEFAULT_TIMEOUT_SECONDS)
                display.convention(project.providers.environmentVariable("DISPLAY"))
            }
    }
}

/**
 * Runs one Launcher with a watchdog. Standard output and error go to `<name>.stdout.txt` / `<name>.stderr.txt` in
 * the output directory and standard input is closed. When the process is still alive after the timeout, it and
 * all its descendants are killed and the result is [LaunchResult.TimedOut].
 */
internal object LauncherProcess {

    /** Seconds to wait for a killed process to disappear. */
    private const val KILL_WAIT_SECONDS = 10L

    fun run(
        command: List<String>,
        workingDirectory: File,
        environment: Map<String, String>,
        outputDirectory: File,
        name: String,
        timeoutSeconds: Long,
    ): LaunchResult {
        outputDirectory.mkdirs()
        val stdout = outputDirectory.resolve("$name.stdout.txt")
        val stderr = outputDirectory.resolve("$name.stderr.txt")
        val builder = ProcessBuilder(command)
            .directory(workingDirectory)
            .redirectOutput(stdout)
            .redirectError(stderr)
        builder.environment().putAll(environment)
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw GradleException("Cannot start ${LauncherVerifier.render(command)}: ${e.message}", e)
        }
        try {
            process.outputStream.close()
            val exited = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!exited) {
                stop(process)
                return LaunchResult.TimedOut(read(stdout), read(stderr))
            }
            return LaunchResult.Exited(process.exitValue(), read(stdout), read(stderr))
        } finally {
            if (process.isAlive) stop(process)
        }
    }

    /** Kills the descendants first (they are re-parented once [process] dies), then [process]. */
    private fun stop(process: Process) {
        val descendants = process.descendants().toList()
        descendants.forEach { it.destroyForcibly() }
        process.destroyForcibly()
        process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS)
        descendants.forEach { it.onExit().completeOnTimeout(it, KILL_WAIT_SECONDS, TimeUnit.SECONDS).join() }
    }

    private fun read(file: File): String = if (file.isFile) file.readText(Charsets.UTF_8) else ""
}
