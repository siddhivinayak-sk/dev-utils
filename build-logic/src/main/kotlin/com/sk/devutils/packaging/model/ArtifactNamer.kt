package com.sk.devutils.packaging.model

/**
 * Computes Artifact_Names `dev-utils-<App_Version>-<Target_Platform>.<extension>` and parses them back.
 *
 * Pure value logic: no Gradle and no I/O.
 *
 * [parse] anchors on the end of the name: it strips the extension, then the platform token that sits
 * immediately before it, and treats everything between [PREFIX] and the platform token as the version.
 * A pre-release suffix may therefore contain `-`, `.`, or platform-like fragments such as `-linux-x64`
 * and still round-trip. No extension is a suffix of another, and no `-<token>` is a suffix of another,
 * so the split is unique and [name] is injective.
 */
object ArtifactNamer {

    /** Leading part of every Artifact_Name and Checksum_File name. */
    const val PREFIX: String = "dev-utils-"

    /** File extension (without the leading dot) of each Distribution_Artifact format. */
    val extensions: Map<InstallerFormat, String> = mapOf(
        InstallerFormat.ZIP to "zip",
        InstallerFormat.TAR_GZ to "tar.gz",
        InstallerFormat.MSI to "msi",
        InstallerFormat.EXE to "exe",
        InstallerFormat.DMG to "dmg",
        InstallerFormat.PKG to "pkg",
        InstallerFormat.DEB to "deb",
        InstallerFormat.RPM to "rpm",
    )

    /** The parts an Artifact_Name encodes. */
    data class ArtifactCoordinates(
        val version: SemanticVersion,
        val platform: TargetPlatform,
        val format: InstallerFormat,
    )

    /** Longest extension first, so a longer extension wins over any shorter one it ends with. */
    private val extensionsLongestFirst: List<Pair<InstallerFormat, String>> =
        extensions.entries.map { it.key to it.value }.sortedByDescending { it.second.length }

    /** Longest platform token first, for the same reason. */
    private val platformsLongestFirst: List<TargetPlatform> =
        TargetPlatform.entries.sortedByDescending { it.token.length }

    /** Returns `dev-utils-<version>-<platform.token>.<extension>`. */
    fun name(version: SemanticVersion, platform: TargetPlatform, format: InstallerFormat): String =
        "$PREFIX$version-${platform.token}.${extension(format)}"

    /** Returns the per-platform Checksum_File name `dev-utils-<version>-<platform.token>.sha256`. */
    fun checksumFileName(version: SemanticVersion, platform: TargetPlatform): String =
        "$PREFIX$version-${platform.token}.sha256"

    /** Returns the combined release Checksum_File name `dev-utils-<version>-SHA256SUMS.txt`. */
    fun combinedChecksumFileName(version: SemanticVersion): String = "${PREFIX}$version-SHA256SUMS.txt"

    /** Returns the extension (without the leading dot) for [format]. */
    fun extension(format: InstallerFormat): String = extensions.getValue(format)

    /**
     * Inverse of [name]: returns the coordinates encoded in [fileName], or `null` when [fileName] is not an
     * Artifact_Name (wrong prefix, unknown extension or platform, or an invalid App_Version).
     */
    fun parse(fileName: String): ArtifactCoordinates? {
        if (!fileName.startsWith(PREFIX)) return null
        val body = fileName.removePrefix(PREFIX)

        val (format, ext) = extensionsLongestFirst.firstOrNull { body.endsWith(".${it.second}") } ?: return null
        val withoutExtension = body.removeSuffix(".$ext")

        val platform = platformsLongestFirst.firstOrNull { withoutExtension.endsWith("-${it.token}") } ?: return null
        val versionText = withoutExtension.removeSuffix("-${platform.token}")

        val version = SemanticVersion.parse(versionText).getOrNull() ?: return null
        return ArtifactCoordinates(version, platform, format)
    }
}
