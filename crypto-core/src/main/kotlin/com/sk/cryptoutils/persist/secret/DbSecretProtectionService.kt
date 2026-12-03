package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.persist.store.Json
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.SQLException
import java.sql.Types
import java.util.Base64

class DbSecretProtectionService(
    private val connection: Connection,
    private val random: SecureRandom = SecureRandomFactory.shared(),
    private val sleeper: BackOffSleeper = BackOffSleeper { Thread.sleep(it) },
    tables: List<SecretTable> = listOf(SecretTable.CONFIGURATION)
) : SecretProtectionService {

    private val tables: List<SecretTable> = tables.toList()

    private var protectionEnabled = false
    private var derivedKey: ByteArray? = null
    private var activeSalt: ByteArray? = null
    private var activeParameters: KdfParameters? = null
    private var verifier: ByteArray? = null
    private var nextBackOffMillis = INITIAL_BACK_OFF_MILLIS

    init {
        require(this.tables.isNotEmpty()) { "At least one secret table is required" }
        require(this.tables.distinct().size == this.tables.size) { "Secret tables must be distinct" }
        loadState()
    }

    override val enabled: Boolean get() = protectionEnabled

    override val unlocked: Boolean get() = derivedKey != null

    override fun protect(secret: SecretMaterial): StoredSecret {
        if (!protectionEnabled) {
            return StoredSecret(SecretProtection.PLAINTEXT, secret.representation, secret.bytes.copyOf(), null, null)
        }
        val key = requireUnlockedKey()
        val salt = activeSalt ?: throw MasterPasswordLockedException(LOCKED_MESSAGE)
        val nonce = SecretSealer.newNonce(random)
        val sealed = SecretSealer.seal(key, nonce, secret.bytes)
        return StoredSecret(SecretProtection.AESGCM, secret.representation, sealed, salt.copyOf(), nonce)
    }

    override fun reveal(stored: StoredSecret): SecretMaterial {
        if (stored.protection == SecretProtection.PLAINTEXT) {
            return SecretMaterial(stored.bytes.copyOf(), stored.format)
        }
        val key = requireUnlockedKey()
        val nonce = stored.nonce ?: throw IllegalArgumentException("Sealed secret is missing its nonce")
        val plaintext = SecretSealer.open(key, nonce, stored.bytes)
        return SecretMaterial(plaintext, stored.format)
    }

    override fun enable(master: CharArray) {
        try {
            check(!protectionEnabled) { "Master password protection is already enabled" }
            requireMinimumLength(master)
            requireTablesPresent()
            val parameters = newParameters()
            val key = MasterKeyDerivation.deriveKey(master, parameters)
            val verifierBytes = buildVerifier(key)
            try {
                inTransaction {
                    sealAllPlaintextSecrets(key, parameters.salt)
                    writeMeta(true, parameters, verifierBytes)
                }
            } catch (failure: Exception) {
                key.fill(0)
                throw failure
            }
            setActiveState(key, parameters, verifierBytes)
        } finally {
            master.fill('\u0000')
        }
    }

    override fun disable(master: CharArray) {
        try {
            check(protectionEnabled) { NOT_ENABLED_MESSAGE }
            requireTablesPresent()
            val key = unlockKey(master)
            try {
                inTransaction {
                    revealAllSealedSecrets(key)
                    writeMeta(false, null, null)
                }
            } catch (failure: Exception) {
                key.fill(0)
                throw failure
            }
            key.fill(0)
            clearActiveState()
        } finally {
            master.fill('\u0000')
        }
    }

    override fun changePassword(current: CharArray, next: CharArray) {
        try {
            check(protectionEnabled) { NOT_ENABLED_MESSAGE }
            requireMinimumLength(next)
            requireTablesPresent()
            val currentKey = unlockKey(current)
            val parameters = newParameters()
            val nextKey = MasterKeyDerivation.deriveKey(next, parameters)
            val verifierBytes = buildVerifier(nextKey)
            try {
                inTransaction {
                    reSealAllSecrets(currentKey, nextKey, parameters.salt)
                    writeMeta(true, parameters, verifierBytes)
                }
            } catch (failure: Exception) {
                currentKey.fill(0)
                nextKey.fill(0)
                throw failure
            }
            currentKey.fill(0)
            setActiveState(nextKey, parameters, verifierBytes)
        } finally {
            current.fill('\u0000')
            next.fill('\u0000')
        }
    }

    override fun unlock(master: CharArray) {
        try {
            check(protectionEnabled) { NOT_ENABLED_MESSAGE }
            val parameters = activeParameters ?: throw MasterPasswordStateException(METADATA_MESSAGE)
            val verifierBytes = verifier ?: throw MasterPasswordStateException(METADATA_MESSAGE)
            val key = unlockKey(master)
            setActiveState(key, parameters, verifierBytes)
        } finally {
            master.fill('\u0000')
        }
    }

    override fun lock() {
        derivedKey?.fill(0)
        derivedKey = null
        activeSalt = null
    }

    private fun requireUnlockedKey(): ByteArray =
        derivedKey ?: throw MasterPasswordLockedException(LOCKED_MESSAGE)

    private fun unlockKey(master: CharArray): ByteArray {
        val parameters = activeParameters ?: throw MasterPasswordStateException(METADATA_MESSAGE)
        val expected = verifier ?: throw MasterPasswordStateException(METADATA_MESSAGE)
        val key = MasterKeyDerivation.deriveKey(master, parameters)
        if (!verifyKey(key, expected)) {
            key.fill(0)
            applyBackOff()
            throw WrongMasterPasswordException("The master password is incorrect")
        }
        nextBackOffMillis = INITIAL_BACK_OFF_MILLIS
        return key
    }

    private fun applyBackOff() {
        val delay = nextBackOffMillis
        nextBackOffMillis = (nextBackOffMillis * 2).coerceAtMost(MAX_BACK_OFF_MILLIS)
        sleeper.sleep(delay)
    }

    private fun buildVerifier(key: ByteArray): ByteArray {
        val nonce = SecretSealer.newNonce(random)
        val sealed = SecretSealer.seal(key, nonce, VERIFIER_TOKEN)
        return nonce + sealed
    }

    private fun verifyKey(key: ByteArray, verifierBytes: ByteArray): Boolean {
        if (verifierBytes.size <= SecretSealer.NONCE_LENGTH) return false
        val nonce = verifierBytes.copyOfRange(0, SecretSealer.NONCE_LENGTH)
        val sealed = verifierBytes.copyOfRange(SecretSealer.NONCE_LENGTH, verifierBytes.size)
        return try {
            val opened = SecretSealer.open(key, nonce, sealed)
            MessageDigest.isEqual(opened, VERIFIER_TOKEN)
        } catch (failure: GeneralSecurityException) {
            false
        }
    }

    private fun newParameters(): KdfParameters =
        KdfParameters(
            salt = ByteArray(MasterKeyDerivation.SALT_LENGTH).also { random.nextBytes(it) },
            memoryKib = MasterKeyDerivation.DEFAULT_MEMORY_KIB,
            iterations = MasterKeyDerivation.DEFAULT_ITERATIONS,
            parallelism = MasterKeyDerivation.DEFAULT_PARALLELISM
        )

    private fun setActiveState(key: ByteArray, parameters: KdfParameters, verifierBytes: ByteArray) {
        derivedKey?.fill(0)
        protectionEnabled = true
        derivedKey = key
        activeSalt = parameters.salt
        activeParameters = parameters
        verifier = verifierBytes
    }

    private fun clearActiveState() {
        derivedKey?.fill(0)
        protectionEnabled = false
        derivedKey = null
        activeSalt = null
        activeParameters = null
        verifier = null
    }

    private fun sealAllPlaintextSecrets(key: ByteArray, salt: ByteArray) {
        tables.forEach { sealPlaintextSecrets(it, key, salt) }
    }

    private fun revealAllSealedSecrets(key: ByteArray) {
        tables.forEach { revealSealedSecrets(it, key) }
    }

    private fun reSealAllSecrets(currentKey: ByteArray, nextKey: ByteArray, salt: ByteArray) {
        tables.forEach { reSealSecrets(it, currentKey, nextKey, salt) }
    }

    private fun sealPlaintextSecrets(table: SecretTable, key: ByteArray, salt: ByteArray) {
        val rows = selectSecrets(table, SecretProtection.PLAINTEXT.name, false)
        connection.prepareStatement(updateSql(table)).use { statement ->
            for (row in rows) {
                val nonce = SecretSealer.newNonce(random)
                val sealed = SecretSealer.seal(key, nonce, row.bytes)
                statement.setString(1, SecretProtection.AESGCM.name)
                statement.setBytes(2, sealed)
                statement.setBytes(3, salt)
                statement.setBytes(4, nonce)
                bindKey(statement, table, row)
                statement.addBatch()
                row.bytes.fill(0)
            }
            statement.executeBatch()
        }
    }

    private fun revealSealedSecrets(table: SecretTable, key: ByteArray) {
        val rows = selectSecrets(table, SecretProtection.AESGCM.name, true)
        val revealed = ArrayList<ByteArray>()
        connection.prepareStatement(updateSql(table)).use { statement ->
            try {
                for (row in rows) {
                    val nonce = row.nonce ?: throw MasterPasswordStateException("Sealed secret is missing its nonce")
                    val plaintext = SecretSealer.open(key, nonce, row.bytes)
                    revealed.add(plaintext)
                    statement.setString(1, SecretProtection.PLAINTEXT.name)
                    statement.setBytes(2, plaintext)
                    statement.setNull(3, Types.BLOB)
                    statement.setNull(4, Types.BLOB)
                    bindKey(statement, table, row)
                    statement.addBatch()
                }
                statement.executeBatch()
            } finally {
                revealed.forEach { it.fill(0) }
            }
        }
    }

    private fun reSealSecrets(table: SecretTable, currentKey: ByteArray, nextKey: ByteArray, salt: ByteArray) {
        val rows = selectSecrets(table, SecretProtection.AESGCM.name, true)
        connection.prepareStatement(updateSql(table)).use { statement ->
            for (row in rows) {
                val nonce = row.nonce ?: throw MasterPasswordStateException("Sealed secret is missing its nonce")
                val plaintext = SecretSealer.open(currentKey, nonce, row.bytes)
                val nextNonce = SecretSealer.newNonce(random)
                val sealed = SecretSealer.seal(nextKey, nextNonce, plaintext)
                statement.setString(1, SecretProtection.AESGCM.name)
                statement.setBytes(2, sealed)
                statement.setBytes(3, salt)
                statement.setBytes(4, nextNonce)
                bindKey(statement, table, row)
                statement.addBatch()
                plaintext.fill(0)
            }
            statement.executeBatch()
        }
    }

    private fun updateSql(table: SecretTable): String {
        val role = table.roleColumn?.let { " AND $it = ?" } ?: ""
        return "UPDATE ${table.name} SET protection = ?, secret_bytes = ?, kdf_salt = ?, cipher_nonce = ? " +
            "WHERE ${table.ownerColumn} = CAST(? AS UUID)$role"
    }

    private fun selectSql(table: SecretTable): String {
        val columns = listOfNotNull(table.ownerColumn, table.roleColumn, "secret_bytes", "cipher_nonce")
        return "SELECT ${columns.joinToString(", ")} FROM ${table.name} WHERE protection = ?"
    }

    private fun bindKey(statement: java.sql.PreparedStatement, table: SecretTable, row: SecretRowRef) {
        statement.setString(5, row.configurationId)
        if (table.roleColumn != null) statement.setString(6, row.role)
    }

    private fun requireTablesPresent() {
        for (table in tables) {
            try {
                connection.prepareStatement(PROBE_TABLE.format(table.name)).use { it.executeQuery().close() }
            } catch (failure: SQLException) {
                throw MasterPasswordStateException("Secret table ${table.name} is missing")
            }
        }
    }

    private fun selectSecrets(table: SecretTable, protection: String, withNonce: Boolean): List<SecretRowRef> {
        val rows = ArrayList<SecretRowRef>()
        connection.prepareStatement(selectSql(table)).use { statement ->
            statement.setString(1, protection)
            statement.executeQuery().use { result ->
                while (result.next()) {
                    rows.add(
                        SecretRowRef(
                            configurationId = result.getString(table.ownerColumn),
                            role = table.roleColumn?.let { result.getString(it) },
                            bytes = result.getBytes("secret_bytes"),
                            nonce = if (withNonce) result.getBytes("cipher_nonce") else null
                        )
                    )
                }
            }
        }
        return rows
    }

    private fun writeMeta(enabledFlag: Boolean, parameters: KdfParameters?, verifierBytes: ByteArray?) {
        connection.prepareStatement(DELETE_META).use { it.executeUpdate() }
        connection.prepareStatement(INSERT_META).use { statement ->
            statement.setBoolean(1, enabledFlag)
            if (enabledFlag) {
                statement.setString(2, MasterKeyDerivation.KDF_NAME)
                statement.setString(3, encodeParameters(parameters!!))
                statement.setBytes(4, verifierBytes)
            } else {
                statement.setNull(2, Types.VARCHAR)
                statement.setNull(3, Types.VARCHAR)
                statement.setNull(4, Types.BLOB)
            }
            statement.executeUpdate()
        }
    }

    private fun loadState() {
        try {
            connection.prepareStatement(SELECT_META).use { statement ->
                statement.executeQuery().use { result ->
                    if (!result.next()) return
                    if (!result.getBoolean("enabled")) return
                    val paramsJson = result.getString("kdf_params_json") ?: return
                    protectionEnabled = true
                    activeParameters = decodeParameters(paramsJson)
                    verifier = result.getBytes("verifier")
                }
            }
        } catch (failure: SQLException) {
            protectionEnabled = false
        }
    }

    private fun encodeParameters(parameters: KdfParameters): String {
        val root = LinkedHashMap<String, Any?>()
        root[FIELD_SALT] = Base64.getEncoder().encodeToString(parameters.salt)
        root[FIELD_MEMORY] = parameters.memoryKib
        root[FIELD_ITERATIONS] = parameters.iterations
        root[FIELD_PARALLELISM] = parameters.parallelism
        return Json.write(root)
    }

    private fun decodeParameters(json: String): KdfParameters {
        val root = Json.parse(json) as? Map<*, *>
            ?: throw MasterPasswordStateException("Protection parameters are malformed")
        val salt = Base64.getDecoder().decode(root[FIELD_SALT].toString())
        return KdfParameters(
            salt = salt,
            memoryKib = (root[FIELD_MEMORY] as Long).toInt(),
            iterations = (root[FIELD_ITERATIONS] as Long).toInt(),
            parallelism = (root[FIELD_PARALLELISM] as Long).toInt()
        )
    }

    private fun requireMinimumLength(password: CharArray) {
        require(password.size >= MIN_PASSWORD_LENGTH) {
            "Master password must be at least $MIN_PASSWORD_LENGTH characters"
        }
    }

    private fun inTransaction(block: () -> Unit) {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            block()
            connection.commit()
        } catch (failure: Exception) {
            connection.rollback()
            throw failure
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }

    private data class SecretRowRef(
        val configurationId: String,
        val role: String?,
        val bytes: ByteArray,
        val nonce: ByteArray?
    )

    companion object {
        const val MIN_PASSWORD_LENGTH: Int = 12
        private const val INITIAL_BACK_OFF_MILLIS = 1000L
        private const val MAX_BACK_OFF_MILLIS = 3_600_000L

        private const val LOCKED_MESSAGE = "Master password protection is locked"
        private const val NOT_ENABLED_MESSAGE = "Master password protection is not enabled"
        private const val METADATA_MESSAGE = "Master password metadata is missing"

        private const val FIELD_SALT = "salt"
        private const val FIELD_MEMORY = "memory"
        private const val FIELD_ITERATIONS = "iterations"
        private const val FIELD_PARALLELISM = "parallelism"

        private val VERIFIER_TOKEN = "crypto-utils-master-verifier".toByteArray(Charsets.UTF_8)

        private const val PROBE_TABLE =
            "SELECT 1 FROM %s WHERE FALSE"

        private const val SELECT_META =
            "SELECT enabled, kdf_name, kdf_params_json, verifier " +
                "FROM secret_protection_meta WHERE id = 1"

        private const val DELETE_META =
            "DELETE FROM secret_protection_meta WHERE id = 1"

        private const val INSERT_META =
            "INSERT INTO secret_protection_meta " +
                "(id, enabled, kdf_name, kdf_params_json, verifier) " +
                "VALUES (1, ?, ?, ?, ?)"
    }
}
