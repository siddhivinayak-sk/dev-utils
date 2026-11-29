package com.sk.cryptoutils.persist.store

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.SQLException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

sealed interface OpenOutcome {

    data class Opened(val store: ConfigurationStore, val bootstrap: BootstrapResult) : OpenOutcome

    data class LockConflict(val databaseFile: Path, val message: String) : OpenOutcome

    data class Corrupt(
        val databaseFile: Path,
        val message: String,
        val recovery: CorruptRecovery
    ) : OpenOutcome

    data class Failed(val message: String, val cause: Throwable) : OpenOutcome

    data class NativeLibraryUnavailable(val cause: Throwable) : OpenOutcome
}

class CorruptRecovery internal constructor(
    private val factory: ConfigurationStoreFactory,
    private val location: DatabaseLocation
) {

    fun latestBackup(): Path? = factory.latestBackup(location)

    fun restoreLatestBackup(): OpenOutcome = factory.restoreLatestBackup(location)

    fun renameAndCreateFresh(): OpenOutcome = factory.renameAndCreateFresh(location)
}

class ConfigurationStoreFactory(
    private val opener: (DatabaseLocation) -> BootstrapResult
) {

    constructor(bootstrap: DatabaseBootstrap = DatabaseBootstrap()) : this(bootstrap::open)

    fun open(location: DatabaseLocation = StorageDirectory.defaultLocation()): OpenOutcome =
        try {
            val result = opener(location)
            OpenOutcome.Opened(ConfigurationStore(result.connection), result)
        } catch (failure: SQLException) {
            nativeLinkFailure(failure)?.let { OpenOutcome.NativeLibraryUnavailable(it) }
                ?: classify(failure, location)
        } catch (failure: LinkageError) {
            OpenOutcome.NativeLibraryUnavailable(failure)
        }

    private fun nativeLinkFailure(failure: SQLException): LinkageError? =
        generateSequence(failure.cause) { current -> current.cause?.takeIf { it !== current } }
            .take(MAX_CAUSE_DEPTH)
            .filterIsInstance<LinkageError>()
            .firstOrNull()

    internal fun latestBackup(location: DatabaseLocation): Path? {
        val prefix = location.databaseFile.fileName.toString() + BACKUP_SUFFIX
        if (!Files.exists(location.directory)) return null
        val candidates = ArrayList<Path>()
        Files.newDirectoryStream(location.directory, "$prefix*").use { stream ->
            for (path in stream) {
                candidates.add(path)
            }
        }
        return candidates.maxByOrNull { it.fileName.toString() }
    }

    internal fun restoreLatestBackup(location: DatabaseLocation): OpenOutcome {
        val backup = latestBackup(location)
            ?: return OpenOutcome.Failed("No backup available to restore", IllegalStateException("no backup"))
        Files.copy(backup, location.databaseFile, StandardCopyOption.REPLACE_EXISTING)
        return open(location)
    }

    internal fun renameAndCreateFresh(location: DatabaseLocation): OpenOutcome {
        if (Files.exists(location.databaseFile)) {
            val stamp = STAMP.format(Instant.now().atOffset(ZoneOffset.UTC))
            val renamed = location.databaseFile
                .resolveSibling(location.databaseFile.fileName.toString() + CORRUPT_SUFFIX + stamp)
            Files.move(location.databaseFile, renamed, StandardCopyOption.REPLACE_EXISTING)
        }
        return open(location)
    }

    private fun classify(failure: SQLException, location: DatabaseLocation): OpenOutcome {
        val message = (failure.message ?: "").lowercase()
        return when {
            isLockConflict(message) -> OpenOutcome.LockConflict(
                location.databaseFile,
                "Another instance is running. Database: ${location.databaseFile.toAbsolutePath()}"
            )
            isCorruption(message) -> OpenOutcome.Corrupt(
                location.databaseFile,
                "The database file is corrupt: ${location.databaseFile.toAbsolutePath()}",
                CorruptRecovery(this, location)
            )
            else -> OpenOutcome.Failed(failure.message ?: failure.toString(), failure)
        }
    }

    private fun isLockConflict(message: String): Boolean =
        message.contains("lock") || message.contains("being used by another") ||
            message.contains("already open") || message.contains("different configuration") ||
            message.contains("same database file")

    private fun isCorruption(message: String): Boolean =
        message.contains("corrupt") || message.contains("not a valid") ||
            message.contains("malformed") || message.contains("checksum") ||
            message.contains("invalid header") || message.contains("unable to read")

    companion object {
        private const val BACKUP_SUFFIX = ".backup-"
        private const val CORRUPT_SUFFIX = ".corrupt-"
        private const val MAX_CAUSE_DEPTH = 8
        private val STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    }
}
