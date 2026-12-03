package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.NativeLibraries
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.attributes.Bundling
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.jvm.tasks.Jar
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject

/**
 * `prepareAppClasspath`: assembles the jpackage input directory (`build/jpackage-input`) from the `:dev-utils`
 * plain JAR and its `runtimeClasspath`, with the DuckDB JDBC driver replaced by the Platform_Native_Jar of the
 * Host_Platform (Requirements 1.5, 8.1, 8.3).
 *
 * Every `org.duckdb:duckdb_jdbc` artifact is removed from the runtime class path by component identity, and the
 * classifier JAR `org.duckdb:duckdb_jdbc:<duckdbVersion>:<classifier>` is resolved through a detached,
 * non-transitive configuration whose single dependency is derived lazily from [hostOsName]/[hostOsArch]. The
 * classifier JAR is resolved leniently, so a missing JAR fails the task with the Requirement 8.4 message instead of
 * a generic resolution error; an unsupported host yields no dependency and fails with the unsupported-host message.
 *
 * The task also checks that webp-imageio carries a `native/<Os>/<arch>/` entry for the Host_Platform. The output
 * directory is synchronised, so stale JARs from earlier runs are removed.
 *
 * With a macOS Signing_Configuration, every macOS Native_Library inside the copied JARs is signed with the
 * Developer ID Application identity and the hardened runtime, and the JARs are repacked in place, so the
 * App_Image built from this directory passes notarization (Requirement 8.7, [CodeSigner.signNativeLibrariesInJars]).
 */
@DisableCachingByDefault(because = "Copies JAR files; restoring them from the build cache is not faster than copying")
abstract class AppClasspathTask : PackagingTask(), UsesSigning {

    /** The `:dev-utils` plain JAR (`-plain` classifier); jpackage's `--main-jar`. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val applicationJar: RegularFileProperty

    /** The `runtimeClasspath` JARs without any `org.duckdb:duckdb_jdbc` artifact, in class-path order. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val dependencyJars: ConfigurableFileCollection

    /** `group:module:version` of each DuckDB artifact removed from `runtimeClasspath` (expected: one). */
    @get:Input
    abstract val excludedDuckdbCoordinates: ListProperty<String>

    /** DuckDB version of the Platform_Native_Jar (`duckdbVersion`). */
    @get:Input
    abstract val duckdbVersion: Property<String>

    /** The resolved DuckDB Platform_Native_Jar of the host; empty when it cannot be resolved. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val duckdbPlatformJar: ConfigurableFileCollection

    /** The webp-imageio JAR from `runtimeClasspath`; empty when the dependency is absent. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val webpImageioJar: ConfigurableFileCollection

    /** `group:module:version` of webp-imageio on `runtimeClasspath`; empty when absent. */
    @get:Input
    abstract val webpImageioCoordinates: ListProperty<String>

    /** Directory with the splash images (`splash.png`, `splash@2x.png`) copied next to the JARs; skipped when unset. */
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val splashImageDirectory: DirectoryProperty

    /** The jpackage `--input` directory; convention `build/jpackage-input`. */
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    /** File name of [applicationJar] inside [outputDirectory], for jpackage `--main-jar`. */
    @get:Internal
    val mainJarName: Provider<String> get() = applicationJar.locationOnly.map { it.asFile.name }

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    override fun packagingAction(context: PackagingContext) {
        val platform = context.hostPlatform
        val version = duckdbVersion.get()
        checkDuckdbVersion(version)
        val platformJars = duckdbPlatformJar.files
        if (platformJars.size != 1) {
            throw GradleException(NativeLibraries.duckdbPlatformJarMissingMessage(version, platform, platformJars.size))
        }
        checkWebpImageio(platform)
        val signing = resolveSigning(platform.os, announceUnsigned = false)

        fileSystemOperations.sync {
            duplicatesStrategy = DuplicatesStrategy.FAIL
            from(applicationJar)
            from(dependencyJars)
            from(platformJars)
            splashImageDirectory.orNull?.let { from(it) }
            into(outputDirectory)
        }
        if (platform.os == OsFamily.MACOS && signing.mac != null) {
            val jars = outputDirectory.get().asFile.listFiles { file -> file.isFile && file.name.endsWith(".jar") }.orEmpty().sortedBy { it.name }
            val signed = CodeSigner(signing, logger).signNativeLibrariesInJars(jars, temporaryDir)
            logger.lifecycle("prepareAppClasspath: signed {} Native_Libraries inside the class-path JARs", signed)
        }
        logger.info(
            "prepareAppClasspath: replaced {} with {} for {} in {}",
            excludedDuckdbCoordinates.get(), platformJars.single().name, platform.token,
            outputDirectory.get().asFile,
        )
    }

    private fun checkDuckdbVersion(platformJarVersion: String) {
        val resolvedVersions = excludedDuckdbCoordinates.get().map { it.substringAfterLast(':') }.distinct()
        if (resolvedVersions.any { it != platformJarVersion }) {
            throw GradleException(NativeLibraries.duckdbVersionMismatchMessage(resolvedVersions, platformJarVersion))
        }
    }

