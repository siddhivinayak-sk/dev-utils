package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.persist.secret.SecretProtectionService
import java.sql.Connection
import java.sql.SQLException
import java.time.Clock
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import org.duckdb.DuckDBConnection

class NotesRepository(
    private val connection: Connection,
    private val protection: SecretProtectionService,
    val readOnlyReason: String? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val duplicate: (Connection) -> Connection = { it.unwrap(DuckDBConnection::class.java).duplicate() }
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val duplicates = ConcurrentLinkedQueue<Connection>()
    private val threadStore = ThreadLocal<NotesStore>()

    val readOnly: Boolean get() = readOnlyReason != null

    fun store(): NotesStore {
        check(!closed.get()) { "Notes repository is closed" }
        threadStore.get()?.let { return it }
        val own = duplicate(connection)
        duplicates.add(own)
        return NotesStore(own, protection, readOnlyReason, clock).also(threadStore::set)
    }

    fun releaseCurrentThread() {
        threadStore.remove()
    }

    fun checkpoint() {
        if (readOnly) return
        connection.createStatement().use { it.execute(CHECKPOINT) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        var failure: Throwable? = null
        try {
            checkpoint()
        } catch (error: SQLException) {
            failure = error
        }
        while (true) {
            val own = duplicates.poll() ?: break
            runCatching { own.close() }
        }
        try {
            connection.close()
        } catch (error: SQLException) {
            failure?.addSuppressed(error) ?: run { failure = error }
        }
        threadStore.remove()
        failure?.let { throw it }
    }

    companion object {
        private const val CHECKPOINT = "CHECKPOINT"
    }
}
