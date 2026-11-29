package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ArtifactNamer
import com.sk.devutils.packaging.model.ChecksumEntry
import com.sk.devutils.packaging.model.ChecksumFile
import com.sk.devutils.packaging.model.InstallerFormat
import com.sk.devutils.packaging.model.PortableArchiveLayout
import com.sk.devutils.packaging.model.SemanticVersion
import com.sk.devutils.packaging.model.TargetPlatform
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

/**
 * `checksums`: writes `build/dist/dev-utils-<App_Version>-<Target_Platform>.sha256` listing the SHA-256 digest of
 * every Distribution_Artifact of the Host_Platform (Requirements 10.1, 10.2, 11.4, 11.8).
 *
 * Inputs are the expected Distribution_Artifact paths in `build/dist` for this App_Version and Host_Platform
 * (the Portable_Archive and the two Native_Installers, see [artifactFileNames]), not a glob of the directory and
 * not the producing tasks' outputs:
 *
 * - The paths are plain files under the build directory, so no task dependency is inferred. Running only
 *   `portableArchive` then `checksums` hashes the archive without forcing the installer tasks to run, and
 *   `packageAll` runs `checksums` as a finalizer after whatever it built (`mustRunAfter` orders it after the
 *   producing tasks when they are in the graph, which also satisfies Gradle's producer/consumer validation).
 * - Stale artifacts of other versions or platforms and the `.sha256` output itself are never inputs.
 * - Missing paths are fingerprinted as absent, so the task is up to date on a rerun and runs again when an
 *   artifact appears, changes, or disappears. File names are relative (`NAME_ONLY`) like the Checksum_File.
 * - The inputs are a file collection and three strings, so the task is configuration-cache compatible.
 *
 * At execution the existing candidates are filtered again with [isHostArtifact] ([ArtifactNamer.parse] must give
 * the App_Version, the Host_Platform, and a host format), sorted by file name, and hashed with a streaming
 * [MessageDigest]. Entries use bare file names, so `sha256sum -c`, `shasum -a 256 -c`, and `Get-FileHash` work
 * from `build/dist`. The task fails when no Distribution_Artifact exists.
 */
@DisableCachingByDefault(because = "Hashing the artifacts is cheaper than storing and loading a cache entry")
abstract class ChecksumTask : DefaultTask() {

    /** App_Version; convention: `packaging.appVersion`. */
    @get:Input
    abstract val appVersion: Property<String>

    /** JVM `os.name` of the host. */
    @get:Input
    abstract val hostOsName: Property<String>

    /** JVM `os.arch` of the host. */
    @get:Input
    abstract val hostOsArch: Property<String>

    /** Candidate Distribution_Artifact files; those that do not exist are skipped. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifacts: ConfigurableFileCollection

    /** The Checksum_File `build/dist/<ArtifactNamer.checksumFileName>`. */
    @get:OutputFile
    abstract val checksumFile: RegularFileProperty

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun writeChecksums() {
        val platform = PackagingPreconditions.hostPlatform(hostOsName.get(), hostOsArch.get()).orFail()
        val version = PackagingPreconditions.mappedVersion(appVersion.get()).orFail().version
        val target = checksumFile.get().asFile
        val expectedName = ArtifactNamer.checksumFileName(version, platform)
        check(target.name == expectedName) { "Checksum file ${target.name} does not match $expectedName" }

        val selected = selectArtifacts(artifacts.files, version, platform)
        if (selected.isEmpty()) {
            throw GradleException(
                "No Distribution_Artifacts of Dev Utils $version for ${platform.token} found in ${target.parentFile}. " +
                    "Expected at least one of ${artifactFileNames(version, platform).joinToString(", ")}. " +
                    "Run $PACKAGE_ALL_TASK_NAME, ${PortableArchiveTask.TASK_NAME}, or " +
                    "${NativeInstallerTask.LIFECYCLE_TASK_NAME} first.",
            )
        }
        val entries = selected.map { ChecksumEntry(sha256Hex(it), it.name) }
        target.parentFile.mkdirs()
        target.writeText(ChecksumFile.write(entries), Charsets.UTF_8)
        logger.lifecycle("{}: wrote {} for {}", name, target, entries.joinToString(", ") { it.artifactName })
    }

    private fun <T> Result<T>.orFail(): T = getOrElse { throw GradleException(it.message ?: it.toString()) }

