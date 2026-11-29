package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import com.sk.cryptoutils.persist.secret.SecretProtection
import com.sk.cryptoutils.persist.secret.SecretProtectionService
import com.sk.cryptoutils.persist.secret.StoredSecret
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit

data class SkippedConfiguration(val name: String, val reason: String)

data class ConfigurationLoad(
    val configurations: List<Configuration>,
    val skipped: List<SkippedConfiguration>
) {
    val loadedCount: Int get() = configurations.size
}

class ConfigurationStore(
    private val connection: Connection,
    private val migrator: SchemaMigrator = SchemaMigrator(),
    private val secretProtection: SecretProtectionService? = null
) : ConfigurationRepository {

    private var activeTransaction = false

    override fun schemaVersion(): Int =
        migrator.readSchemaVersion(connection) ?: SchemaMigrator.CURRENT_SCHEMA_VERSION

    override fun loadAll(): ConfigurationLoad {
        val secrets = loadAllSecrets()
        val configurations = ArrayList<Configuration>()
        val skipped = ArrayList<SkippedConfiguration>()
        connection.prepareStatement(SELECT_ALL).use { statement ->
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    val name = rows.getString("name")
                    try {
                        configurations.add(readConfiguration(rows, secrets))
                    } catch (failure: Exception) {
                        skipped.add(SkippedConfiguration(name, failure.message ?: failure.toString()))
                    }
                }
            }
        }
        return ConfigurationLoad(configurations, skipped)
    }

    override fun findById(id: ConfigurationId): Configuration? {
        connection.prepareStatement(SELECT_BY_ID).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                if (!rows.next()) return null
                return readConfiguration(rows, secretsFor(id))
            }
        }
    }

    override fun findByCategory(category: OperationCategory): List<Configuration> {
        val result = ArrayList<Configuration>()
        connection.prepareStatement(SELECT_BY_CATEGORY).use { statement ->
            statement.setString(1, category.name)
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    result.add(readConfiguration(rows, secretsFor(current(rows))))
                }
            }
        }
        return result
    }

    override fun save(configuration: Configuration): Configuration {
        val stored = normalize(configuration)
        runWrite {
            writeConfigurationRow(stored)
            replaceSecrets(stored)
        }
        return stored
    }

    override fun delete(id: ConfigurationId) {
        runWrite {
            deleteSecrets(id)
            connection.prepareStatement(DELETE_CONFIGURATION).use { statement ->
                statement.setString(1, id.toString())
                statement.executeUpdate()
            }
        }
    }

    fun inTransaction(block: (ConfigurationStore) -> Unit) {
        if (activeTransaction) {
            block(this)
            return
        }
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        activeTransaction = true
        try {
            block(this)
            connection.commit()
        } catch (failure: SQLException) {
            connection.rollback()
            throw failure
        } catch (failure: RuntimeException) {
            connection.rollback()
            throw failure
        } finally {
            activeTransaction = false
            connection.autoCommit = previousAutoCommit
        }
    }

    override fun close() {
        connection.close()
    }

    private fun runWrite(block: () -> Unit) {
        if (activeTransaction) block() else inTransaction { block() }
    }

    private fun writeConfigurationRow(configuration: Configuration) {
        val updated = updateConfigurationRow(configuration)
        if (updated == 0) {
            insertConfigurationRow(configuration)
        }
    }

    private fun updateConfigurationRow(configuration: Configuration): Int {
        connection.prepareStatement(UPDATE_CONFIGURATION).use { statement ->
            statement.setString(1, configuration.name)
            setNullableString(statement, 2, configuration.description)
            statement.setString(3, configuration.category.name)
            statement.setString(4, configuration.algorithmId)
            statement.setString(5, ConfigurationCodec.encodeParameters(configuration.parameters))
            setNullableString(statement, 6, configuration.keyId)
            setNullableString(statement, 7, ConfigurationCodec.keyKind(configuration.keyMaterial))
            setNullableString(statement, 8, ConfigurationCodec.publicFormat(configuration.keyMaterial))
            setNullableBytes(statement, 9, ConfigurationCodec.publicBytes(configuration.keyMaterial))
            setNullableString(statement, 10, ConfigurationCodec.encodeKeyMeta(configuration.keyMaterial))
            statement.setTimestamp(11, Timestamp.from(configuration.modifiedAt))
            statement.setString(12, configuration.id.toString())
            return statement.executeUpdate()
        }
    }

    private fun insertConfigurationRow(configuration: Configuration) {
        connection.prepareStatement(INSERT_CONFIGURATION).use { statement ->
            statement.setString(1, configuration.id.toString())
            statement.setString(2, configuration.name)
            setNullableString(statement, 3, configuration.description)
            statement.setString(4, configuration.category.name)
            statement.setString(5, configuration.algorithmId)
            statement.setString(6, ConfigurationCodec.encodeParameters(configuration.parameters))
            setNullableString(statement, 7, configuration.keyId)
            setNullableString(statement, 8, ConfigurationCodec.keyKind(configuration.keyMaterial))
            setNullableString(statement, 9, ConfigurationCodec.publicFormat(configuration.keyMaterial))
            setNullableBytes(statement, 10, ConfigurationCodec.publicBytes(configuration.keyMaterial))
            setNullableString(statement, 11, ConfigurationCodec.encodeKeyMeta(configuration.keyMaterial))
            statement.setTimestamp(12, Timestamp.from(configuration.createdAt))
            statement.setTimestamp(13, Timestamp.from(configuration.modifiedAt))
            statement.executeUpdate()
        }
    }

    private fun replaceSecrets(configuration: Configuration) {
        deleteSecrets(configuration.id)
        val rows = ConfigurationCodec.secretsOf(configuration.keyMaterial)
        if (rows.isEmpty()) return
        connection.prepareStatement(INSERT_SECRET).use { statement ->
            for (row in rows) {
                val sealed = sealSecret(row)
                statement.setString(1, configuration.id.toString())
                statement.setString(2, row.role)
                statement.setString(3, sealed.protection.name)
                statement.setString(4, sealed.format.name)
                statement.setBytes(5, sealed.bytes)
                setNullableBytes(statement, 6, sealed.salt)
                setNullableBytes(statement, 7, sealed.nonce)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }

    private fun sealSecret(row: SecretRow): StoredSecret {
        val service = secretProtection
        if (service == null || !service.enabled) {
            return StoredSecret(SecretProtection.PLAINTEXT, row.format, row.bytes.copyOf(), null, null)
        }
        return service.protect(SecretMaterial(row.bytes, row.format))
    }

    private fun deleteSecrets(id: ConfigurationId) {
        connection.prepareStatement(DELETE_SECRETS).use { statement ->
            statement.setString(1, id.toString())
            statement.executeUpdate()
        }
    }

    private fun readConfiguration(
        rows: ResultSet,
        secrets: Map<String, Map<String, SecretMaterial>>
    ): Configuration {
        val id = ConfigurationId.parse(rows.getString("id"))
        val keyMaterial = ConfigurationCodec.buildKeyMaterial(
            kind = rows.getString("key_kind"),
            publicFormat = rows.getString("public_key_format"),
            publicBytes = rows.getBytes("public_key_bytes"),
            metaJson = rows.getString("certificate_chain_json"),
            secrets = secrets[id.toString()] ?: emptyMap()
        )
        return Configuration(
            id = id,
            name = rows.getString("name"),
            description = rows.getString("description"),
            category = OperationCategory.valueOf(rows.getString("category")),
            algorithmId = rows.getString("algorithm_id"),
            parameters = ConfigurationCodec.decodeParameters(rows.getString("parameters_json")),
            keyId = rows.getString("key_id"),
            keyMaterial = keyMaterial,
            createdAt = rows.getTimestamp("created_at").toInstant(),
            modifiedAt = rows.getTimestamp("modified_at").toInstant()
        )
    }

    private fun loadAllSecrets(): Map<String, Map<String, SecretMaterial>> {
        val result = HashMap<String, MutableMap<String, SecretMaterial>>()
        connection.prepareStatement(SELECT_ALL_SECRETS).use { statement ->
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    val owner = rows.getString("configuration_id")
                    val role = rows.getString("secret_role")
                    val revealed = revealRow(rows) ?: continue
                    result.getOrPut(owner) { LinkedHashMap() }[role] = revealed
                }
            }
        }
        return result
    }

    private fun secretsFor(id: ConfigurationId): Map<String, Map<String, SecretMaterial>> {
        val bucket = LinkedHashMap<String, SecretMaterial>()
        connection.prepareStatement(SELECT_SECRETS).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    val role = rows.getString("secret_role")
                    val revealed = revealRow(rows) ?: continue
                    bucket[role] = revealed
                }
            }
        }
        return mapOf(id.toString() to bucket)
    }

    private fun revealRow(rows: ResultSet): SecretMaterial? =
        try {
            revealSecret(readStoredSecret(rows))
        } catch (failure: Exception) {
            null
        }

    private fun readStoredSecret(rows: ResultSet): StoredSecret =
        StoredSecret(
            protection = SecretProtection.valueOf(rows.getString("protection")),
            format = KeyFormat.valueOf(rows.getString("secret_format")),
            bytes = rows.getBytes("secret_bytes"),
            salt = rows.getBytes("kdf_salt"),
            nonce = rows.getBytes("cipher_nonce")
        )

    private fun revealSecret(stored: StoredSecret): SecretMaterial {
        if (stored.protection == SecretProtection.PLAINTEXT) {
            return SecretMaterial(stored.bytes.copyOf(), stored.format)
        }
        val service = secretProtection
            ?: throw IllegalStateException("Secret protection is required to reveal a sealed secret")
        return service.reveal(stored)
    }

    private fun current(rows: ResultSet): ConfigurationId =
        ConfigurationId.parse(rows.getString("id"))

    private fun normalize(configuration: Configuration): Configuration =
        configuration.copy(
            createdAt = configuration.createdAt.truncatedTo(ChronoUnit.MICROS),
            modifiedAt = configuration.modifiedAt.truncatedTo(ChronoUnit.MICROS)
        )

    private fun setNullableString(
        statement: java.sql.PreparedStatement,
        index: Int,
        value: String?
    ) {
        if (value == null) statement.setNull(index, java.sql.Types.VARCHAR)
        else statement.setString(index, value)
    }

    private fun setNullableBytes(
        statement: java.sql.PreparedStatement,
        index: Int,
        value: ByteArray?
    ) {
        if (value == null) statement.setNull(index, java.sql.Types.BLOB)
        else statement.setBytes(index, value)
    }

    companion object {
        private const val COLUMNS =
            "id, name, description, category, algorithm_id, parameters_json, " +
                "key_id, key_kind, public_key_format, public_key_bytes, " +
                "certificate_chain_json, created_at, modified_at"

        private const val SELECT_ALL =
            "SELECT $COLUMNS FROM configuration ORDER BY name"
        private const val SELECT_BY_ID =
            "SELECT $COLUMNS FROM configuration WHERE id = CAST(? AS UUID)"
        private const val SELECT_BY_CATEGORY =
            "SELECT $COLUMNS FROM configuration WHERE category = ? ORDER BY name"

        private const val INSERT_CONFIGURATION =
            "INSERT INTO configuration ($COLUMNS) VALUES " +
                "(CAST(? AS UUID), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"

        private const val UPDATE_CONFIGURATION =
            "UPDATE configuration SET " +
                "name = ?, description = ?, category = ?, algorithm_id = ?, " +
                "parameters_json = ?, key_id = ?, key_kind = ?, " +
                "public_key_format = ?, public_key_bytes = ?, " +
                "certificate_chain_json = ?, modified_at = ? " +
                "WHERE id = CAST(? AS UUID)"

        private const val DELETE_CONFIGURATION =
            "DELETE FROM configuration WHERE id = CAST(? AS UUID)"

        private const val INSERT_SECRET =
            "INSERT INTO configuration_secret " +
                "(configuration_id, secret_role, protection, secret_format, " +
                "secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?, ?)"

        private const val DELETE_SECRETS =
            "DELETE FROM configuration_secret WHERE configuration_id = CAST(? AS UUID)"

        private const val SELECT_ALL_SECRETS =
            "SELECT configuration_id, secret_role, protection, secret_format, " +
                "secret_bytes, kdf_salt, cipher_nonce FROM configuration_secret"

        private const val SELECT_SECRETS =
            "SELECT secret_role, protection, secret_format, secret_bytes, " +
                "kdf_salt, cipher_nonce " +
                "FROM configuration_secret WHERE configuration_id = CAST(? AS UUID)"
    }
}
