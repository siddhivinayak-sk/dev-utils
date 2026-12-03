package com.sk.devutils.persist

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.persist.secret.MasterPasswordLockedException
import com.sk.cryptoutils.persist.secret.SecretProtection
import com.sk.cryptoutils.persist.secret.SecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.secret.StoredSecret
import com.sk.devutils.util.http.oauth.OAuthTokenVault
import com.sk.devutils.util.http.oauth.VaultUnavailableException
import java.security.GeneralSecurityException
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLException
import java.sql.Types
import java.util.UUID

class DbSecretVault(
    private val connection: Connection,
    private val protection: SecretProtectionService,
    private val readOnlyReason: String? = null,
    private val schema: SessionSchema = SessionSchema()
) : OAuthTokenVault {

    private val lock = Any()
    private var schemaReady = false

    override fun write(key: String, sealedJson: String) {
        requireWritable()
        val sealed = seal(sealedJson)
        try {
            access {
                SqlTransaction.run(connection) {
                    deleteRow(key)
                    insertRow(key, sealed)
                }
            }
        } finally {
            sealed.bytes.fill(0)
        }
    }

    override fun read(key: String): String? =
        access {
            val stored = selectRow(key) ?: return@access null
            try {
                reveal(stored)
            } finally {
                stored.bytes.fill(0)
            }
        }

    override fun delete(key: String) {
        requireWritable()
        access { deleteRow(key) }
    }

    private fun requireWritable() {
        if (readOnlyReason != null) throw VaultUnavailableException(Reasons.READ_ONLY.format(readOnlyReason))
    }

    private fun seal(value: String): StoredSecret {
        val bytes = value.toByteArray(Charsets.UTF_8)
        try {
            return protection.protect(SecretMaterial(bytes, SECRET_FORMAT))
        } catch (failure: MasterPasswordLockedException) {
            throw VaultUnavailableException(Reasons.LOCKED, failure)
        } finally {
            bytes.fill(0)
        }
    }

    private fun reveal(stored: StoredSecret): String {
        val material = try {
            protection.reveal(stored)
        } catch (failure: MasterPasswordLockedException) {
            throw VaultUnavailableException(Reasons.LOCKED, failure)
        } catch (failure: GeneralSecurityException) {
            throw VaultUnavailableException(Reasons.UNREADABLE, failure)
        }
        try {
            return String(material.bytes, Charsets.UTF_8)
        } finally {
            material.bytes.fill(0)
        }
    }

    private inline fun <T> access(block: () -> T): T =
        synchronized(lock) {
            try {
                ensureSchema()
                block()
            } catch (failure: SQLException) {
                throw VaultUnavailableException(Reasons.DATABASE, failure)
            }
        }

    private fun ensureSchema() {
        if (schemaReady || readOnlyReason != null) return
        schema.apply(connection)
        schemaReady = true
    }

    private fun selectRow(key: String): StoredSecret? =
        connection.prepareStatement(SELECT_ROW).use { statement ->
            statement.setString(1, OWNER.toString())
            statement.setString(2, key)
            statement.executeQuery().use { rows ->
                if (!rows.next()) return null
                StoredSecret(
                    protection = SecretProtection.valueOf(rows.getString("protection")),
                    format = KeyFormat.valueOf(rows.getString("secret_format")),
                    bytes = rows.getBytes("secret_bytes"),
                    salt = rows.getBytes("kdf_salt"),
                    nonce = rows.getBytes("cipher_nonce")
                )
            }
        }

    private fun insertRow(key: String, secret: StoredSecret) {
        connection.prepareStatement(INSERT_ROW).use { statement ->
            statement.setString(1, OWNER.toString())
            statement.setString(2, key)
            statement.setString(3, secret.protection.name)
            statement.setString(4, secret.format.name)
            statement.setBytes(5, secret.bytes)
            bindNullableBytes(statement, 6, secret.salt)
            bindNullableBytes(statement, 7, secret.nonce)
            statement.executeUpdate()
        }
    }

    private fun deleteRow(key: String) {
        connection.prepareStatement(DELETE_ROW).use { statement ->
            statement.setString(1, OWNER.toString())
            statement.setString(2, key)
            statement.executeUpdate()
        }
    }

    private fun bindNullableBytes(statement: PreparedStatement, index: Int, value: ByteArray?) {
        if (value == null) statement.setNull(index, Types.BLOB) else statement.setBytes(index, value)
    }

    private object Reasons {
        const val LOCKED =
            "The master password is locked. Unlock it, for example by opening a protected note or a preset with secrets, then try again."
        const val UNREADABLE = "The sealed secret could not be decrypted. The stored data is damaged or belongs to another master password."
        const val DATABASE = "The secret could not be read or written because the database could not be used."
        const val READ_ONLY = "The secret cannot be changed because the database is read-only: %s"
    }

    companion object {
        val TABLE: SecretTable = SecretTable("http_vault_secret")
        val SECRET_FORMAT: KeyFormat = KeyFormat.RAW_BASE64
        private val OWNER: UUID = UUID.fromString("5b0f0d0a-7c3e-4c55-9c2e-0d6f1f2a8e41")

        private const val SELECT_ROW =
            "SELECT protection, secret_format, secret_bytes, kdf_salt, cipher_nonce FROM http_vault_secret " +
                "WHERE configuration_id = CAST(? AS UUID) AND secret_role = ?"
        private const val INSERT_ROW =
            "INSERT INTO http_vault_secret (configuration_id, secret_role, protection, secret_format, " +
                "secret_bytes, kdf_salt, cipher_nonce) VALUES (CAST(? AS UUID), ?, ?, ?, ?, ?, ?)"
        private const val DELETE_ROW =
            "DELETE FROM http_vault_secret WHERE configuration_id = CAST(? AS UUID) AND secret_role = ?"
    }
}
