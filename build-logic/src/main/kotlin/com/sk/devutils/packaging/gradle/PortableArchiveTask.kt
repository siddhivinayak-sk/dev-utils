package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.EnvironmentReader
import com.sk.devutils.packaging.model.OsFamily
import com.sk.devutils.packaging.model.PortableArchiveLayout
import com.sk.devutils.packaging.model.SemanticVersion
import com.sk.devutils.packaging.model.SigningConfiguration
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCopyDetails
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.bundling.Compression
import org.gradle.api.tasks.bundling.Tar
import org.gradle.api.tasks.bundling.Zip

/**
 * `portableArchive`: archives the App_Image into `build/dist/<Artifact_Name>` (Requirements 3.1–3.6, 10.2, 11.1).
 *
 * The task is Gradle's own [Zip] (Windows and macOS) or [Tar] with gzip compression (Linux), so Gradle handles
 * the archive formats, long tar names, reproducible entry order and timestamps, up-to-date checks, and the
 * configuration cache. The layout and the executable rules come from [PortableArchiveLayout]:
 *
 * - the App_Image goes under one top-level directory named after the Artifact_Name without its extension, with
 *   the `.app` bundle inside it on macOS;
 * - file-system permissions are kept ([AbstractArchiveTask.useFileSystemPermissions]; Windows reports `0644`
 *   for files), and [ExecutableMode] forces `0755` on the Launchers, `<runtime>/bin/` files, and
 *   `<runtime>/lib/jspawnhelper`, so the bits are right even when the archive is built on Windows.
 *
 * The archive type is chosen at configuration time from the JVM `os.name`/`os.arch`, which the configuration
 * cache records as inputs. The archive name, the root directory, and the App_Image source stay lazy providers.
 * Because the task is not a [PackagingTask], [ValidateHostAndVersion] runs first and fails with the same
 * unsupported-host and `VersionMapper` messages; `appImage`, which the task depends on, checks the same values.
 *
 * Signing: the secret-free signing state is an input, [UnsignedNotice] prints the unsigned notice once per build,
 * and on macOS with a Signing_Configuration [DittoArchive] rewrites the zip with `ditto` so the signed `.app`
 * keeps its symbolic links and extended attributes.
 */
object PortableArchiveTask {
    const val TASK_NAME = "portableArchive"

    /** Directory of every Distribution_Artifact, relative to the build directory (Requirement 10.2). */
    const val OUTPUT_DIRECTORY = "dist"

    /** Archive name used while the host or App_Version is invalid; the task fails before writing it. */
    const val INVALID_ARCHIVE_NAME = "dev-utils-invalid-portable-archive.zip"

    /** Host_Platform and App_Version, or `null` when either is invalid. */
    private fun coordinates(appVersion: String, osName: String, osArch: String): Pair<SemanticVersion, TargetPlatform>? {
        val platform = TargetPlatform.detect(osName, osArch) ?: return null
        val version = PackagingPreconditions.mappedVersion(appVersion).getOrNull()?.version ?: return null
        return version to platform
    }

    /** The Artifact_Name of the Portable_Archive, or [INVALID_ARCHIVE_NAME]. */
    fun archiveFileName(appVersion: String, osName: String, osArch: String): String =
        coordinates(appVersion, osName, osArch)
            ?.let { (version, platform) -> PortableArchiveLayout.archiveFileName(version, platform) }
            ?: INVALID_ARCHIVE_NAME

    /** Path of the App_Image root inside the archive (see [PortableArchiveLayout.appImagePath]). */
    fun appImagePath(appVersion: String, osName: String, osArch: String, appName: String): String =
        coordinates(appVersion, osName, osArch)
            ?.let { (version, platform) -> PortableArchiveLayout.appImagePath(version, platform, appName) }
            ?: INVALID_ARCHIVE_NAME.removeSuffix(".zip")

