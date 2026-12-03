package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.persist.secret.SecretProtectionService
import java.nio.file.Path

sealed interface NotesAvailability {

    data class Ready(val repository: NotesRepository) : NotesAvailability

    data class ReadOnlyUnavailable(val reason: String) : NotesAvailability

    class CorruptDatabase internal constructor(
        val databaseFile: Path,
        val message: String,
        private val recovery: CorruptRecovery
    ) : NotesAvailability {

        fun moveAsideAndCreateNew(confirmed: Boolean): OpenOutcome {
            require(confirmed) { "Moving the database file aside requires user confirmation" }
            return recovery.renameAndCreateFresh()
        }
    }

    data class Failed(val message: String, val cause: Throwable?) : NotesAvailability

    companion object {

        fun from(
            outcome: OpenOutcome,
            protection: (java.sql.Connection) -> SecretProtectionService
        ): NotesAvailability =
            when (outcome) {
                is OpenOutcome.Opened -> {
                    val reason = if (outcome.bootstrap.readOnly) {
                        "The database was written by a newer version (schema ${outcome.bootstrap.schemaVersion})"
                    } else {
                        null
                    }
                    val connection = outcome.bootstrap.connection
                    Ready(NotesRepository(connection, protection(connection), reason))
                }
                is OpenOutcome.LockConflict -> ReadOnlyUnavailable(outcome.message)
                is OpenOutcome.Corrupt -> CorruptDatabase(outcome.databaseFile, outcome.message, outcome.recovery)
                is OpenOutcome.Failed -> Failed(outcome.message, outcome.cause)
                is OpenOutcome.NativeLibraryUnavailable -> Failed("The database library is unavailable", outcome.cause)
            }
    }
}
