package com.sk.devutils.persist

import com.sk.cryptoutils.app.AppLogger
import java.nio.file.Path
import java.sql.Connection
import java.sql.SQLException
import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal enum class FilesystemMutationState { RUNNING, SUCCEEDED, FAILED, CANCELLED, UNCERTAIN }

internal enum class FilesystemTargetState { INTENDED, COMPLETED }

internal data class FilesystemMutationTarget(
    val sequence: Int,
    val path: String,
    val mutation: String,
    val state: FilesystemTargetState
)

internal data class FilesystemMutationRecord(
    val operationId: UUID,
    val action: String,
    val root: String,
    val state: FilesystemMutationState,
    val startedAt: String,
    val updatedAt: String,
    val message: String?,
    val targets: List<FilesystemMutationTarget>
)

internal class FilesystemMutationLedger(
    private val connection: Connection,
    private val clock: Clock = Clock.systemUTC()
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val closing = AtomicBoolean(false)
    private var ready = false

    fun begin(operationId: UUID, action: String, root: Path): FilesystemMutationRecord = access {
        require(action.isNotBlank() && action.length <= MAX_ACTION_CHARS) { "Invalid filesystem mutation action" }
        val normalizedRoot = root.toAbsolutePath().normalize().toString()
        require(normalizedRoot.length <= MAX_PATH_CHARS) { "Filesystem root path is too long" }
        val now = clock.instant().toString()
        ensureSchema()
        transaction {
            check(findInternal(operationId) == null) { "Filesystem mutation operation ID already exists" }
            connection.prepareStatement(
                "INSERT INTO filesystem_mutation (operation_id, action, root_path, state, started_at, updated_at, message) " +
                    "VALUES (?, ?, ?, ?, ?, ?, NULL)"
            ).use {
                it.setString(1, operationId.toString())
                it.setString(2, action)
                it.setString(3, normalizedRoot)
                it.setString(4, FilesystemMutationState.RUNNING.name)
                it.setString(5, now)
                it.setString(6, now)
                it.executeUpdate()
            }
            checkNotNull(findInternal(operationId))
        }
    }

    fun recordIntent(operationId: UUID, target: Path, mutation: String): Int = access {
        val normalizedTarget = target.toAbsolutePath().normalize().toString()
        require(mutation in MUTATIONS) { "Unsupported filesystem mutation type" }
        require(normalizedTarget.length <= MAX_PATH_CHARS) { "Filesystem target path is too long" }
        transaction {
            check(operationState(operationId) == FilesystemMutationState.RUNNING) { "Filesystem mutation is not running" }
            check(!hasPendingTarget(operationId)) { "Complete the previous filesystem target before recording another" }
            val sequence = nextSequence(operationId)
            connection.prepareStatement(
                "INSERT INTO filesystem_mutation_target (operation_id, sequence_number, target_path, mutation, state) " +
                    "VALUES (?, ?, ?, ?, ?)"
            ).use {
                it.setString(1, operationId.toString())
                it.setInt(2, sequence)
                it.setString(3, normalizedTarget)
                it.setString(4, mutation)
                it.setString(5, FilesystemTargetState.INTENDED.name)
                it.executeUpdate()
            }
            touch(operationId, null)
            sequence
        }
    }

    fun completeTarget(operationId: UUID, sequence: Int) = access {
        transaction {
            check(operationState(operationId) == FilesystemMutationState.RUNNING) { "Filesystem mutation is not running" }
            connection.prepareStatement(
                "UPDATE filesystem_mutation_target SET state = ? WHERE operation_id = ? AND sequence_number = ? AND state = ?"
            ).use {
                it.setString(1, FilesystemTargetState.COMPLETED.name)
                it.setString(2, operationId.toString())
                it.setInt(3, sequence)
                it.setString(4, FilesystemTargetState.INTENDED.name)
                check(it.executeUpdate() == 1) { "Filesystem target intent was not found" }
            }
            touch(operationId, null)
        }
    }

    fun finish(operationId: UUID, state: FilesystemMutationState, message: String? = null): FilesystemMutationRecord = access {
        require(state in TERMINAL_STATES) { "Filesystem mutation state must be terminal" }
        val safeMessage = message?.take(MAX_MESSAGE_CHARS)
        transaction {
            check(operationState(operationId) == FilesystemMutationState.RUNNING) { "Filesystem mutation is not running" }
            val finalState = if (hasPendingTarget(operationId)) FilesystemMutationState.UNCERTAIN else state
            connection.prepareStatement(
                "UPDATE filesystem_mutation SET state = ?, updated_at = ?, message = ? WHERE operation_id = ? AND state = ?"
            ).use {
                it.setString(1, finalState.name)
                it.setString(2, clock.instant().toString())
                it.setString(3, safeMessage ?: if (finalState == FilesystemMutationState.UNCERTAIN) UNCERTAIN_MESSAGE else null)
                it.setString(4, operationId.toString())
                it.setString(5, FilesystemMutationState.RUNNING.name)
                check(it.executeUpdate() == 1) { "Filesystem mutation was not finalized" }
            }
            checkNotNull(findInternal(operationId))
        }
    }

    fun find(operationId: UUID): FilesystemMutationRecord? = access {
        ensureSchema()
        findInternal(operationId)
    }

    fun recoverable(limit: Int = MAX_RECOVERABLE): List<FilesystemMutationRecord> = access {
        require(limit in 1..MAX_RECOVERABLE) { "Invalid filesystem mutation page size" }
        ensureSchema()
        val ids = connection.prepareStatement(
            "SELECT operation_id FROM filesystem_mutation WHERE state IN (?, ?) ORDER BY updated_at DESC LIMIT ?"
        ).use {
            it.setString(1, FilesystemMutationState.RUNNING.name)
            it.setString(2, FilesystemMutationState.UNCERTAIN.name)
            it.setInt(3, limit)
            it.executeQuery().use { rows -> buildList { while (rows.next()) add(UUID.fromString(rows.getString(1))) } }
        }
        ids.mapNotNull(::findInternal)
    }

    private fun findInternal(operationId: UUID): FilesystemMutationRecord? {
        val header = connection.prepareStatement(
            "SELECT action, root_path, state, started_at, updated_at, message FROM filesystem_mutation WHERE operation_id = ?"
        ).use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows ->
                if (!rows.next()) return null
                listOf(
                    rows.getString(1), rows.getString(2), rows.getString(3),
                    rows.getString(4), rows.getString(5), rows.getString(6)
                )
            }
        }
        val targets = connection.prepareStatement(
            "SELECT sequence_number, target_path, mutation, state FROM filesystem_mutation_target " +
                "WHERE operation_id = ? ORDER BY sequence_number"
        ).use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(
                        FilesystemMutationTarget(
                            rows.getInt(1), rows.getString(2), rows.getString(3),
                            FilesystemTargetState.valueOf(rows.getString(4))
                        )
                    )
                }
            }
        }
        return FilesystemMutationRecord(
            operationId, checkNotNull(header[0]), checkNotNull(header[1]), FilesystemMutationState.valueOf(checkNotNull(header[2])),
            checkNotNull(header[3]), checkNotNull(header[4]), header[5], targets
        )
    }

    private fun operationState(operationId: UUID): FilesystemMutationState? =
        connection.prepareStatement("SELECT state FROM filesystem_mutation WHERE operation_id = ?").use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows ->
                if (!rows.next()) null else FilesystemMutationState.valueOf(rows.getString(1))
            }
        }

    private fun hasPendingTarget(operationId: UUID): Boolean =
        connection.prepareStatement(
            "SELECT COUNT(*) FROM filesystem_mutation_target WHERE operation_id = ? AND state = ?"
        ).use {
            it.setString(1, operationId.toString())
            it.setString(2, FilesystemTargetState.INTENDED.name)
            it.executeQuery().use { rows -> check(rows.next()); rows.getLong(1) > 0 }
        }

    private fun nextSequence(operationId: UUID): Int =
        connection.prepareStatement(
            "SELECT COALESCE(MAX(sequence_number), 0) + 1 FROM filesystem_mutation_target WHERE operation_id = ?"
        ).use {
            it.setString(1, operationId.toString())
            it.executeQuery().use { rows -> check(rows.next()); rows.getInt(1) }
        }

    private fun touch(operationId: UUID, message: String?) {
        connection.prepareStatement("UPDATE filesystem_mutation SET updated_at = ?, message = ? WHERE operation_id = ?").use {
            it.setString(1, clock.instant().toString())
            it.setString(2, message)
            it.setString(3, operationId.toString())
            check(it.executeUpdate() == 1) { "Filesystem mutation disappeared" }
        }
    }

    private fun ensureSchema() {
        if (ready) return
        connection.createStatement().use { statement ->
            statement.execute(
                "CREATE TABLE IF NOT EXISTS filesystem_mutation (" +
                    "operation_id VARCHAR PRIMARY KEY, action VARCHAR NOT NULL, root_path VARCHAR NOT NULL, " +
                    "state VARCHAR NOT NULL, started_at VARCHAR NOT NULL, updated_at VARCHAR NOT NULL, message VARCHAR)"
            )
            statement.execute(
                "CREATE TABLE IF NOT EXISTS filesystem_mutation_target (" +
                    "operation_id VARCHAR NOT NULL, sequence_number INTEGER NOT NULL, target_path VARCHAR NOT NULL, " +
                    "mutation VARCHAR NOT NULL, state VARCHAR NOT NULL, PRIMARY KEY (operation_id, sequence_number))"
            )
        }
        connection.prepareStatement(
            "UPDATE filesystem_mutation SET state = ?, updated_at = ?, message = ? WHERE state = ?"
        ).use {
            it.setString(1, FilesystemMutationState.UNCERTAIN.name)
            it.setString(2, clock.instant().toString())
            it.setString(3, UNCERTAIN_MESSAGE)
            it.setString(4, FilesystemMutationState.RUNNING.name)
            it.executeUpdate()
        }
        ready = true
    }

    private fun <T> access(block: () -> T): T {
        lock.lockInterruptibly()
        try {
            check(!closing.get()) { "Filesystem mutation ledger is closing" }
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun <T> transaction(block: () -> T): T {
        check(connection.autoCommit) { "Filesystem mutation ledger requires a dedicated connection" }
        connection.autoCommit = false
        var ended = false
        var failure: Throwable? = null
        try {
            val result = block()
            connection.commit()
            ended = true
            return result
        } catch (error: Throwable) {
            failure = error
            try {
                connection.rollback()
                ended = true
            } catch (rollback: Throwable) {
                error.addSuppressed(rollback)
                try {
                    connection.close()
                } catch (close: Throwable) {
                    error.addSuppressed(close)
                }
            }
            throw error
        } finally {
            if (ended) {
                try {
                    connection.autoCommit = true
                } catch (reset: Throwable) {
                    if (failure == null) throw reset else failure.addSuppressed(reset)
                }
            }
        }
    }

    override fun close() {
        if (!closing.compareAndSet(false, true)) return
        if (lock.tryLock()) {
            try {
                connection.close()
            } finally {
                lock.unlock()
            }
        } else {
            Thread({
                lock.withLock {
                    try {
                        connection.close()
                    } catch (failure: SQLException) {
                        AppLogger.warn("component=filesystem-mutation-ledger stage=close error=${failure.javaClass.name}")
                    }
                }
            }, "filesystem-mutation-ledger-close").apply { isDaemon = true }.start()
        }
    }

    private companion object {
        const val MAX_ACTION_CHARS = 80
        const val MAX_PATH_CHARS = 32_768
        const val MAX_MESSAGE_CHARS = 4096
        const val MAX_RECOVERABLE = 1000
        const val UNCERTAIN_MESSAGE = "A filesystem target may have changed before this operation ended"
        val MUTATIONS = setOf("SYMLINK", "COPY")
        val TERMINAL_STATES = setOf(
            FilesystemMutationState.SUCCEEDED,
            FilesystemMutationState.FAILED,
            FilesystemMutationState.CANCELLED,
            FilesystemMutationState.UNCERTAIN
        )
    }
}
