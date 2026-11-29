package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.model.Configuration
import java.time.Instant

enum class DuplicateResolution { SKIP, OVERWRITE, RENAME }

enum class ImportDisposition { CREATED, OVERWRITTEN, RENAMED, SKIPPED }

data class ImportEntry(
    val name: String,
    val category: String,
    val algorithmId: String,
    val secretPresent: Boolean,
    val secretEncrypted: Boolean
)

data class InvalidConfiguration(val name: String, val reason: String)

data class ImportedConfiguration(
    val configuration: Configuration,
    val disposition: ImportDisposition,
    val originalName: String
)

data class ImportSummary(
    val total: Int,
    val created: Int,
    val overwritten: Int,
    val renamed: Int,
    val skipped: Int,
    val invalid: Int
)

sealed interface ImportPreview {

    data class Ready(
        val formatVersion: Int,
        val appVersion: String,
        val exportedAt: Instant,
        val entries: List<ImportEntry>,
        val secretsEncrypted: Boolean
    ) : ImportPreview

    data class Malformed(val line: Int, val column: Int, val reason: String) : ImportPreview

    data class UnsupportedVersion(val fileVersion: Int, val supportedVersion: Int) : ImportPreview
}

sealed interface DecodeOutcome {

    data class Decoded(
        val built: List<Configuration>,
        val invalid: List<InvalidConfiguration>
    ) : DecodeOutcome

    data class Malformed(val line: Int, val column: Int, val reason: String) : DecodeOutcome

    data class UnsupportedVersion(val fileVersion: Int, val supportedVersion: Int) : DecodeOutcome

    data class PassphraseRequired(val entryCount: Int) : DecodeOutcome

    data class IntegrityFailure(val reason: String) : DecodeOutcome
}

sealed interface ImportResult {

    data class Malformed(val line: Int, val column: Int, val reason: String) : ImportResult

    data class UnsupportedVersion(val fileVersion: Int, val supportedVersion: Int) : ImportResult

    data class PassphraseRequired(val entryCount: Int) : ImportResult

    data class IntegrityFailure(val reason: String) : ImportResult

    data class Completed(
        val stored: List<ImportedConfiguration>,
        val skipped: List<ImportedConfiguration>,
        val invalid: List<InvalidConfiguration>,
        val summary: ImportSummary
    ) : ImportResult
}
