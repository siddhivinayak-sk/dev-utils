package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.RequiredModules
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

/**
 * `jlinkRuntime`: builds the Bundled_Runtime (`build/runtime`) with the `jlink` of the Java 25 toolchain
 * (Requirements 1.4, 10.3).
 *
 * The image contains the Required_Module_Set and the modules they depend on (Requirement 2.1; jlink resolves the
 * dependencies itself). The default [jlinkOptions] strip debug symbols, header files, man pages, and the native
 * commands under `bin/` (Requirement 2.4). The launcher jpackage creates starts the JVM through `libjli`, so the
 * image needs no `bin/java`; the Packaging_Verifier reads the module list from `runtime/release`.
 *
 * Up-to-date inputs: [requiredModules], [jlinkOptions], the toolchain (inherited `@Nested javaLauncher`), and the
 * host `os.name`/`os.arch`. jlink refuses an existing output directory, and Gradle creates `@OutputDirectory`
 * before the action runs, so the action deletes [outputDirectory] first.
 */
@DisableCachingByDefault(
    because = "The runtime image is large and platform specific, and jlink rebuilds it in seconds from the local toolchain",
)
abstract class JlinkRuntimeTask : PackagingTask() {

    /** Modules passed to `--add-modules`; convention: [RequiredModules.load]. */
    @get:Input
    abstract val requiredModules: ListProperty<String>

    /** jlink options besides `--add-modules` and `--output`; convention: [DEFAULT_JLINK_OPTIONS]. */
    @get:Input
    abstract val jlinkOptions: ListProperty<String>

    /** The Bundled_Runtime directory; convention `build/runtime`. */
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    override fun packagingAction(context: PackagingContext) {
        val modules = requiredModules.get()
        if (modules.isEmpty()) {
            throw GradleException("The Required_Module_Set is empty; declare modules in ${RequiredModules.RESOURCE}.")
        }
        val output = outputDirectory.get().asFile
        fileSystemOperations.delete { delete(output) }

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val result = execOperations.exec {
            executable = context.tools.jlink.absolutePath
            args(jlinkArguments(modules, jlinkOptions.get(), output))
            standardOutput = stdout
            errorOutput = stderr
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            val details = (stderr.toString(Charsets.UTF_8) + stdout.toString(Charsets.UTF_8)).trim()
            throw GradleException("jlink failed with exit code ${result.exitValue}:\n$details")
        }
        stdout.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }?.let { logger.info(it) }
        logger.lifecycle(
            "jlinkRuntime: linked {} modules with {} into {}",
            modules.size, context.tools.jlink, output,
        )
    }

    companion object {
        const val TASK_NAME = "jlinkRuntime"
        const val OUTPUT_DIRECTORY = "runtime"

        /** Strip debug symbols, header files, man pages, and `bin/` commands (Requirement 2.4). */
        val DEFAULT_JLINK_OPTIONS: List<String> = listOf(
            "--strip-debug",
            "--no-header-files",
            "--no-man-pages",
            "--strip-native-commands",
        )

        /** The jlink command-line arguments: `--add-modules a,b,… <options> --output <dir>`. */
        fun jlinkArguments(modules: List<String>, options: List<String>, output: File): List<String> =
            listOf("--add-modules", modules.joinToString(",")) + options + listOf("--output", output.absolutePath)

        /** Registers [TASK_NAME] in [project]. */
        fun register(project: Project): TaskProvider<JlinkRuntimeTask> =
            PackagingPlugin.registerPackagingTask(project, TASK_NAME, JlinkRuntimeTask::class.java) {
                description = "Builds the trimmed Bundled_Runtime in build/$OUTPUT_DIRECTORY with the toolchain jlink " +
                    "and the modules in ${RequiredModules.RESOURCE}."
                requiredModules.convention(project.provider { RequiredModules.load() })
                jlinkOptions.convention(DEFAULT_JLINK_OPTIONS)
                outputDirectory.convention(project.layout.buildDirectory.dir(OUTPUT_DIRECTORY))
            }
    }
}
