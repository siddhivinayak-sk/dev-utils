package com.sk.devutils.persist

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
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.swing.SwingUtilities

class PresetStore(
    private val connection: Connection,
    private val secretProtection: SecretProtectionService,
    private val schema: SessionSchema = SessionSchema(),
    private val codec: SessionCodec = SessionCodec(SessionPolicy().maxTabContentBytes)
) {

    private val lock = Any()
    private var schemaReady = false

    fun list(utilityId: String? = null): List<PresetSummary> =
        access {
            val roles = readAllSecretRoles()
            val presets = if (utilityId == null) {
                select(SELECT_ALL, {}, ::readPreset)
            } else {
                select(SELECT_BY_UTILITY, { setString(1, utilityId) }, ::readPreset)
            }
            presets.map { PresetSummary(it, roles[it.id].orEmpty()) }
        }

    fun find(utilityId: String, key: String): PresetLoad? =
        access {
            val preset = select(SELECT_BY_KEY, {
                setString(1, utilityId)
                setString(2, PresetKeys.fold(key))
            }, ::readPreset).firstOrNull()
            preset?.let(::withSecrets)
        }

    fun findById(id: UUID): PresetLoad? =
        access { selectById(id)?.let(::withSecrets) }

    fun save(preset: Preset): PresetSaveOutcome =
        access {
            val check = PresetKeys.check(preset.key)
            if (check is PresetKeys.Check.Invalid) return@access InvalidPresetKey(check.problem)
            val valid = check as PresetKeys.Check.Valid
            val overlap = preset.options.keys.intersect(preset.secrets.keys)
            require(overlap.isEmpty()) { "Secret roles must not also be stored as options: $overlap" }
            val normalized = normalize(preset.copy(key = valid.key))
            val sealed = try {
                seal(normalized.secrets)
            } catch (failure: MasterPasswordLockedException) {
                return@access PresetSecretsLocked
            }
            try {
                SqlTransaction.run(connection) { write(normalized, valid.folded, sealed) }
            } finally {
                sealed.values.forEach { it.bytes.fill(0) }
            }
        }

    fun saveAll(presets: List<Preset>): PresetBatchOutcome =
        access {
            val checked = ArrayList<Pair<Preset, String>>(presets.size)
            presets.forEachIndexed { index, preset ->
                val check = PresetKeys.check(preset.key)
                if (check is PresetKeys.Check.Invalid) return@access PresetBatchRejected(index, InvalidPresetKey(check.problem))
                val valid = check as PresetKeys.Check.Valid
                val overlap = preset.options.keys.intersect(preset.secrets.keys)
                require(overlap.isEmpty()) { "Secret roles must not also be stored as options: $overlap" }
                checked += normalize(preset.copy(key = valid.key)) to valid.folded
            }
            val sealed = ArrayList<Map<String, StoredSecret>>(checked.size)
            try {
                checked.forEachIndexed { index, (preset, _) ->
                    try {
                        sealed += seal(preset.secrets)
                    } catch (failure: MasterPasswordLockedException) {
                        return@access PresetBatchRejected(index, PresetSecretsLocked)
                    }
                }
                try {
                    SqlTransaction.run(connection) { writeAll(checked, sealed) }
                } catch (abort: BatchAbort) {
                    PresetBatchRejected(abort.index, abort.outcome)
                }
            } finally {
                sealed.forEach { secrets -> secrets.values.forEach { it.bytes.fill(0) } }
            }
        }

    fun rename(id: UUID, newKey: String, at: Instant): PresetRenameOutcome =
        access {
            when (val check = PresetKeys.check(newKey)) {
                is PresetKeys.Check.Invalid -> InvalidPresetKey(check.problem)
                is PresetKeys.Check.Valid -> SqlTransaction.run(connection) { writeKey(id, check, at) }
            }
        }

    fun delete(id: UUID): Boolean =
        access {
            SqlTransaction.run(connection) {
                execute(DELETE_SECRETS) { setString(1, id.toString()) }
                execute(DELETE_PRESET) { setString(1, id.toString()) } > 0
            }
        }

    fun touch(id: UUID, at: Instant): Boolean =
        access {
            execute(TOUCH_PRESET) {
                setTimestamp(1, Timestamp.from(micros(at)))
                setString(2, id.toString())
            } > 0
        }

    fun <T> exclusive(block: () -> T): T = access(block)

    private inline fun <T> access(block: () -> T): T {
        check(!SwingUtilities.isEventDispatchThread()) { "PresetStore must not be called on the event dispatch thread" }
        return synchronized(lock) {
            ensureSchema()
            block()
        }
    }

    private fun ensureSchema() {
        if (!schemaReady) {
            schema.apply(connection)
            schemaReady = true
        }
    }

    private fun write(preset: Preset, folded: String, sealed: Map<String, StoredSecret>): PresetSaveOutcome {
        val holder = keyHolder(preset.utilityId, folded, preset.id)
        if (holder != null) return PresetKeyTaken(preset.key, holder)
        val createdAt = existingCreatedAt(preset.id)
        if (createdAt == null) insertPreset(preset, folded) else updatePreset(preset, folded)
        replaceSecrets(preset.id, sealed)
        return PresetSaved(preset.copy(createdAt = createdAt ?: preset.createdAt))
    }

    private fun writeAll(checked: List<Pair<Preset, String>>, sealed: List<Map<String, StoredSecret>>): PresetBatchOutcome {
        val saved = ArrayList<Preset>(checked.size)
        checked.forEachIndexed { index, (preset, folded) ->
            when (val outcome = write(preset, folded, sealed[index])) {
                is PresetSaved -> saved += outcome.preset
                else -> throw BatchAbort(index, outcome)
            }
        }
        return PresetBatchSaved(saved)
    }

    private class BatchAbort(val index: Int, val outcome: PresetSaveOutcome) : RuntimeException(null, null, false, false)

    private fun writeKey(id: UUID, check: PresetKeys.Check.Valid, at: Instant): PresetRenameOutcome {
        val current = selectById(id) ?: return PresetNotFound
        val holder = keyHolder(current.utilityId, check.folded, id)
        if (holder != null) return PresetKeyTaken(check.key, holder)
        val modifiedAt = micros(at)
        execute(RENAME_PRESET) {
            setString(1, check.key)
            setString(2, check.folded)
            setTimestamp(3, Timestamp.from(modifiedAt))
            setString(4, id.toString())
        }
        val renamed = current.copy(key = check.key, modifiedAt = modifiedAt)
        return PresetRenamed(PresetSummary(renamed, readSecretRoles(id)), current.key)
    }

    private fun insertPreset(preset: Preset, folded: String) {
        execute(INSERT_PRESET) {
            setString(1, preset.id.toString())
            bindColumns(this, 2, preset, folded)
            setTimestamp(13, Timestamp.from(preset.createdAt))
        }
    }

    private fun updatePreset(preset: Preset, folded: String) {
        execute(UPDATE_PRESET) {
            bindColumns(this, 1, preset, folded)
            setString(12, preset.id.toString())
        }
    }

    private fun bindColumns(statement: PreparedStatement, first: Int, preset: Preset, folded: String) {
        statement.setString(first, preset.utilityId)
        statement.setString(first + 1, preset.key)
        statement.setString(first + 2, folded)
        bindNullableString(statement, first + 3, preset.description)
        statement.setString(first + 4, codec.encodeStringMap(preset.options))
        bindNullableString(statement, first + 5, preset.inputText)
        bindNullableString(statement, first + 6, preset.secondaryText)
        statement.setString(first + 7, preset.charset)
        statement.setBoolean(first + 8, preset.autoRun)
        statement.setTimestamp(first + 9, Timestamp.from(preset.modifiedAt))
        bindNullableTimestamp(statement, first + 10, preset.lastUsedAt)
    }

    private fun replaceSecrets(id: UUID, sealed: Map<String, StoredSecret>) {
        execute(DELETE_SECRETS) { setString(1, id.toString()) }
        if (sealed.isEmpty()) return
        connection.prepareStatement(INSERT_SECRET).use { statement ->
            for ((role, secret) in sealed) {
                statement.setString(1, id.toString())
                statement.setString(2, role)
                statement.setString(3, secret.protection.name)
                statement.setString(4, secret.format.name)
                statement.setBytes(5, secret.bytes)
                bindNullableBytes(statement, 6, secret.salt)
                bindNullableBytes(statement, 7, secret.nonce)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }

    private fun seal(secrets: Map<String, String>): Map<String, StoredSecret> {
        val sealed = LinkedHashMap<String, StoredSecret>()
        try {
            for ((role, value) in secrets) {
                val bytes = value.toByteArray(Charsets.UTF_8)
                try {
                    sealed[role] = secretProtection.protect(SecretMaterial(bytes, SECRET_FORMAT))
                } finally {
                    bytes.fill(0)
                }
            }
        } catch (failure: Exception) {
            sealed.values.forEach { it.bytes.fill(0) }
            throw failure
        }
        return sealed
    }

    private fun withSecrets(preset: Preset): PresetLoad {
        val stored = readSecrets(preset.id)
        if (stored.isEmpty()) return PresetLoad(preset, PresetSecrets.None)
        val values = LinkedHashMap<String, String>()
        try {
            for ((role, secret) in stored) {
                val material = secretProtection.reveal(secret)
                try {
                    values[role] = String(material.bytes, Charsets.UTF_8)
                } finally {
                    material.bytes.fill(0)
                }
            }
        } catch (failure: MasterPasswordLockedException) {
            return PresetLoad(preset, PresetSecrets.Locked(LinkedHashSet(stored.keys)))
        } finally {
            stored.values.forEach { it.bytes.fill(0) }
        }
        return PresetLoad(preset.copy(secrets = values), PresetSecrets.Revealed(values))
    }

    private fun selectById(id: UUID): Preset? =
        select(SELECT_BY_ID, { setString(1, id.toString()) }, ::readPreset).firstOrNull()

    private fun keyHolder(utilityId: String, folded: String, exclude: UUID): UUID? =
        select(SELECT_KEY_HOLDER, {
            setString(1, utilityId)
            setString(2, folded)
            setString(3, exclude.toString())
        }) { UUID.fromString(it.getString("id")) }.firstOrNull()

    private fun existingCreatedAt(id: UUID): Instant? =
        select(SELECT_CREATED_AT, { setString(1, id.toString()) }) {
            it.getTimestamp("created_at").toInstant()
        }.firstOrNull()

    private fun readSecrets(id: UUID): Map<String, StoredSecret> =
        select(SELECT_SECRETS, { setString(1, id.toString()) }) { rows ->
            rows.getString("secret_role") to StoredSecret(
                protection = SecretProtection.valueOf(rows.getString("protection")),
                format = KeyFormat.valueOf(rows.getString("secret_format")),
                bytes = rows.getBytes("secret_bytes"),
                salt = rows.getBytes("kdf_salt"),
                nonce = rows.getBytes("cipher_nonce")
            )
        }.toMap(LinkedHashMap())

    private fun readSecretRoles(id: UUID): Set<String> =
        select(SELECT_SECRET_ROLES, { setString(1, id.toString()) }) { it.getString("secret_role") }
            .toCollection(LinkedHashSet())

    private fun readAllSecretRoles(): Map<UUID, Set<String>> {
        val result = LinkedHashMap<UUID, MutableSet<String>>()
        select(SELECT_ALL_SECRET_ROLES, {}) { rows ->
            UUID.fromString(rows.getString("configuration_id")) to rows.getString("secret_role")
        }.forEach { (id, role) -> result.getOrPut(id) { LinkedHashSet() }.add(role) }
        return result
    }

    private fun readPreset(rows: ResultSet): Preset =
        Preset(
            id = UUID.fromString(rows.getString("id")),
            utilityId = rows.getString("utility_id"),
            key = rows.getString("preset_key"),
            description = rows.getString("description"),
            options = codec.decodeStringMap(rows.getString("options_json")),
            secrets = emptyMap(),
            inputText = rows.getString("input_text"),
            secondaryText = rows.getString("secondary_text"),
            charset = rows.getString("charset"),
            autoRun = rows.getBoolean("auto_run"),
            createdAt = rows.getTimestamp("created_at").toInstant(),
            modifiedAt = rows.getTimestamp("modified_at").toInstant(),
            lastUsedAt = rows.getTimestamp("last_used_at")?.toInstant()
        )

    private fun normalize(preset: Preset): Preset =
        preset.copy(
            createdAt = micros(preset.createdAt),
            modifiedAt = micros(preset.modifiedAt),
            lastUsedAt = preset.lastUsedAt?.let(::micros)
        )

    private fun micros(instant: Instant): Instant = instant.truncatedTo(ChronoUnit.MICROS)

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

        private const val COLUMNS =
            "id, utility_id, preset_key, preset_key_folded, description, options_json, input_text, " +
                "secondary_text, charset, auto_run, created_at, modified_at, last_used_at"

        private const val SELECT_ALL =
            "SELECT $COLUMNS FROM utility_preset ORDER BY utility_id, preset_key_folded"
        private const val SELECT_BY_UTILITY =
            "SELECT $COLUMNS FROM utility_preset WHERE utility_id = ? ORDER BY preset_key_folded"
        private const val SELECT_BY_KEY =
            "SELECT $COLUMNS FROM utility_preset WHERE utility_id = ? AND preset_key_folded = ?"
        private const val SELECT_BY_ID =
            "SELECT $COLUMNS FROM utility_preset WHERE id = CAST(? AS UUID)"
        private const val SELECT_KEY_HOLDER =
            "SELECT id FROM utility_preset WHERE utility_id = ? AND preset_key_folded = ? AND id <> CAST(? AS UUID)"
        private const val SELECT_CREATED_AT =
            "SELECT created_at FROM utility_preset WHERE id = CAST(? AS UUID)"

        private const val INSERT_PRESET =
            "INSERT INTO utility_preset (id, utility_id, preset_key, preset_key_folded, description, options_json, " +
                "input_text, secondary_text, charset, auto_run, modified_at, last_used_at, created_at) " +
                "VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        private const val UPDATE_PRESET =
            "UPDATE utility_preset SET utility_id = ?, preset_key = ?, preset_key_folded = ?, description = ?, " +
                "options_json = ?, input_text = ?, secondary_text = ?, charset = ?, auto_run = ?, " +
                "modified_at = ?, last_used_at = ? WHERE id = CAST(? AS UUID)"
        private const val RENAME_PRESET =
            "UPDATE utility_preset SET preset_key = ?, preset_key_folded = ?, modified_at = ? " +
                "WHERE id = CAST(? AS UUID)"
        private const val TOUCH_PRESET =
            "UPDATE utility_preset SET last_used_at = ? WHERE id = CAST(? AS UUID)"
        private const val DELETE_PRESET =
            "DELETE FROM utility_preset WHERE id = CAST(? AS UUID)"

        private const val SELECT_SECRETS =
            "SELECT secret_role, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce " +
                "FROM utility_preset_secret WHERE configuration_id = CAST(? AS UUID) ORDER BY secret_role"
        private const val SELECT_SECRET_ROLES =
            "SELECT secret_role FROM utility_preset_secret WHERE configuration_id = CAST(? AS UUID) " +
                "ORDER BY secret_role"
        private const val SELECT_ALL_SECRET_ROLES =
            "SELECT configuration_id, secret_role FROM utility_preset_secret ORDER BY configuration_id, secret_role"
        private const val INSERT_SECRET =
            "INSERT INTO utility_preset_secret (configuration_id, secret_role, protection, secret_format, " +
                "secret_bytes, kdf_salt, cipher_nonce) VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?, ?)"
        private const val DELETE_SECRETS =
            "DELETE FROM utility_preset_secret WHERE configuration_id = CAST(? AS UUID)"
    }
}
