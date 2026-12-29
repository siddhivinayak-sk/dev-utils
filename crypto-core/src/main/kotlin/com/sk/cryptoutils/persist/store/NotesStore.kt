package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.persist.secret.MasterPasswordLockedException
import com.sk.cryptoutils.persist.secret.SecretProtection
import com.sk.cryptoutils.persist.secret.SecretProtectionService
import com.sk.cryptoutils.persist.secret.StoredSecret
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class NotesStore(
    private val connection: Connection,
    private val protection: SecretProtectionService,
    val readOnlyReason: String? = null,
    private val clock: Clock = Clock.systemUTC()
) {

    private val lock = Any()

    val readOnly: Boolean get() = readOnlyReason != null

    fun create(title: String = Note.DEFAULT_TITLE, mode: NoteMode = NoteMode.PLAIN): Note =
        save(Note.blank(now(), title.ifBlank { Note.DEFAULT_TITLE }, mode))

    fun save(note: Note, touch: Boolean = true): Note =
        mutate {
            val modifiedAt = if (touch) now() else micros(note.modifiedAt)
            val tags = normalizeTags(note.tags)
            val body = if (note.protected) note.body else note.body ?: ""
            val sealed = if (note.protected && body != null) seal(body) else null
            try {
                transaction {
                    val createdAt = selectCreatedAt(note.id)
                    val plain = if (note.protected) null else body
                    if (createdAt == null) insertNote(note, plain, micros(note.createdAt), modifiedAt)
                    else updateNote(note, plain, modifiedAt)
                    if (!note.protected) deleteSecret(note.id) else if (sealed != null) replaceSecret(note.id, sealed)
                    replaceTags(note.id, tags)
                    note.copy(
                        tags = tags,
                        createdAt = createdAt ?: micros(note.createdAt),
                        modifiedAt = modifiedAt,
                        deletedAt = note.deletedAt?.let(::micros),
                        bodyWithheld = note.protected && body == null
                    )
                }
            } finally {
                sealed?.bytes?.fill(0)
            }
        }

    fun get(id: UUID): Note? =
        read {
            select(SELECT_BY_ID, { setString(1, id.toString()) }, ::readRow).firstOrNull()?.let { row ->
                withBody(row, tagsFor(row.id))
            }
        }

    fun list(filter: NoteFilter = NoteFilter(), sort: NoteSort = NoteSort.MODIFIED): List<Note> =
        read {
            val conditions = ArrayList<String>()
            conditions += "deleted_at IS NULL"
            if (filter.folder != null) conditions += "folder = ?"
            if (filter.tag != null) conditions += TAG_EXISTS
            val order = if (sort == NoteSort.TITLE) ORDER_TITLE else ORDER_MODIFIED
            val sql = "SELECT $COLUMNS FROM note WHERE ${conditions.joinToString(" AND ")} ORDER BY $order"
            summaries(sql) {
                var index = 1
                filter.folder?.let { setString(index++, it) }
                filter.tag?.let { setString(index, it) }
            }
        }

    fun trash(): List<Note> =
        read { summaries("SELECT $COLUMNS FROM note WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC, id") {} }

    fun search(term: String): List<Note> =
        read {
            if (term.isBlank()) return@read emptyList()
            val pattern = "%" + escapeLike(term.trim()) + "%"
            val sql = "SELECT $COLUMNS FROM note WHERE deleted_at IS NULL AND body_protected = false AND (" +
                "title ILIKE ? ESCAPE '\\' OR body_plain ILIKE ? ESCAPE '\\' OR EXISTS (" +
                "SELECT 1 FROM note_tag t WHERE t.note_id = note.id AND t.tag ILIKE ? ESCAPE '\\')) ORDER BY $ORDER_MODIFIED"
            summaries(sql) {
                setString(1, pattern)
                setString(2, pattern)
                setString(3, pattern)
            }
        }

    fun tags(): List<String> =
        read {
            select(SELECT_TAG_NAMES, {}) { it.getString(1) }
        }

    fun folders(): List<String> =
        read {
            select(SELECT_FOLDERS, {}) { it.getString(1) }
        }

    fun rename(id: UUID, title: String): Boolean =
        touchColumn(id, "title = ?") { setString(1, title.ifBlank { Note.DEFAULT_TITLE }) }

    fun setColor(id: UUID, color: String?): Boolean =
        touchColumn(id, "color = ?") { bindNullableString(this, 1, color?.ifBlank { null }) }

    fun setFolder(id: UUID, folder: String?): Boolean =
        touchColumn(id, "folder = ?") { bindNullableString(this, 1, folder?.trim()?.ifBlank { null }) }

    fun setPinned(id: UUID, pinned: Boolean): Boolean =
        mutate {
            execute("UPDATE note SET pinned = ? WHERE id = CAST(? AS UUID)") {
                setBoolean(1, pinned)
                setString(2, id.toString())
            } > 0
        }

    fun setTags(id: UUID, tags: Set<String>): Boolean =
        mutate {
            val normalized = normalizeTags(tags)
            transaction {
                if (selectCreatedAt(id) == null) return@transaction false
                replaceTags(id, normalized)
                execute(TOUCH) {
                    setTimestamp(1, Timestamp.from(now()))
                    setString(2, id.toString())
                }
                true
            }
        }

    fun duplicate(id: UUID): Note? =
        mutate {
            val source = select(SELECT_BY_ID, { setString(1, id.toString()) }, ::readRow).firstOrNull()
                ?: return@mutate null
            val revealed = withBody(source, tagsFor(source.id))
            if (revealed.protected && revealed.bodyWithheld) {
                throw MasterPasswordLockedException("Master password protection is locked")
            }
            val now = now()
            val copy = revealed.copy(
                id = UUID.randomUUID(),
                title = revealed.title + COPY_SUFFIX,
                pinned = false,
                deletedAt = null,
                createdAt = now,
                modifiedAt = now
            )
            saveUnlocked(copy)
        }

    fun moveToTrash(id: UUID): Boolean =
        mutate {
            execute("UPDATE note SET deleted_at = ? WHERE id = CAST(? AS UUID) AND deleted_at IS NULL") {
                setTimestamp(1, Timestamp.from(now()))
                setString(2, id.toString())
            } > 0
        }

    fun restore(id: UUID): Boolean =
        mutate {
            execute("UPDATE note SET deleted_at = NULL WHERE id = CAST(? AS UUID) AND deleted_at IS NOT NULL") {
                setString(1, id.toString())
            } > 0
        }

    fun purge(id: UUID): Boolean =
        mutate {
            transaction {
                val trashed = select(SELECT_TRASHED_ID, { setString(1, id.toString()) }) { it.getString(1) }
                if (trashed.isEmpty()) return@transaction false
                deleteDependents("id = CAST(? AS UUID)") { setString(1, id.toString()) }
                true
            }
        }

    fun emptyTrash(): Int =
        mutate {
            transaction {
                val ids = select(SELECT_TRASHED_IDS, {}) { it.getString(1) }
                ids.forEach { id ->
                    deleteDependents("id = CAST(? AS UUID)") { setString(1, id) }
                }
                ids.size
            }
        }

    fun count(): Int =
        read { select("SELECT count(*) FROM note WHERE deleted_at IS NULL", {}) { it.getInt(1) }.first() }

    private fun saveUnlocked(note: Note): Note {
        val tags = normalizeTags(note.tags)
        val body = note.body ?: ""
        val sealed = if (note.protected) seal(body) else null
        try {
            return transaction {
                insertNote(note, if (note.protected) null else body, micros(note.createdAt), micros(note.modifiedAt))
                if (sealed != null) replaceSecret(note.id, sealed)
                replaceTags(note.id, tags)
                note.copy(tags = tags, createdAt = micros(note.createdAt), modifiedAt = micros(note.modifiedAt))
            }
        } finally {
            sealed?.bytes?.fill(0)
        }
    }

    private fun deleteDependents(noteMatch: String, bind: PreparedStatement.() -> Unit) {
        val ownerMatch = noteMatch.replace("id =", "note_id =")
        execute("DELETE FROM note_secret WHERE $ownerMatch", bind)
        execute("DELETE FROM note_tag WHERE $ownerMatch", bind)
        execute("DELETE FROM note WHERE $noteMatch", bind)
    }

    private fun touchColumn(id: UUID, assignment: String, bind: PreparedStatement.() -> Unit): Boolean =
        mutate {
            execute("UPDATE note SET $assignment, modified_at = ? WHERE id = CAST(? AS UUID)") {
                bind()
                setTimestamp(2, Timestamp.from(now()))
                setString(3, id.toString())
            } > 0
        }

    private fun summaries(sql: String, bind: PreparedStatement.() -> Unit): List<Note> {
        val rows = select(sql, bind, ::readRow)
        if (rows.isEmpty()) return emptyList()
        if (rows.size == 1) {
            val row = rows.single()
            return listOf(row.toNote(null, row.protected, tagsFor(row.id)))
        }
        val tags = loadTags()
        return rows.map { it.toNote(null, it.protected, tags[it.id].orEmpty()) }
    }

    private fun withBody(row: Row, tags: Set<String>): Note {
        if (!row.protected) return row.toNote(row.plainBody ?: "", false, tags)
        val stored = readSecret(row.id) ?: return row.toNote("", false, tags)
        return try {
            val material = protection.reveal(stored)
            try {
                row.toNote(String(material.bytes, Charsets.UTF_8), false, tags)
            } finally {
                material.bytes.fill(0)
            }
        } catch (failure: MasterPasswordLockedException) {
            row.toNote(null, true, tags)
        } finally {
            stored.bytes.fill(0)
        }
    }

    private fun seal(body: String): StoredSecret {
        val bytes = body.toByteArray(Charsets.UTF_8)
        try {
            return protection.protect(SecretMaterial(bytes, SECRET_FORMAT))
        } finally {
            bytes.fill(0)
        }
    }

    private fun readSecret(id: UUID): StoredSecret? =
        select(SELECT_SECRET, { setString(1, id.toString()) }) { rows ->
            StoredSecret(
                protection = SecretProtection.valueOf(rows.getString("protection")),
                format = KeyFormat.valueOf(rows.getString("secret_format")),
                bytes = rows.getBytes("secret_bytes"),
                salt = rows.getBytes("kdf_salt"),
                nonce = rows.getBytes("cipher_nonce")
            )
        }.firstOrNull()

    private fun replaceSecret(id: UUID, secret: StoredSecret) {
        deleteSecret(id)
        execute(INSERT_SECRET) {
            setString(1, id.toString())
            setString(2, secret.protection.name)
            setString(3, secret.format.name)
            setBytes(4, secret.bytes)
            bindNullableBytes(this, 5, secret.salt)
            bindNullableBytes(this, 6, secret.nonce)
        }
    }

    private fun deleteSecret(id: UUID) {
        execute("DELETE FROM note_secret WHERE note_id = CAST(? AS UUID)") { setString(1, id.toString()) }
    }

    private fun replaceTags(id: UUID, tags: Set<String>) {
        execute("DELETE FROM note_tag WHERE note_id = CAST(? AS UUID)") { setString(1, id.toString()) }
        if (tags.isEmpty()) return
        connection.prepareStatement("INSERT INTO note_tag (note_id, tag) VALUES (CAST(? AS UUID), ?)").use { statement ->
            tags.forEach { tag ->
                statement.setString(1, id.toString())
                statement.setString(2, tag)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }

    private fun loadTags(): Map<UUID, Set<String>> {
        val result = LinkedHashMap<UUID, MutableSet<String>>()
        select("SELECT CAST(note_id AS VARCHAR), tag FROM note_tag ORDER BY note_id, tag", {}) {
            UUID.fromString(it.getString(1)) to it.getString(2)
        }.forEach { (id, tag) -> result.getOrPut(id) { LinkedHashSet() }.add(tag) }
        return result
    }

    private fun tagsFor(id: UUID): Set<String> =
        select(
            "SELECT tag FROM note_tag WHERE note_id = CAST(? AS UUID) ORDER BY tag",
            { setString(1, id.toString()) }
        ) { it.getString(1) }.toCollection(LinkedHashSet())

    private fun selectCreatedAt(id: UUID): Instant? =
        select("SELECT created_at FROM note WHERE id = CAST(? AS UUID)", { setString(1, id.toString()) }) {
            it.getTimestamp(1).toInstant()
        }.firstOrNull()

    private fun insertNote(note: Note, plain: String?, createdAt: Instant, modifiedAt: Instant) {
        execute(INSERT_NOTE) {
            setString(1, note.id.toString())
            setString(2, note.title)
            setString(3, note.mode.name)
            setBoolean(4, note.protected)
            bindNullableString(this, 5, plain)
            bindNullableString(this, 6, note.color)
            bindNullableString(this, 7, note.folder)
            setBoolean(8, note.pinned)
            bindNullableTimestamp(this, 9, note.deletedAt?.let(::micros))
            setTimestamp(10, Timestamp.from(createdAt))
            setTimestamp(11, Timestamp.from(modifiedAt))
        }
    }

    private fun updateNote(note: Note, plain: String?, modifiedAt: Instant) {
        execute(UPDATE_NOTE) {
            setString(1, note.title)
            setString(2, note.mode.name)
            setBoolean(3, note.protected)
            bindNullableString(this, 4, plain)
            bindNullableString(this, 5, note.color)
            bindNullableString(this, 6, note.folder)
            setBoolean(7, note.pinned)
            bindNullableTimestamp(this, 8, note.deletedAt?.let(::micros))
            setTimestamp(9, Timestamp.from(modifiedAt))
            setString(10, note.id.toString())
        }
    }

    private fun readRow(rows: ResultSet): Row =
        Row(
            id = UUID.fromString(rows.getString("id")),
            title = rows.getString("title"),
            mode = NoteMode.valueOf(rows.getString("mode")),
            protected = rows.getBoolean("body_protected"),
            plainBody = rows.getString("body_plain"),
            color = rows.getString("color"),
            folder = rows.getString("folder"),
            pinned = rows.getBoolean("pinned"),
            deletedAt = rows.getTimestamp("deleted_at")?.toInstant(),
            createdAt = rows.getTimestamp("created_at").toInstant(),
            modifiedAt = rows.getTimestamp("modified_at").toInstant()
        )

    private class Row(
        val id: UUID,
        val title: String,
        val mode: NoteMode,
        val protected: Boolean,
        val plainBody: String?,
        val color: String?,
        val folder: String?,
        val pinned: Boolean,
        val deletedAt: Instant?,
        val createdAt: Instant,
        val modifiedAt: Instant
    ) {
        fun toNote(body: String?, withheld: Boolean, tags: Set<String>): Note =
            Note(
                id = id,
                title = title,
                mode = mode,
                body = if (protected) body else body ?: plainBody ?: "",
                protected = protected,
                bodyWithheld = withheld,
                tags = tags,
                color = color,
                folder = folder,
                pinned = pinned,
                deletedAt = deletedAt,
                createdAt = createdAt,
                modifiedAt = modifiedAt
            )
    }

    private fun normalizeTags(tags: Set<String>): Set<String> =
        tags.map { it.trim() }.filter { it.isNotEmpty() }.toSortedSet()

    private fun escapeLike(term: String): String =
        term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun now(): Instant = micros(clock.instant())

    private fun micros(instant: Instant): Instant = instant.truncatedTo(ChronoUnit.MICROS)

    private inline fun <T> mutate(block: () -> T): T {
        if (readOnlyReason != null) throw NotesReadOnlyException(readOnlyReason)
        return synchronized(lock) { block() }
    }

    private inline fun <T> read(block: () -> T): T = synchronized(lock) { block() }

    private fun <T> transaction(block: () -> T): T {
        val previous = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (failure: Throwable) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previous
        }
    }

    private fun execute(sql: String, bind: PreparedStatement.() -> Unit): Int =
        connection.prepareStatement(sql).use { statement ->
            statement.bind()
            statement.executeUpdate()
        }

    private fun <T> select(sql: String, bind: PreparedStatement.() -> Unit, read: (ResultSet) -> T): List<T> =
        connection.prepareStatement(sql).use { statement ->
            statement.bind()
            statement.executeQuery().use { rows ->
                val values = ArrayList<T>()
                while (rows.next()) values.add(read(rows))
                values
            }
        }

    private fun bindNullableString(statement: PreparedStatement, index: Int, value: String?) {
        if (value == null) statement.setNull(index, Types.VARCHAR) else statement.setString(index, value)
    }

    private fun bindNullableBytes(statement: PreparedStatement, index: Int, value: ByteArray?) {
        if (value == null) statement.setNull(index, Types.BLOB) else statement.setBytes(index, value)
    }

    private fun bindNullableTimestamp(statement: PreparedStatement, index: Int, value: Instant?) {
        if (value == null) statement.setNull(index, Types.TIMESTAMP) else statement.setTimestamp(index, Timestamp.from(value))
    }

    companion object {
        val SECRET_FORMAT: KeyFormat = KeyFormat.RAW_BASE64
        const val COPY_SUFFIX: String = " (copy)"

        private const val COLUMNS =
            "id, title, mode, body_protected, body_plain, color, folder, pinned, deleted_at, created_at, modified_at"
        private const val ORDER_MODIFIED = "pinned DESC, modified_at DESC, id"
        private const val ORDER_TITLE = "pinned DESC, lower(title), modified_at DESC, id"
        private const val TAG_EXISTS = "EXISTS (SELECT 1 FROM note_tag t WHERE t.note_id = note.id AND t.tag = ?)"
        private const val SELECT_BY_ID = "SELECT $COLUMNS FROM note WHERE id = CAST(? AS UUID)"
        private const val SELECT_TRASHED_ID =
            "SELECT CAST(id AS VARCHAR) FROM note WHERE id = CAST(? AS UUID) AND deleted_at IS NOT NULL"
        private const val SELECT_TRASHED_IDS = "SELECT CAST(id AS VARCHAR) FROM note WHERE deleted_at IS NOT NULL"
        private const val SELECT_TAG_NAMES =
            "SELECT DISTINCT t.tag FROM note_tag t JOIN note n ON n.id = t.note_id " +
                "WHERE n.deleted_at IS NULL ORDER BY t.tag"
        private const val SELECT_FOLDERS =
            "SELECT DISTINCT folder FROM note WHERE deleted_at IS NULL AND folder IS NOT NULL ORDER BY folder"
        private const val TOUCH = "UPDATE note SET modified_at = ? WHERE id = CAST(? AS UUID)"
        private const val INSERT_NOTE =
            "INSERT INTO note (id, title, mode, body_protected, body_plain, color, folder, pinned, deleted_at, " +
                "created_at, modified_at) VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        private const val UPDATE_NOTE =
            "UPDATE note SET title = ?, mode = ?, body_protected = ?, body_plain = ?, color = ?, folder = ?, " +
                "pinned = ?, deleted_at = ?, modified_at = ? WHERE id = CAST(? AS UUID)"
        private const val SELECT_SECRET =
            "SELECT protection, secret_format, secret_bytes, kdf_salt, cipher_nonce FROM note_secret " +
                "WHERE note_id = CAST(? AS UUID)"
        private const val INSERT_SECRET =
            "INSERT INTO note_secret (note_id, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?)"
    }
}
