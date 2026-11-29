package com.sk.devutils.packaging.model

/**
 * Release_Tag `dev-utils-v<App_Version>` (Requirement 12.5).
 *
 * Pure value logic: no Gradle and no I/O.
 *
 * [parse] is strict: after trimming surrounding whitespace and removing one optional `refs/tags/` prefix (so both
 * `github.ref_name` and `github.ref` work), the tag must be exactly [PREFIX] followed by a version accepted by
 * [SemanticVersion.parse]. Any other text, such as `v1.0.0`, `dev-utils-1.0.0`, or `dev-utils-v1.0`, is rejected.
 */
object ReleaseTag {

    /** Prefix of every Release_Tag; the repository holds several projects, so the tag names the project. */
    const val PREFIX: String = "dev-utils-v"

    /** Prefix of the full Git ref (`github.ref`) that [parse] removes before checking the tag. */
    const val REF_PREFIX: String = "refs/tags/"

    /** Returns the Release_Tag `dev-utils-v<version>` for [version]. */
    fun name(version: SemanticVersion): String = "$PREFIX$version"

    /**
     * Returns the App_Version encoded in [rawTag], or an [IllegalArgumentException] whose message shows [rawTag]
     * and the expected form `dev-utils-v<MAJOR.MINOR.PATCH[-PRERELEASE]>`.
     */
    fun parse(rawTag: String): Result<SemanticVersion> {
        val tag = rawTag.trim().removePrefix(REF_PREFIX)
        if (!tag.startsWith(PREFIX)) {
            return Result.failure(IllegalArgumentException("${malformed(rawTag)}: it does not start with '$PREFIX'"))
        }
        val versionText = tag.removePrefix(PREFIX)
        return SemanticVersion.parse(versionText).fold(
            onSuccess = { Result.success(it) },
            onFailure = {
                Result.failure(
                    IllegalArgumentException("${malformed(rawTag)}: '$versionText' is not a valid version"),
                )
            },
        )
    }

    /**
     * Checks that [rawTag] is a Release_Tag whose version equals [appVersion] and returns that version.
     *
     * Fails when [rawTag] is `null` or blank, when [rawTag] is malformed (see [parse]), or when the versions
     * differ; the mismatch message shows the tag, the tag version, and [appVersion]. [appVersion] itself is
     * validated by the caller (with [VersionMapper]) before this check.
     */
    fun check(rawTag: String?, appVersion: SemanticVersion): Result<SemanticVersion> {
        if (rawTag.isNullOrBlank()) {
            return Result.failure(
                IllegalArgumentException(
                    "No release tag given. Pass the tag with -PreleaseTag=${name(appVersion)} " +
                        "(in GitHub Actions: -PreleaseTag=\${{ github.ref_name }}).",
                ),
            )
        }
        val tagVersion = parse(rawTag).getOrElse { return Result.failure(it) }
        if (tagVersion != appVersion) {
            return Result.failure(
                IllegalArgumentException(
                    "Release tag ${rawTag.trim()} has version $tagVersion but appVersion is $appVersion. " +
                        "Set appVersion=$tagVersion in crypto-utils/gradle.properties or tag the commit " +
                        "${name(appVersion)}.",
                ),
            )
        }
        return Result.success(tagVersion)
    }

    private fun malformed(rawTag: String): String =
        "Release tag '$rawTag' is malformed; expected $PREFIX${SemanticVersion.EXPECTED_FORMAT} " +
            "(for example ${PREFIX}1.2.0)"
}
