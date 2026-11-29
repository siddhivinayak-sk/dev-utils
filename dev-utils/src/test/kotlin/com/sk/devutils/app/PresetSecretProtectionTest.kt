package com.sk.devutils.app

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretProtection
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.secret.StoredSecret
import com.sk.cryptoutils.persist.secret.WrongMasterPasswordException
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetLoad
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetSecretsLocked
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.spi.SecretOptions
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetSecretProtectionTest {

    private class Fixture(val connection: Connection) {
        val protection = service(connection)
        val store = PresetStore(connection, protection)
        val presets = PresetService(store, eventThread = DIRECT)
        val control = MasterPasswordControl(protection, presets, DIRECT)

        fun save(preset: Preset) {
            assertIs<PresetSaved>(presets.save(preset).get(WAIT, TimeUnit.SECONDS))
        }

        fun load(id: UUID): PresetLoad = assertNotNull(presets.load(id).get(WAIT, TimeUnit.SECONDS))
    }

    private class Row(
        val table: String,
        val owner: UUID,
        val role: String,
        val protection: SecretProtection,
        val bytes: ByteArray,
        val salt: ByteArray?,
        val nonce: ByteArray?
    ) {
        val id: String get() = "$table/$owner/$role"

        fun stored(format: KeyFormat): StoredSecret = StoredSecret(protection, format, bytes.copyOf(), salt?.copyOf(), nonce?.copyOf())
    }

    @Test
    fun presetsSavedWithProtectionOffArePlaintextRows() = withFixture { fixture ->
        val seeded = seed(fixture)

        assertEquals(ProtectionState.OFF, fixture.control.state)
        val rows = rows(fixture.connection)
        assertEquals(plaintexts(seeded).keys, rows.map { it.id }.toSet())
        for (row in rows) {
            assertEquals(SecretProtection.PLAINTEXT, row.protection)
            assertContentEquals(plaintexts(seeded).getValue(row.id), row.bytes)
            assertNull(row.salt)
            assertNull(row.nonce)
        }
        seeded.presets.forEach { assertEquals(revealedOf(it), fixture.load(it.id).secrets) }
    }

    @Test
    fun enablingSealsPresetAndConfigurationSecretsUnderOneSalt() = withFixture { fixture ->
        val seeded = seed(fixture)

        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))

        assertEquals(ProtectionState.UNLOCKED, fixture.control.state)
        val rows = rows(fixture.connection)
        assertEquals(plaintexts(seeded).keys, rows.map { it.id }.toSet())
        assertEquals(setOf(PRESET_TABLE.name, SecretTable.CONFIGURATION.name), rows.map { it.table }.toSet())
        assertEquals(1, rows.map { assertNotNull(it.salt).toList() }.toSet().size)
        assertEquals(rows.size, rows.map { assertNotNull(it.nonce).toList() }.toSet().size)
        for (row in rows) {
            assertEquals(SecretProtection.AESGCM, row.protection)
            assertFalse(row.bytes.contentEquals(plaintexts(seeded).getValue(row.id)))
            assertContentEquals(plaintexts(seeded).getValue(row.id), fixture.protection.reveal(row.stored(KeyFormat.RAW_HEX)).bytes)
        }
        seeded.presets.forEach { assertEquals(revealedOf(it), fixture.load(it.id).secrets) }

        val later = preset("After enable", mapOf("key" to "late-secret"))
        fixture.save(later)
        assertTrue(rows(fixture.connection).filter { it.owner == later.id }.all { it.protection == SecretProtection.AESGCM })

        val reopened = service(fixture.connection)
        assertTrue(reopened.enabled)
        assertFalse(reopened.unlocked)
        reopened.unlock(MASTER.toCharArray())
        assertEquals(PresetSecrets.Revealed(later.secrets), PresetStore(fixture.connection, reopened).findById(later.id)?.secrets)
    }

    @Test
    fun changingThePasswordReSealsEveryRowInBothTables() = withFixture { fixture ->
        val seeded = seed(fixture)
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        val before = rows(fixture.connection).associateBy { it.id }

        assertEquals(
            MasterPasswordOutcome.WRONG_PASSWORD,
            fixture.control.change(WRONG.toCharArray(), NEXT_MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS)
        )
        assertEquals(
            MasterPasswordOutcome.DONE,
            fixture.control.change(MASTER.toCharArray(), NEXT_MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS)
        )

        val after = rows(fixture.connection)
        assertEquals(before.keys, after.map { it.id }.toSet())
        assertEquals(1, after.map { assertNotNull(it.salt).toList() }.toSet().size)
        for (row in after) {
            val previous = before.getValue(row.id)
            assertEquals(SecretProtection.AESGCM, row.protection)
            assertFalse(row.bytes.contentEquals(previous.bytes))
            assertFalse(assertNotNull(row.nonce).contentEquals(previous.nonce))
            assertFalse(assertNotNull(row.salt).contentEquals(previous.salt))
        }
        seeded.presets.forEach { assertEquals(revealedOf(it), fixture.load(it.id).secrets) }

        val reopened = service(fixture.connection)
        assertFailsWith<WrongMasterPasswordException> { reopened.unlock(MASTER.toCharArray()) }
        reopened.unlock(NEXT_MASTER.toCharArray())
        for (row in after) {
            assertContentEquals(plaintexts(seeded).getValue(row.id), reopened.reveal(row.stored(KeyFormat.RAW_HEX)).bytes)
        }
    }

    @Test
    fun disablingReturnsEveryRowInBothTablesToPlaintext() = withFixture { fixture ->
        val seeded = seed(fixture)
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))

        assertEquals(MasterPasswordOutcome.WRONG_PASSWORD, fixture.control.disable(WRONG.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        assertEquals(ProtectionState.UNLOCKED, fixture.control.state)
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.disable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))

        assertEquals(ProtectionState.OFF, fixture.control.state)
        assertFalse(service(fixture.connection).enabled)
        val rows = rows(fixture.connection)
        assertEquals(plaintexts(seeded).keys, rows.map { it.id }.toSet())
        for (row in rows) {
            assertEquals(SecretProtection.PLAINTEXT, row.protection)
            assertContentEquals(plaintexts(seeded).getValue(row.id), row.bytes)
            assertNull(row.salt)
            assertNull(row.nonce)
        }
        val reopened = PresetStore(fixture.connection, service(fixture.connection))
        seeded.presets.forEach { assertEquals(revealedOf(it), reopened.findById(it.id)?.secrets) }
    }

    @Test
    fun lockedProtectionReportsSecretRolesAndRefusesToSaveSecrets() = withFixture { fixture ->
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        val sealed = preset("Sealed", mapOf("key" to KEY_SECRET, SecretOptions.INPUT_ROLE to INPUT_SECRET))
        fixture.save(sealed)

        assertEquals(MasterPasswordOutcome.DONE, fixture.control.lock().get(WAIT, TimeUnit.SECONDS))

        assertEquals(ProtectionState.LOCKED, fixture.control.state)
        val load = fixture.load(sealed.id)
        assertEquals(PresetSecrets.Locked(setOf(SecretOptions.INPUT_ROLE, "key")), load.secrets)
        assertEquals(sealed.copy(secrets = emptyMap()), load.preset)
        assertEquals(PresetSecrets.Locked(setOf(SecretOptions.INPUT_ROLE, "key")), fixture.store.find("jwt", "SEALED")?.secrets)
        assertEquals(setOf(SecretOptions.INPUT_ROLE, "key"), fixture.store.list("jwt").single().secretRoles)
        val rowsBefore = rows(fixture.connection).map { it.id }
        assertEquals(PresetSecretsLocked, fixture.presets.save(preset("Another", mapOf("key" to "x"))).get(WAIT, TimeUnit.SECONDS))
        assertEquals(PresetSecretsLocked, fixture.store.save(sealed.copy(description = "edited")))
        assertNull(fixture.store.find("jwt", "another"))
        assertEquals(sealed.description, fixture.load(sealed.id).preset.description)
        assertEquals(rowsBefore, rows(fixture.connection).map { it.id })
        fixture.save(preset("Plain", emptyMap()))

        assertEquals(MasterPasswordOutcome.DONE, fixture.control.unlock(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        assertEquals(PresetSecrets.Revealed(sealed.secrets), fixture.load(sealed.id).secrets)
    }

    @Test
    fun enableFailingOnThePresetTableLeavesBothTablesPlaintext() = withFixture(
        guard = "CHECK (protection = 'PLAINTEXT' OR secret_role <> '$POISON')"
    ) { fixture ->
        val seeded = seed(fixture)
        val poisoned = preset("Poisoned", mapOf(POISON to "poison-value"))
        fixture.save(poisoned)
        val before = rows(fixture.connection).associateBy { it.id }

        assertEquals(MasterPasswordOutcome.FAILED, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))

        assertEquals(ProtectionState.OFF, fixture.control.state)
        assertFalse(fixture.protection.enabled)
        assertFalse(service(fixture.connection).enabled)
        assertTrue(fixture.connection.autoCommit)
        assertRowsUnchanged(before, rows(fixture.connection))
        assertTrue(rows(fixture.connection).all { it.protection == SecretProtection.PLAINTEXT })
        (seeded.presets + poisoned).forEach { assertEquals(revealedOf(it), fixture.load(it.id).secrets) }
        fixture.save(preset("Still writable", mapOf("key" to "after-failure")))
    }

    @Test
    fun disableFailingOnThePresetTableKeepsBothTablesSealed() = withFixture(
        guard = "CHECK (protection = 'AESGCM' OR secret_role <> '$POISON')"
    ) { fixture ->
        val seeded = seed(fixture)
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        val poisoned = preset("Poisoned", mapOf(POISON to "poison-value"))
        fixture.save(poisoned)
        val before = rows(fixture.connection).associateBy { it.id }

        assertEquals(MasterPasswordOutcome.FAILED, fixture.control.disable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))

        assertEquals(ProtectionState.UNLOCKED, fixture.control.state)
        assertTrue(service(fixture.connection).enabled)
        assertTrue(fixture.connection.autoCommit)
        assertRowsUnchanged(before, rows(fixture.connection))
        assertTrue(rows(fixture.connection).all { it.protection == SecretProtection.AESGCM })
        (seeded.presets + poisoned).forEach { assertEquals(revealedOf(it), fixture.load(it.id).secrets) }
    }

    private class Seeded(val presets: List<Preset>, val configuration: Map<String, ByteArray>)

    private fun seed(fixture: Fixture): Seeded {
        val presets = listOf(
            preset("Signing", mapOf("key" to KEY_SECRET, SecretOptions.INPUT_ROLE to INPUT_SECRET)),
            preset("Hmac \u00E9", mapOf("hmacKey" to "\u6771\u4EAC-secret \uD83D\uDD11")),
            preset("No secrets", emptyMap())
        )
        presets.forEach(fixture::save)
        val configuration = LinkedHashMap<String, ByteArray>()
        listOf("primary" to byteArrayOf(11, 12, 13, 14), "secondary" to byteArrayOf(15, 16, 17)).forEach { (role, bytes) ->
            val owner = UUID.randomUUID()
            insertConfigurationSecret(fixture.connection, owner, role, bytes)
            configuration["${SecretTable.CONFIGURATION.name}/$owner/$role"] = bytes
        }
        return Seeded(presets, configuration)
    }

    private fun plaintexts(seeded: Seeded): Map<String, ByteArray> {
        val values = LinkedHashMap(seeded.configuration)
        for (preset in seeded.presets) {
            preset.secrets.forEach { (role, value) ->
                values["${PRESET_TABLE.name}/${preset.id}/$role"] = value.toByteArray(Charsets.UTF_8)
            }
        }
        return values
    }

    private fun revealedOf(preset: Preset): PresetSecrets =
        if (preset.secrets.isEmpty()) PresetSecrets.None else PresetSecrets.Revealed(preset.secrets)

    private fun assertRowsUnchanged(before: Map<String, Row>, after: List<Row>) {
        assertEquals(before.keys, after.map { it.id }.toSet())
        for (row in after) {
            val previous = before.getValue(row.id)
            assertEquals(previous.protection, row.protection, row.id)
            assertContentEquals(previous.bytes, row.bytes, row.id)
            assertEquals(previous.salt?.toList(), row.salt?.toList(), row.id)
            assertEquals(previous.nonce?.toList(), row.nonce?.toList(), row.id)
        }
    }

    private fun insertConfigurationSecret(connection: Connection, owner: UUID, role: String, bytes: ByteArray) {
        connection.prepareStatement(
            "INSERT INTO ${SecretTable.CONFIGURATION.name} " +
                "(configuration_id, secret_role, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), ?, 'PLAINTEXT', ?, ?, NULL, NULL)"
        ).use { statement ->
            statement.setString(1, owner.toString())
            statement.setString(2, role)
            statement.setString(3, KeyFormat.RAW_HEX.name)
            statement.setBytes(4, bytes.copyOf())
            statement.executeUpdate()
        }
    }

    private fun rows(connection: Connection): List<Row> =
        listOf(SecretTable.CONFIGURATION, PRESET_TABLE).flatMap { table ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT CAST(configuration_id AS VARCHAR), secret_role, protection, secret_bytes, kdf_salt, " +
                        "cipher_nonce FROM ${table.name} ORDER BY configuration_id, secret_role"
                ).use { result ->
                    val values = ArrayList<Row>()
                    while (result.next()) {
                        values += Row(
                            table = table.name,
                            owner = UUID.fromString(result.getString(1)),
                            role = result.getString(2),
                            protection = SecretProtection.valueOf(result.getString(3)),
                            bytes = result.getBytes(4),
                            salt = result.getBytes(5),
                            nonce = result.getBytes(6)
                        )
                    }
                    values
                }
            }
        }

    private fun preset(key: String, secrets: Map<String, String>): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = "jwt",
            key = key,
            description = "description of $key",
            options = linkedMapOf("mode" to "BUILD", "algorithm" to "RS256"),
            secrets = secrets,
            inputText = "{\"sub\":\"alice\"}",
            secondaryText = null,
            charset = "UTF-8",
            autoRun = false,
            createdAt = CREATED_AT,
            modifiedAt = CREATED_AT,
            lastUsedAt = null
        )

    private fun withFixture(guard: String? = null, block: (Fixture) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            if (guard != null) createGuardedPresetSecretTable(connection, guard)
            SessionSchema().apply(connection)
            val fixture = Fixture(connection)
            fixture.presets.use { block(fixture) }
        }
    }

    private fun createGuardedPresetSecretTable(connection: Connection, guard: String) {
        connection.createStatement().use {
            it.execute(
                "CREATE TABLE ${PRESET_TABLE.name} (" +
                    "configuration_id UUID NOT NULL, " +
                    "secret_role VARCHAR NOT NULL, " +
                    "protection VARCHAR NOT NULL, " +
                    "secret_format VARCHAR NOT NULL, " +
                    "secret_bytes BLOB NOT NULL, " +
                    "kdf_salt BLOB, " +
                    "cipher_nonce BLOB, " +
                    "PRIMARY KEY (configuration_id, secret_role), $guard)"
            )
        }
    }

    companion object {
        private const val WAIT = 30L
        private const val MASTER = "master-password-123"
        private const val NEXT_MASTER = "second-password-456"
        private const val WRONG = "not-the-password-789"
        private const val POISON = "poison"
        private const val KEY_SECRET = "-----BEGIN PRIVATE KEY-----\nMIIEvQ\n-----END PRIVATE KEY-----"
        private const val INPUT_SECRET = "hunter2 \u00E9"
        private val CREATED_AT: Instant = Instant.parse("2026-03-04T05:06:07.123456Z")
        private val PRESET_TABLE = SecretTable("utility_preset_secret")
        private val DIRECT = Executor { it.run() }

        private fun service(connection: Connection): DbSecretProtectionService =
            DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, PRESET_TABLE)
            )
    }
}