    private fun checkWebpImageio(platform: TargetPlatform) {
        val jars = webpImageioJar.files
        if (jars.isEmpty()) {
            logger.info("prepareAppClasspath: {} is not on runtimeClasspath; skipping its native check", NativeLibraries.WEBP_IMAGEIO_NAME)
            return
        }
        val version = webpImageioCoordinates.get().firstOrNull()?.substringAfterLast(':') ?: "unknown"
        jars.forEach { jar ->
            if (!NativeLibraries.hasWebpImageioNative(entryNames(jar), platform)) {
                throw GradleException(NativeLibraries.webpImageioMissingMessage(version, platform, jar.name))
            }
        }
    }

    private fun entryNames(jar: File): List<String> =
        ZipFile(jar).use { zip -> zip.entries().asSequence().map { it.name }.toList() }

    companion object {
        const val TASK_NAME = "prepareAppClasspath"
        const val OUTPUT_DIRECTORY = "jpackage-input"
        const val DUCKDB_VERSION_PROPERTY = "duckdbVersion"

        /** Registers [TASK_NAME] in [project]; call once the `java` plugin is applied. */
        fun register(project: Project, splashImage: TaskProvider<GenerateSplashImageTask>): TaskProvider<AppClasspathTask> =
            PackagingPlugin.registerPackagingTask(project, TASK_NAME, AppClasspathTask::class.java) {
                description = "Copies the plain JAR and runtimeClasspath into build/$OUTPUT_DIRECTORY, " +
                    "substituting the DuckDB Platform_Native_Jar of the host platform."
                val runtimeClasspath = project.configurations.getByName(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME)

                applicationJar.convention(
                    project.tasks.named(JavaPlugin.JAR_TASK_NAME, Jar::class.java).flatMap { it.archiveFile },
                )
                dependencyJars.from(runtimeClasspath.filesWhere { !it.isDuckdb() })
                excludedDuckdbCoordinates.convention(runtimeClasspath.coordinatesWhere { it.isDuckdb() })
                webpImageioJar.from(runtimeClasspath.filesWhere { it.isWebpImageio() })
                webpImageioCoordinates.convention(runtimeClasspath.coordinatesWhere { it.isWebpImageio() })
                duckdbVersion.convention(project.providers.gradleProperty(DUCKDB_VERSION_PROPERTY))
                duckdbPlatformJar.from(duckdbPlatformJarFiles(project))
                splashImageDirectory.convention(splashImage.flatMap { it.outputDirectory })
                outputDirectory.convention(project.layout.buildDirectory.dir(OUTPUT_DIRECTORY))
            }

        /**
         * Detached, non-transitive configuration holding only the Platform_Native_Jar of the host. The dependency
         * is added lazily from the task's host and version properties, so nothing resolves until the task's inputs
         * are fingerprinted, and an unsupported host contributes no dependency.
         */
        private fun AppClasspathTask.duckdbPlatformJarFiles(project: Project) =
            project.configurations.detachedConfiguration().apply {
                isTransitive = false
                attributes {
                    attribute(Usage.USAGE_ATTRIBUTE, project.objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
                    attribute(Category.CATEGORY_ATTRIBUTE, project.objects.named(Category::class.java, Category.LIBRARY))
                    attribute(
                        LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                        project.objects.named(LibraryElements::class.java, LibraryElements.JAR),
                    )
                    attribute(Bundling.BUNDLING_ATTRIBUTE, project.objects.named(Bundling::class.java, Bundling.EXTERNAL))
                }
                val dependencyFactory = project.dependencies
                dependencies.addAllLater(
                    hostOsName.zip(hostOsArch) { osName, osArch -> listOfNotNull(TargetPlatform.detect(osName, osArch)) }
                        .zip(duckdbVersion) { platforms, version ->
                            platforms.map { dependencyFactory.create(NativeLibraries.duckdbPlatformNotation(version, it)) }
                        },
                )
            }.incoming.artifactView { isLenient = true }.files

        private fun Configuration.filesWhere(filter: (ComponentIdentifier) -> Boolean) =
            incoming.artifactView { componentFilter(filter) }.files

        private fun Configuration.coordinatesWhere(filter: (ComponentIdentifier) -> Boolean): Provider<List<String>> =
            incoming.artifactView { componentFilter(filter) }.artifacts.resolvedArtifacts.map { artifacts ->
                artifacts.mapNotNull { it.moduleCoordinates() }.distinct()
            }

        private fun ResolvedArtifactResult.moduleCoordinates(): String? =
            (id.componentIdentifier as? ModuleComponentIdentifier)?.let { "${it.group}:${it.module}:${it.version}" }

        private fun ComponentIdentifier.isDuckdb(): Boolean =
            this is ModuleComponentIdentifier && NativeLibraries.isDuckdb(group, module)

        private fun ComponentIdentifier.isWebpImageio(): Boolean =
            this is ModuleComponentIdentifier && NativeLibraries.isWebpImageio(group, module)
    }
}
