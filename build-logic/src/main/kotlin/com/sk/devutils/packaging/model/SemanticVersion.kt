package com.sk.devutils.packaging.model

/**
 * An App_Version of the form `MAJOR.MINOR.PATCH` with an optional pre-release suffix introduced by `-`.
 *
 * Numeric components are non-negative integers without leading zeros (as in Semantic Versioning) and at most
 * [Int.MAX_VALUE]. Both restrictions are part of [PATTERN], so [parse] succeeds exactly when the input matches
 * [PATTERN], and [toString] reconstructs the parsed text exactly. Versions with larger components are rejected
 * by the pattern instead of overflowing; installer-specific limits are checked by [VersionMapper].
 */
data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) {
    init {
        require(major >= 0 && minor >= 0 && patch >= 0) {
            "Version components must be non-negative: $major.$minor.$patch"
        }
        require(preRelease == null || PRE_RELEASE.matches(preRelease)) {
            "Pre-release suffix must match ${PRE_RELEASE.pattern}: '$preRelease'"
        }
    }

    /** The numeric `MAJOR.MINOR.PATCH` part, without any pre-release suffix. */
    fun numericString(): String = "$major.$minor.$patch"

    /** The full version text; equals the input of [parse] for every successfully parsed version. */
    override fun toString(): String = if (preRelease == null) numericString() else "${numericString()}-$preRelease"

    companion object {
        /** Human-readable form of the expected pattern, used in error messages. */
        const val EXPECTED_FORMAT: String = "MAJOR.MINOR.PATCH[-PRERELEASE]"

        /**
         * A non-negative decimal integer in `0..Int.MAX_VALUE` (2147483647) without leading zeros.
         * The alternatives after `[1-9]\d{0,8}` enumerate the 10-digit values that still fit in an [Int].
         */
        private const val COMPONENT: String =
            """0|[1-9]\d{0,8}|1\d{9}|20\d{8}|21[0-3]\d{7}|214[0-6]\d{6}|2147[0-3]\d{5}|21474[0-7]\d{4}""" +
                """|214748[0-2]\d{3}|2147483[0-5]\d{2}|21474836[0-3]\d|214748364[0-7]"""

        private const val PRE_RELEASE_CHARS: String = """[0-9A-Za-z.-]+"""

        private val PRE_RELEASE = Regex(PRE_RELEASE_CHARS)

        /** Full-match pattern; groups 1-3 are MAJOR, MINOR, PATCH and group 4 is the optional pre-release. */
        val PATTERN: Regex = Regex("""($COMPONENT)\.($COMPONENT)\.($COMPONENT)(?:-($PRE_RELEASE_CHARS))?""")

        /**
         * Parses [raw] as a version. The failure is an [IllegalArgumentException] whose message contains
         * [raw] and the expected pattern.
         */
        fun parse(raw: String): Result<SemanticVersion> {
            val match = PATTERN.matchEntire(raw) ?: return Result.failure(IllegalArgumentException(patternMessage(raw)))
            val (major, minor, patch) = match.groupValues.subList(1, 4).map { it.toInt() }
            val preRelease = match.groups[4]?.value
            return Result.success(SemanticVersion(major, minor, patch, preRelease))
        }

        internal fun patternMessage(raw: String): String =
            "App_Version '$raw' does not match the expected pattern $EXPECTED_FORMAT " +
                "(MAJOR, MINOR, and PATCH are integers from 0 to ${Int.MAX_VALUE} without leading zeros; " +
                "the optional pre-release suffix after '-' uses only [0-9A-Za-z.-])"
    }
}
