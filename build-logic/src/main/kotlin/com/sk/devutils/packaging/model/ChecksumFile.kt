package com.sk.devutils.packaging.model

/**
 * One line of a Checksum_File: the SHA-256 digest of an artifact and its bare file name.
 *
 * [digestHex] is exactly 64 lowercase hexadecimal characters. [artifactName] is non-blank and
 * contains no line break, so that every entry fits on one `sha256sum` line.
 */
data class ChecksumEntry(val digestHex: String, val artifactName: String) {
    init {
        require(DIGEST.matches(digestHex)) {
            "SHA-256 digest must be 64 lowercase hexadecimal characters but was '$digestHex'"
        }
        require(artifactName.isNotBlank()) { "Artifact name must not be blank" }
        require('\n' !in artifactName && '\r' !in artifactName) {
            "Artifact name must not contain a line break but was '$artifactName'"
        }
    }

    private companion object {
        val DIGEST = Regex("[0-9a-f]{64}")
    }
}

/** Failure returned by [ChecksumFile.read]; [lineNumber] is the 1-based number of the first malformed line. */
class ChecksumFormatException(val lineNumber: Int, message: String) : IllegalArgumentException(message)

/**
 * Formats and parses Checksum_Files in the `sha256sum` line format `<64 hex><two spaces><name>`
 * (Requirements 11.4 to 11.7).
 */
object ChecksumFile {
    private const val DIGEST_LENGTH = 64
    private const val SEPARATOR = "  "
    // DOT_MATCHES_ALL keeps names with Unicode line separators (U+0085, U+2028, U+2029) readable;
    // a stray '\r' inside a line is rejected explicitly in parseLine.
    private val LINE = Regex("([0-9a-fA-F]{$DIGEST_LENGTH})$SEPARATOR(.+)", RegexOption.DOT_MATCHES_ALL)

    /** Writes one `<hex>  <name>\n` line per entry, in order. An empty list yields an empty string. */
    fun write(entries: List<ChecksumEntry>): String =
        entries.joinToString(separator = "") { "${it.digestHex}$SEPARATOR${it.artifactName}\n" }

    /**
     * Parses [text] into entries. Lines may end with `\n` or `\r\n`, and a final empty line
     * (a trailing newline) is ignored. Upper-case digests, as printed by `Get-FileHash`, are
     * accepted and normalised to lower case. Any other line that is not a 64-character
     * hexadecimal digest, two spaces, and a non-blank name fails with a [ChecksumFormatException]
     * naming its 1-based line number.
     */
    fun read(text: String): Result<List<ChecksumEntry>> {
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        val significant = if (lines.last().isEmpty()) lines.dropLast(1) else lines
        val entries = ArrayList<ChecksumEntry>(significant.size)
        significant.forEachIndexed { index, line ->
            val entry = parseLine(line)
                ?: return Result.failure(
                    ChecksumFormatException(
                        lineNumber = index + 1,
                        message = "Checksum file line ${index + 1} is malformed: expected " +
                            "'<64 hexadecimal digits>  <artifact name>' but found '$line'",
                    ),
                )
            entries += entry
        }
        return Result.success(entries)
    }

    private fun parseLine(line: String): ChecksumEntry? {
        val match = LINE.matchEntire(line) ?: return null
        val (digest, name) = match.destructured
        if (name.isBlank() || '\r' in name) return null
        return ChecksumEntry(digest.lowercase(), name)
    }
}
