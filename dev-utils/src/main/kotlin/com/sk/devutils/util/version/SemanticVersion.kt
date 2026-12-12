package com.sk.devutils.util.version

import java.math.BigInteger

internal data class SemanticVersion(
    val major: BigInteger,
    val minor: BigInteger,
    val patch: BigInteger,
    val prerelease: List<String>
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        compareValuesBy(this, other, SemanticVersion::major, SemanticVersion::minor, SemanticVersion::patch)
            .takeIf { it != 0 }?.let { return it }
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            return when {
                prerelease.isEmpty() && other.prerelease.isEmpty() -> 0
                prerelease.isEmpty() -> 1
                else -> -1
            }
        }
        for ((left, right) in prerelease.zip(other.prerelease)) {
            val leftNumeric = left.all { it in '0'..'9' }
            val rightNumeric = right.all { it in '0'..'9' }
            val result = when {
                leftNumeric && rightNumeric -> BigInteger(left).compareTo(BigInteger(right))
                leftNumeric -> -1
                rightNumeric -> 1
                else -> left.compareTo(right)
            }
            if (result != 0) return result
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }

    companion object {
        private val PATTERN = Regex(
            """(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"""
        )

        fun parse(text: String): SemanticVersion {
            require(text.length <= 256) { "Version is too long" }
            val match = requireNotNull(PATTERN.matchEntire(text)) { "Invalid semantic version" }
            val identifiers = match.groupValues[4].takeIf { it.isNotEmpty() }?.split('.') ?: emptyList()
            require(identifiers.none { it.length > 1 && it[0] == '0' && it.all { c -> c in '0'..'9' } }) {
                "Invalid numeric prerelease identifier"
            }
            return SemanticVersion(
                BigInteger(match.groupValues[1]), BigInteger(match.groupValues[2]), BigInteger(match.groupValues[3]), identifiers
            )
        }
    }
}
