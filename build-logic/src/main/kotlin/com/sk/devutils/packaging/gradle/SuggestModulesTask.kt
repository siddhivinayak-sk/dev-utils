package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ModuleSuggestions
import com.sk.devutils.packaging.model.RequiredModules
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * `suggestModules`: runs the toolchain's `jdeps --print-module-deps --ignore-missing-deps --multi-release <n>`
 * over every JAR in the `prepareAppClasspath` output, prints the Java platform modules the class path references,
 * and compares them with the Required_Module_Set (Requirement 2.3).
 *
 * The report is also written to `build/reports/suggest-modules.txt`. The task is a diagnostic and never
 * up to date. It does not fail when modules are missing from the Required_Module_Set; it highlights them.
 */
@DisableCachingByDefault(because = "Diagnostic task that prints the jdeps module analysis")
abstract class SuggestModulesTask : PackagingTask() {

    /** The jpackage input directory produced by `prepareAppClasspath`. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val classpathDirectory: DirectoryProperty

    /** The Required_Module_Set; convention: [RequiredModules.load]. */
    @get:Input
    abstract val requiredModules: ListProperty<String>

    /** `--multi-release` version for jdeps; convention: `jdkToolchainVersion`. */
    @get:Input
    abstract val multiReleaseVersion: Property<Int>

    /**
     * File-name prefixes of JARs that jdeps cannot analyse and that are therefore left out of the analysis.
     * `jaxb-api` (JAXB reference implementation pulled in by veraPDF) ships a `module-info` that requires the
     * JDK 8 module `java.activation`, which makes jdeps abort with "Module java.activation not found". The
     * JAR is still packaged; the modules it needs (`java.xml`, `java.desktop`, `java.logging`) are in the
     * Required_Module_Set.
     */
    @get:Input
    abstract val excludedJarPrefixes: ListProperty<String>

    /** Report file; convention `build/reports/suggest-modules.txt`. */
    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    override fun packagingAction(context: PackagingContext) {
        val directory = classpathDirectory.get().asFile
        val jars = directory.listFiles { file -> file.isFile && file.name.endsWith(".jar") }.orEmpty()
            .filterNot { jar -> excludedJarPrefixes.get().any { jar.name.startsWith(it) } }
            .sortedBy { it.name }
        if (jars.isEmpty()) throw GradleException("No JAR files found in $directory; run prepareAppClasspath first.")

        val detected = ModuleSuggestions.parseJdepsOutput(runJdeps(context.tools.jdeps, directory, jars))
        val suggestion = ModuleSuggestions.compare(detected, requiredModules.get())
        val lines = ModuleSuggestions.report(suggestion)

        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(lines.joinToString(System.lineSeparator(), postfix = System.lineSeparator()))

        logger.lifecycle("jdeps analysed {} JARs in {}", jars.size, directory)
        lines.forEach { if (it.startsWith("WARNING") || it.startsWith("  + ")) logger.warn(it) else logger.lifecycle(it) }
        logger.lifecycle("Report written to {}", report)
    }

    /**
     * Runs jdeps in [directory] with bare JAR names, which keeps the command line short (jdeps does not expand
     * `@argfiles`). Every JAR is analysed and also on `--class-path`, so references between them resolve.
     */
    private fun runJdeps(jdeps: File, directory: File, jars: List<File>): String {
        val names = jars.map { it.name }
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val result = execOperations.exec {
            workingDir = directory
            executable = jdeps.absolutePath
            args(
                "--print-module-deps",
                "--ignore-missing-deps",
                "--multi-release", multiReleaseVersion.get().toString(),
                "--class-path", names.joinToString(File.pathSeparator),
            )
            args(names)
            standardOutput = stdout
            errorOutput = stderr
            isIgnoreExitValue = true
        }
        val out = stdout.toString(Charsets.UTF_8)
        if (result.exitValue != 0) {
            val details = stderr.toString(Charsets.UTF_8).ifBlank { out }.trim()
            throw GradleException("jdeps failed with exit code ${result.exitValue}:\n$details")
        }
        return out
    }

    companion object {
        const val TASK_NAME = "suggestModules"
        const val REPORT_PATH = "reports/suggest-modules.txt"

        /** Registers [TASK_NAME] in [project], analysing the output of [appClasspath]. */
        fun register(
            project: Project,
            appClasspath: TaskProvider<AppClasspathTask>,
            extension: PackagingExtension,
        ): TaskProvider<SuggestModulesTask> =
            PackagingPlugin.registerPackagingTask(project, TASK_NAME, SuggestModulesTask::class.java) {
                description = "Runs jdeps over the app class path and compares the detected Java modules with " +
                    "${RequiredModules.RESOURCE}."
                classpathDirectory.convention(appClasspath.flatMap { it.outputDirectory })
                requiredModules.convention(project.provider { RequiredModules.load() })
                multiReleaseVersion.convention(extension.jdkToolchainVersion)
                excludedJarPrefixes.convention(listOf("jaxb-api-"))
                reportFile.convention(project.layout.buildDirectory.file(REPORT_PATH))
            }
    }
}
