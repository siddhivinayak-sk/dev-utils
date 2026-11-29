package com.sk.devutils.ui.settings

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.MasterPasswordOutcome
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import java.awt.Component
import java.sql.Connection
import java.time.Instant
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityPanelTest {

    private class RecordingSecurityPrompts : SecurityPrompts {
        val newEntries = ArrayDeque<NewPasswordEntry?>()
        val currentEntries = ArrayDeque<CharArray?>()
        val problems = ArrayList<String?>()
        val handed = ArrayList<CharArray>()

        override fun askNewPassword(parent: Component?, request: PasswordRequest, problem: String?): NewPasswordEntry? {
            problems += problem
            val entry = newEntries.poll()
            entry?.let { handed += listOfNotNull(it.current, it.password, it.confirmation) }
            return entry
        }

        override fun askCurrentPassword(parent: Component?, request: PasswordRequest, problem: String?): CharArray? {
            problems += problem
            return currentEntries.poll()?.also { handed += it }
        }
    }

    private class Fixture(val connection: Connection, val service: PresetService, val control: MasterPasswordControl) {
        val prompts = RecordingSecurityPrompts()
        val panel: SecurityPanel = onEdt { SecurityPanel(SecurityController(control, prompts)) }
        val controller: SecurityController get() = panel.controller

        fun <T> await(action: () -> CompletableFuture<T>): T {
            val result = onEdt(action).get(WAIT, TimeUnit.SECONDS)
            onEdt { }
            return result
        }
    }

    @Test
    fun `status line and buttons follow the protection state`() = withFixture { fixture ->
        val panel = fixture.panel
        onEdt {
            assertEquals(Messages.text("masterPassword.status.off"), panel.statusLabel.text)
            assertEquals(listOf(true, false, false, false), buttons(panel))
            listOf(panel.enableButton, panel.changeButton, panel.disableButton, panel.lockButton, panel.statusLabel)
                .forEach { assertFalse(it.accessibleContext.accessibleName.isNullOrBlank()) }
        }
        fixture.prompts.newEntries += entry(null, MASTER, MASTER)
        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.enable() })
        onEdt {
            assertEquals(Messages.text("masterPassword.status.unlocked"), panel.statusLabel.text)
            assertEquals(listOf(false, true, true, true), buttons(panel))
            assertEquals(Messages.text("masterPassword.done.enable"), panel.messageLabel.text)
            assertFalse(panel.progress.isVisible)
        }
        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.lockNow() })
        onEdt {
            assertEquals(Messages.text("masterPassword.status.locked"), panel.statusLabel.text)
            assertEquals(listOf(false, true, true, false), buttons(panel))
            panel.close()
        }
        assertTrue(fixture.prompts.handed.all { chars -> chars.all { it == '\u0000' } })
    }

    @Test
    fun `enable asks again for short or mismatched passwords`() = withFixture { fixture ->
        fixture.prompts.newEntries += entry(null, "short", "short")
        fixture.prompts.newEntries += entry(null, MASTER, "$MASTER!")
        fixture.prompts.newEntries += entry(null, MASTER, MASTER)

        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.enable() })
        assertEquals(
            listOf(
                null,
                Messages.text("masterPassword.password.short", MasterPasswordControl.MINIMUM_LENGTH),
                Messages.text("masterPassword.password.mismatch")
            ),
            fixture.prompts.problems
        )
        assertEquals(ProtectionState.UNLOCKED, fixture.control.state)
        assertTrue(fixture.prompts.handed.all { chars -> chars.all { it == '\u0000' } })
    }

    @Test
    fun `enable change and disable re-protect preset and configuration secrets`() = withFixture { fixture ->
        val preset = preset()
        assertTrue(fixture.service.save(preset).get(WAIT, TimeUnit.SECONDS) is PresetSaved)
        val configurationId = UUID.randomUUID()
        insertConfigurationSecret(fixture.connection, configurationId, CONFIG_SECRET)
        assertEquals("PLAINTEXT", protection(fixture.connection, PRESET_TABLE, preset.id))

        fixture.prompts.newEntries += entry(null, MASTER, MASTER)
        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.enable() })
        assertEquals("AESGCM", protection(fixture.connection, PRESET_TABLE, preset.id))
        assertEquals("AESGCM", protection(fixture.connection, CONFIG_TABLE, configurationId))
        assertRevealed(fixture, preset.id)
        val sealed = bytes(fixture.connection, CONFIG_TABLE, configurationId)

        fixture.prompts.newEntries += entry("wrong password here", NEXT_MASTER, NEXT_MASTER)
        fixture.prompts.newEntries += entry(MASTER, NEXT_MASTER, NEXT_MASTER)
        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.change() })
        assertEquals(Messages.text("masterPassword.password.wrong"), fixture.prompts.problems.last())
        assertNotEquals(sealed.toList(), bytes(fixture.connection, CONFIG_TABLE, configurationId).toList())
        assertRevealed(fixture, preset.id)
        val reopened = DbSecretProtectionService(fixture.connection, sleeper = BackOffSleeper { }, tables = TABLES)
        reopened.unlock(NEXT_MASTER.toCharArray())
        assertTrue(reopened.unlocked)

        fixture.prompts.currentEntries += NEXT_MASTER.toCharArray()
        assertEquals(MasterPasswordOutcome.DONE, fixture.await { fixture.controller.disable() })
        assertEquals(ProtectionState.OFF, fixture.control.state)
        assertEquals("PLAINTEXT", protection(fixture.connection, PRESET_TABLE, preset.id))
        assertEquals("PLAINTEXT", protection(fixture.connection, CONFIG_TABLE, configurationId))
        assertEquals(CONFIG_SECRET, String(bytes(fixture.connection, CONFIG_TABLE, configurationId), Charsets.UTF_8))
        assertRevealed(fixture, preset.id)
        onEdt {
            assertEquals(Messages.text("masterPassword.done.disable"), fixture.panel.messageLabel.text)
            fixture.panel.close()
        }
    }

    @Test
    fun `security tab without a store explains why and disables every action`() {
        val panel = onEdt { SecurityPanel(SecurityController(null, RecordingSecurityPrompts())) }
        onEdt {
            assertEquals(Messages.text("masterPassword.status.unavailable"), panel.statusLabel.text)
            assertEquals(listOf(false, false, false, false), buttons(panel))
            assertNull(panel.controller.state)
        }
        assertNull(panel.controller.enable().get(WAIT, TimeUnit.SECONDS))
    }

    private fun assertRevealed(fixture: Fixture, id: UUID) {
        val load = assertNotNull(fixture.service.load(id).get(WAIT, TimeUnit.SECONDS))
        assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to SECRET)), load.secrets)
    }

    private fun buttons(panel: SecurityPanel): List<Boolean> =
        listOf(panel.enableButton, panel.changeButton, panel.disableButton, panel.lockButton).map { it.isEnabled }

    private fun entry(current: String?, password: String, confirmation: String): NewPasswordEntry =
        NewPasswordEntry(current?.toCharArray(), password.toCharArray(), confirmation.toCharArray())

    private fun insertConfigurationSecret(connection: Connection, id: UUID, value: String) {
        connection.prepareStatement(
            "INSERT INTO ${CONFIG_TABLE.name} " +
                "(configuration_id, secret_role, protection, secret_format, secret_bytes, kdf_salt, cipher_nonce) " +
                "VALUES (CAST(? AS UUID), 'primary', 'PLAINTEXT', ?, ?, NULL, NULL)"
        ).use { statement ->
            statement.setString(1, id.toString())
            statement.setString(2, KeyFormat.RAW_BASE64.name)
            statement.setBytes(3, value.toByteArray(Charsets.UTF_8))
            statement.executeUpdate()
        }
    }

    private fun protection(connection: Connection, table: SecretTable, id: UUID): String =
        column(connection, table, id, "protection") { it.getString(1) }

    private fun bytes(connection: Connection, table: SecretTable, id: UUID): ByteArray =
        column(connection, table, id, "secret_bytes") { it.getBytes(1) }

    private fun <T> column(connection: Connection, table: SecretTable, id: UUID, name: String, read: (java.sql.ResultSet) -> T): T =
        connection.prepareStatement("SELECT $name FROM ${table.name} WHERE configuration_id = CAST(? AS UUID)").use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                check(rows.next())
                read(rows)
            }
        }

    private fun preset(): Preset =
        Preset(
            id = UUID.randomUUID(),
            utilityId = "signer",
            key = "Signing",
            description = null,
            options = emptyMap(),
            secrets = mapOf(TOKEN to SECRET),
            inputText = null,
            secondaryText = null,
            charset = "UTF-8",
            autoRun = false,
            createdAt = CREATED_AT,
            modifiedAt = CREATED_AT,
            lastUsedAt = null
        )

    private fun withFixture(block: (Fixture) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(connection, sleeper = BackOffSleeper { }, tables = TABLES)
            PresetService(PresetStore(connection, protection)).use { service ->
                block(Fixture(connection, service, MasterPasswordControl(protection, service)))
            }
        }
    }

    private companion object {
        const val MASTER = "correct horse battery"
        const val NEXT_MASTER = "another long password"
        const val TOKEN = "token"
        const val SECRET = "s3cret-value"
        const val CONFIG_SECRET = "configuration-key"
        const val WAIT = 30L
        val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        val CONFIG_TABLE = SecretTable.CONFIGURATION
        val PRESET_TABLE = SecretTable("utility_preset_secret")
        val TABLES = listOf(CONFIG_TABLE, PRESET_TABLE)

        fun <T> onEdt(block: () -> T): T {
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return assertNotNull(result).getOrThrow()
        }
    }
}
