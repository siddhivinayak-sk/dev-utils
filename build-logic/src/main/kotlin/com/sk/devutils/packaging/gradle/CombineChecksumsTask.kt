package com.sk.devutils.packaging.gradle

import com.sk.devutils.packaging.model.ArtifactNamer
import com.sk.devutils.packaging.model.ChecksumEntry
import com.sk.devutils.packaging.model.ChecksumFile
import com.sk.devutils.packaging.model.CombinedChecksums
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.UntrackedTask
import java.io.File

/**
 * `combineChecksums`: merges the per-platform Checksum_Files of one release into the combined Checksum_File
 * `dev-utils-<App_Version>-SHA256SUMS.txt` (Requirement 12.7). The release job runs it after downloading the
 * Distribution_Artifacts of every Target_Platform.
 *
 * - Input: the flat directory [checksumsDirectory] (`-PchecksumsDir=<dir>`, relative to the `:dev-utils` project
 *   directory or absolute; default `build/release-artifacts`). Every `*.sha256` file directly inside it is read
 *   in name order and merged with [CombinedChecksums.combine]: malformed lines fail with the file name and line
 *   number, every entry must be an Artifact_Name of the App_Version, and conflicting digests for one name fail.
 *   Subdirectories are not searched. `actions/download-artifact` creates one subdirectory per artifact unless
 *   `merge-multiple: true` is set, so the release job must download with `merge-multiple: true`.
 * - Verification: every listed artifact must exist in the directory and its SHA-256 digest is recomputed and
 *   compared with the listed one, so a corrupted or swapped download fails the release instead of being
 *   published with a wrong checksum. A Distribution_Artifact of the App_Version in the directory that no
 *   Checksum_File lists also fails, so the release never attaches an unverifiable file.
 * - Output: [combinedChecksumsFile], named [ArtifactNamer.combinedChecksumFileName], written with
 *   [ChecksumFile.write] and sorted by Artifact_Name. Its directory is `-PcombinedChecksumsDir=<dir>` (default: the
 *   input directory, so `gh release create` can attach every file of that one directory). A directory instead of a file path keeps the
 *   release file name fixed.
 *
 * The task needs no Host_Platform and no toolchain. It is untracked: it runs once per release over hundreds of
 * megabytes that are already verified by hashing, and its output may sit in its input directory.
 */
@UntrackedTask(because = "One-shot release step; it rehashes every artifact and may write into its input directory")
abstract class CombineChecksumsTask : DefaultTask() {

    /** App_Version; convention: `packaging.appVersion`. */
    @get:Input
    abstract val appVersion: Property<String>

    /** Flat directory holding the downloaded Distribution_Artifacts and per-platform Checksum_Files. */
    @get:Internal("Read at execution; the task is untracked")
    abstract val checksumsDirectory: DirectoryProperty

    /** The combined Checksum_File `<dir>/dev-utils-<App_Version>-SHA256SUMS.txt`. */
    @get:OutputFile
    abstract val combinedChecksumsFile: RegularFileProperty

    init {
        group = PackagingPlugin.TASK_GROUP
    }

    @TaskAction
    fun combine() {
        val version = PackagingPreconditions.mappedVersion(appVersion.get()).orFail().version
        val target = combinedChecksumsFile.get().asFile
        val expectedName = ArtifactNamer.combinedChecksumFileName(version)
        check(target.name == expectedName) { "Combined checksum file ${target.name} does not match $expectedName" }

        val directory = checksumsDirectory.get().asFile
        if (!directory.isDirectory) {
            throw GradleException(
                "Checksums directory $directory does not exist. Download the Distribution_Artifacts into it " +
                    "(actions/download-artifact with merge-multiple: true) or pass -P$CHECKSUMS_DIR_PROPERTY=<dir>.",
            )
        }
        val files = directory.listFiles().orEmpty().filter { it.isFile }
        val sources = files.filter { it.name.endsWith(CHECKSUM_EXTENSION) }.sortedBy { it.name }
        if (sources.isEmpty()) throw GradleException(noSourcesMessage(directory))

        val entries = CombinedChecksums.combine(
            sources.map { CombinedChecksums.Source(it.name, it.readText(Charsets.UTF_8)) },
            version,
        ).orFail()
        verifyArtifacts(directory, entries)
        val unlisted = CombinedChecksums.unlistedArtifacts(entries, files.map { it.name }, version)
        if (unlisted.isNotEmpty()) {
            throw GradleException(
                "Distribution_Artifacts in $directory are not listed in any Checksum_File: ${unlisted.joinToString(", ")}",
            )
        }

        target.parentFile.mkdirs()
        target.writeText(ChecksumFile.write(entries), Charsets.UTF_8)
        logger.lifecycle(
            "{}: wrote {} with {} entries from {}",
            name,
            target,
            entries.size,
            sources.joinToString(", ") { it.name },
        )
    }