    /** Registers [TASK_NAME] in [project] over the App_Image of [appImage]. */
    fun register(
        project: Project,
        appImage: TaskProvider<AppImageTask>,
        extension: PackagingExtension,
    ): TaskProvider<out AbstractArchiveTask> {
        val providers = project.providers
        val osName = HostPlatformProperties.osName(providers)
        val osArch = HostPlatformProperties.osArch(providers)
        val hostOs = TargetPlatform.detect(osName.get(), osArch.get())?.os
        val type = if (hostOs == OsFamily.LINUX) Tar::class.java else Zip::class.java

        val appVersion = extension.appVersion
        val inputs = appVersion.zip(osName.zip(osArch) { name, arch -> name to arch }) { version, (name, arch) ->
            Triple(version, name, arch)
        }
        val fileName = inputs.map { (version, name, arch) -> archiveFileName(version, name, arch) }
        val imagePath = inputs.zip(extension.metadata.appName) { (version, name, arch), appName ->
            appImagePath(version, name, arch, appName)
        }

        return project.tasks.register(TASK_NAME, type) {
            group = PackagingPlugin.TASK_GROUP
            description = "Archives the App_Image into build/$OUTPUT_DIRECTORY as a zip (Windows, macOS) or " +
                "tar.gz (Linux) Portable_Archive with one top-level directory."
            dependsOn(appImage)
            destinationDirectory.convention(project.layout.buildDirectory.dir(OUTPUT_DIRECTORY))
            archiveFileName.convention(fileName)
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
            useFileSystemPermissions()
            if (this is Tar) compression = Compression.GZIP
            from(appImage.flatMap { it.appImageDirectory }) {
                into(imagePath)
                eachFile(ExecutableMode(hostOs))
            }
            doFirst(ValidateHostAndVersion(appVersion, osName, osArch))

            val notice = SigningNoticeService.register(project)
            usesService(notice)
            this.inputs.property("signingState", SigningStateValueSource.provider(project))
            doFirst(UnsignedNotice(notice, hostOs))
            if (hostOs == OsFamily.MACOS) doLast(DittoArchive(appImage.flatMap { it.appImageDirectory }, imagePath))
        }
    }

    /** Prints the unsigned notice (once per build) when signing is off for the host. */
    class UnsignedNotice(
        private val notice: Provider<SigningNoticeService>,
        private val os: OsFamily?,
    ) : Action<Task> {
        override fun execute(task: Task) {
            val host = os ?: return
            val configuration = SigningConfiguration.fromEnvironment(EnvironmentReader.SYSTEM)
            if (!configuration.isEnabledFor(host)) notice.get().printOnce(task.logger, configuration.unsignedNotice(host))
        }
    }

    /**
     * On macOS with a Signing_Configuration, replaces the Gradle zip with one written by `ditto -c -k
     * --sequesterRsrc --keepParent`. Gradle's zip follows symbolic links and drops extended attributes, which
     * would break the signature seal of the `.app`; `ditto` keeps links, attributes, and executable bits. The
     * layout (one top-level directory holding `<appName>.app`) is the same as the Gradle zip.
     */
    class DittoArchive(
        private val appImage: Provider<Directory>,
        private val imagePath: Provider<String>,
    ) : Action<Task> {
        override fun execute(task: Task) {
            val configuration = SigningConfiguration.fromEnvironment(EnvironmentReader.SYSTEM)
            if (configuration.mac == null) return
            val archive = (task as AbstractArchiveTask).archiveFile.get().asFile
            val staging = task.temporaryDir.resolve("ditto")
            staging.deleteRecursively()
            val path = imagePath.get()
            val topDirectory = staging.resolve(path.substringBefore('/'))
            val runner = SigningToolRunner(configuration::redact)
            runner.run("ditto", "ditto", listOf(appImage.get().asFile.absolutePath, staging.resolve(path).absolutePath))
            archive.delete()
            runner.run("ditto", "ditto", listOf("-c", "-k", "--sequesterRsrc", "--keepParent", topDirectory.absolutePath, archive.absolutePath))
            staging.deleteRecursively()
            task.logger.lifecycle("{}: wrote the signed App_Image with ditto into {}", task.name, archive)
        }
    }

    /** Sets [PortableArchiveLayout.EXECUTABLE_MODE] on the App_Image files that must be executable. */
    class ExecutableMode(private val os: OsFamily?) : Action<FileCopyDetails> {
        override fun execute(details: FileCopyDetails) {
            val host = os ?: return
            if (PortableArchiveLayout.isExecutable(details.relativeSourcePath.pathString, host)) {
                details.permissions { unix(PortableArchiveLayout.EXECUTABLE_MODE) }
            }
        }
    }

    /** Fails with the unsupported-host or `VersionMapper` message before anything is written. */
    class ValidateHostAndVersion(
        private val appVersion: Provider<String>,
        private val osName: Provider<String>,
        private val osArch: Provider<String>,
    ) : Action<Task> {
        override fun execute(task: Task) {
            PackagingPreconditions.hostPlatform(osName.get(), osArch.get()).orFail()
            PackagingPreconditions.mappedVersion(appVersion.get()).orFail()
        }

        private fun <T> Result<T>.orFail(): T = getOrElse { throw GradleException(it.message ?: it.toString()) }
    }
}