    companion object {
        const val TASK_NAME = "checksums"
        const val PACKAGE_ALL_TASK_NAME = "packageAll"

        /** Name of the Checksum_File while the host or App_Version is invalid; the task fails before writing it. */
        const val INVALID_CHECKSUM_FILE_NAME = "dev-utils-invalid.sha256"

        /** Read buffer for [sha256Hex]; artifacts are 100 MB and more, so they are streamed. */
        private const val BUFFER_SIZE = 1 shl 16

        /** The Distribution_Artifact formats built on [platform]: the Portable_Archive and the Native_Installers. */
        fun artifactFormats(platform: TargetPlatform): List<InstallerFormat> =
            listOf(PortableArchiveLayout.format(platform.os)) + NativeInstallerTask.installerFormats(platform.os)

        /** The Artifact_Names of every Distribution_Artifact of [version] on [platform], sorted. */
        fun artifactFileNames(version: SemanticVersion, platform: TargetPlatform): List<String> =
            artifactFormats(platform).map { ArtifactNamer.name(version, platform, it) }.sorted()

        /** Whether [fileName] is a Distribution_Artifact of [version] on [platform]. */
        fun isHostArtifact(fileName: String, version: SemanticVersion, platform: TargetPlatform): Boolean {
            val coordinates = ArtifactNamer.parse(fileName) ?: return false
            return coordinates.version == version &&
                coordinates.platform == platform &&
                coordinates.format in artifactFormats(platform)
        }

        /** The existing regular files of [candidates] that are Distribution_Artifacts of [version], sorted by name. */
        fun selectArtifacts(candidates: Iterable<File>, version: SemanticVersion, platform: TargetPlatform): List<File> =
            candidates.filter { it.isFile && isHostArtifact(it.name, version, platform) }
                .distinctBy { it.name }
                .sortedBy { it.name }

        /** Lowercase hexadecimal SHA-256 digest of [file], read in [BUFFER_SIZE] chunks. */
        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return HexFormat.of().formatHex(digest.digest())
        }

        /** Host_Platform and App_Version, or `null` when either is invalid. */
        private fun coordinates(appVersion: String, osName: String, osArch: String): Pair<SemanticVersion, TargetPlatform>? {
            val platform = TargetPlatform.detect(osName, osArch) ?: return null
            val version = PackagingPreconditions.mappedVersion(appVersion).getOrNull()?.version ?: return null
            return version to platform
        }

        /** The Checksum_File name, or [INVALID_CHECKSUM_FILE_NAME]. */
        fun checksumFileName(appVersion: String, osName: String, osArch: String): String =
            coordinates(appVersion, osName, osArch)
                ?.let { (version, platform) -> ArtifactNamer.checksumFileName(version, platform) }
                ?: INVALID_CHECKSUM_FILE_NAME

        /** The expected Distribution_Artifact names, or none when the host or App_Version is invalid. */
        fun artifactFileNames(appVersion: String, osName: String, osArch: String): List<String> =
            coordinates(appVersion, osName, osArch)
                ?.let { (version, platform) -> artifactFileNames(version, platform) }
                .orEmpty()

        /**
         * Registers [TASK_NAME] in [project], ordered after [producers] (the Portable_Archive task, the
         * `nativeInstallers` lifecycle task, and every [NativeInstallerTask]) without depending on them.
         */
        fun register(project: Project, extension: PackagingExtension, vararg producers: Any): TaskProvider<ChecksumTask> {
            val providers = project.providers
            val dist = project.layout.buildDirectory.dir(PortableArchiveTask.OUTPUT_DIRECTORY)
            return project.tasks.register(TASK_NAME, ChecksumTask::class.java) {
                description = "Writes the SHA-256 Checksum_File of the Host_Platform's Distribution_Artifacts in " +
                    "build/${PortableArchiveTask.OUTPUT_DIRECTORY}."
                appVersion.convention(extension.appVersion)
                hostOsName.convention(HostPlatformProperties.osName(providers))
                hostOsArch.convention(HostPlatformProperties.osArch(providers))
                val inputs: Provider<Triple<String, String, String>> = appVersion.zip(
                    hostOsName.zip(hostOsArch) { name, arch -> name to arch },
                ) { version, (name, arch) -> Triple(version, name, arch) }
                artifacts.from(
                    dist.zip(inputs) { directory, (version, name, arch) ->
                        artifactFileNames(version, name, arch).map { directory.file(it).asFile }
                    },
                )
                checksumFile.convention(
                    dist.zip(inputs) { directory, (version, name, arch) ->
                        directory.file(checksumFileName(version, name, arch))
                    },
                )
                mustRunAfter(*producers)
            }
        }

        /**
         * Registers [PACKAGE_ALL_TASK_NAME]: builds the Portable_Archive and the Host_Platform's Native_Installers
         * and is finalised by [checksums] (Requirement 10.1).
         */
        fun registerPackageAll(
            project: Project,
            portableArchive: TaskProvider<out Task>,
            nativeInstallers: TaskProvider<out Task>,
            checksums: TaskProvider<ChecksumTask>,
        ): TaskProvider<Task> = project.tasks.register(PACKAGE_ALL_TASK_NAME) {
            group = PackagingPlugin.TASK_GROUP
            description = "Builds every Distribution_Artifact of the Host_Platform (${PortableArchiveTask.TASK_NAME}, " +
                "${NativeInstallerTask.LIFECYCLE_TASK_NAME}) and then the Checksum_File ($TASK_NAME)."
            dependsOn(portableArchive, nativeInstallers)
            finalizedBy(checksums)
        }
    }
}