    /** Fails unless every entry's artifact exists in [directory] with the listed SHA-256 digest. */
    private fun verifyArtifacts(directory: File, entries: List<ChecksumEntry>) {
        val problems = entries.mapNotNull { entry ->
            val artifact = directory.resolve(entry.artifactName)
            if (!artifact.isFile) return@mapNotNull "${entry.artifactName} is missing"
            val actual = ChecksumTask.sha256Hex(artifact)
            if (actual != entry.digestHex) "${entry.artifactName} has SHA-256 $actual but the Checksum_File lists ${entry.digestHex}" else null
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Distribution_Artifacts in $directory do not match their Checksum_Files: ${problems.joinToString("; ")}")
        }
    }

    private fun noSourcesMessage(directory: File): String {
        val subdirectories = directory.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted()
        val hint = if (subdirectories.isEmpty()) "" else
            " It contains subdirectories (${subdirectories.joinToString(", ")}); download the artifacts with " +
                "actions/download-artifact merge-multiple: true so that all files land directly in the directory."
        return "No Checksum_Files (*$CHECKSUM_EXTENSION) found in $directory.$hint"
    }

    private fun <T> Result<T>.orFail(): T = getOrElse { throw GradleException(it.message ?: it.toString()) }

    companion object {
        const val TASK_NAME = "combineChecksums"

        /** Gradle property naming the input directory (`-PchecksumsDir=<dir>`). */
        const val CHECKSUMS_DIR_PROPERTY = "checksumsDir"

        /** Gradle property naming the output directory (`-PcombinedChecksumsDir=<dir>`). */
        const val COMBINED_CHECKSUMS_DIR_PROPERTY = "combinedChecksumsDir"

        /** Default input directory under the build directory. */
        const val DEFAULT_CHECKSUMS_DIRECTORY = "release-artifacts"

        /** Output file name while the App_Version is invalid; the task fails before writing it. */
        const val INVALID_COMBINED_FILE_NAME = "dev-utils-invalid-SHA256SUMS.txt"

        private const val CHECKSUM_EXTENSION = ".sha256"

        /** The combined Checksum_File name for [appVersion], or [INVALID_COMBINED_FILE_NAME]. */
        fun combinedFileName(appVersion: String): String =
            PackagingPreconditions.mappedVersion(appVersion).getOrNull()
                ?.let { ArtifactNamer.combinedChecksumFileName(it.version) }
                ?: INVALID_COMBINED_FILE_NAME

        fun register(project: Project, extension: PackagingExtension): TaskProvider<CombineChecksumsTask> {
            val providers = project.providers
            val projectDirectory = project.layout.projectDirectory
            return project.tasks.register(TASK_NAME, CombineChecksumsTask::class.java) {
                description = "Combines the *.sha256 files in -P$CHECKSUMS_DIR_PROPERTY (default build/" +
                    "$DEFAULT_CHECKSUMS_DIRECTORY) into dev-utils-<version>-SHA256SUMS.txt after verifying every artifact."
                appVersion.convention(extension.appVersion)
                checksumsDirectory.convention(
                    projectDirectory.dir(providers.gradleProperty(CHECKSUMS_DIR_PROPERTY))
                        .orElse(project.layout.buildDirectory.dir(DEFAULT_CHECKSUMS_DIRECTORY)),
                )
                val outputDirectory = projectDirectory.dir(providers.gradleProperty(COMBINED_CHECKSUMS_DIR_PROPERTY))
                    .orElse(checksumsDirectory)
                combinedChecksumsFile.convention(
                    outputDirectory.zip(appVersion) { directory, version -> directory.file(combinedFileName(version)) },
                )
            }
        }
    }
}
