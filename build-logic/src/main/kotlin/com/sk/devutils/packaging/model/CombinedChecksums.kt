package com.sk.devutils.packaging.model

/**
 * Failure of [CombinedChecksums.combine]. [fileName] is the per-platform Checksum_File at fault, and [lineNumber]
 * is the 1-based line inside it when the failure concerns one line (`null` for whole-file problems).
 */
class CombinedChecksumException(
    val fileName: String?,
    val lineNumber: Int?,
    message: String,
) : IllegalArgumentException(message)

/**
 * Merges the per-platform Checksum_Files `dev-utils-<App_Version>-<Target_Platform>.sha256` of one release into
 * the entries of the combined Checksum_File `dev-utils-<App_Version>-SHA256SUMS.txt` (Requirement 12.7).
 *
 * Pure value logic: no Gradle and no I/O. The Gradle task reads the files, checks the listed artifacts on disk,
 * and writes the result with [ChecksumFile.write].
 */
object CombinedChecksums {

    /** One per-platform Checksum_File: its bare file name and its text. */
    data class Source(val fileName: String, val text: String)

    /**
     * Combines [sources] for [version]. The result is sorted by Artifact_Name and holds each Artifact_Name once.
     *
     * Fails with a [CombinedChecksumException] when:
     * - [sources] is empty;
     * - a source is not named [ArtifactNamer.checksumFileName] for [version] and some Target_Platform;
     * - a source is malformed ([ChecksumFile.read] fails; the file name and line number are reported) or empty;
     * - a listed name is not an Artifact_Name of [version] and the source's Target_Platform (file and line
     *   reported);
     * - two sources list the same Artifact_Name with different digests (both files and lines reported).
     *
     * The same Artifact_Name with the same digest in two sources is listed once.
     */
    fun combine(sources: List<Source>, version: SemanticVersion): Result<List<ChecksumEntry>> = runCatching {
        if (sources.isEmpty()) {
            throw CombinedChecksumException(null, null, "No Checksum_Files (*.sha256) of Dev Utils $version to combine")
        }
        data class Located(val entry: ChecksumEntry, val fileName: String, val lineNumber: Int)

        val byName = sortedMapOf<String, Located>()
        for (source in sources.sortedBy { it.fileName }) {
            val platform = platformOf(source.fileName, version)
            val entries = ChecksumFile.read(source.text).getOrElse { error ->
                val line = (error as? ChecksumFormatException)?.lineNumber
                // ChecksumFile messages start with "Checksum file line N ..."; insert the file name after "file".
                val detail = error.message.orEmpty().removePrefix("Checksum file ")
                throw CombinedChecksumException(source.fileName, line, "Checksum file ${source.fileName} $detail")
            }
            if (entries.isEmpty()) {
                throw CombinedChecksumException(source.fileName, null, "Checksum file ${source.fileName} lists no artifacts")
            }
            entries.forEachIndexed { index, entry ->
                val line = index + 1
                checkArtifactName(entry.artifactName, version, platform, source.fileName, line)
                val previous = byName[entry.artifactName]
                when {
                    previous == null -> byName[entry.artifactName] = Located(entry, source.fileName, line)
                    previous.entry.digestHex != entry.digestHex -> throw CombinedChecksumException(
                        source.fileName,
                        line,
                        "Conflicting SHA-256 digests for ${entry.artifactName}: ${previous.entry.digestHex} in " +
                            "${previous.fileName} line ${previous.lineNumber} but ${entry.digestHex} in " +
                            "${source.fileName} line $line",
                    )
                }
            }
        }
        byName.values.map { it.entry }
    }

    /**
     * The names in [fileNames] that are Artifact_Names of [version] but are not listed in [entries], sorted.
     * A release must not attach a Distribution_Artifact that the combined Checksum_File does not cover.
     */
    fun unlistedArtifacts(entries: List<ChecksumEntry>, fileNames: Collection<String>, version: SemanticVersion): List<String> {
        val listed = entries.mapTo(HashSet()) { it.artifactName }
        return fileNames.filter { it !in listed && ArtifactNamer.parse(it)?.version == version }.distinct().sorted()
    }

    private fun platformOf(fileName: String, version: SemanticVersion): TargetPlatform =
        TargetPlatform.entries.firstOrNull { ArtifactNamer.checksumFileName(version, it) == fileName }
            ?: throw CombinedChecksumException(
                fileName,
                null,
                "Checksum file $fileName is not a Checksum_File of Dev Utils $version; expected one of " +
                    TargetPlatform.entries.joinToString(", ") { ArtifactNamer.checksumFileName(version, it) },
            )

    private fun checkArtifactName(
        name: String,
        version: SemanticVersion,
        platform: TargetPlatform,
        fileName: String,
        line: Int,
    ) {
        val coordinates = ArtifactNamer.parse(name)
        val problem = when {
            coordinates == null -> "is not an Artifact_Name (dev-utils-<App_Version>-<Target_Platform>.<extension>)"
            coordinates.version != version -> "has version ${coordinates.version} but appVersion is $version"
            coordinates.platform != platform -> "is for ${coordinates.platform.token} but the file is for ${platform.token}"
            else -> return
        }
        throw CombinedChecksumException(fileName, line, "Checksum file $fileName line $line: $name $problem")
    }
}
