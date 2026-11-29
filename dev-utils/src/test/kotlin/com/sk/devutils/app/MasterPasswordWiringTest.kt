package com.sk.devutils.app

import com.sk.cryptoutils.persist.store.ConfigurationStoreFactory
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.BeforeAll

class MasterPasswordWiringTest {

    @Test
    fun `presets and the security settings share one protection service`() {
        val location = StorageDirectory.locationIn(createTempDirectory("dev-utils-master").resolve("store"))
        DevUtilsBootstrap(location).assemble().use { context ->
            val control = assertNotNull(context.masterPassword)
            val presets = assertNotNull(context.presetService)
            assertEquals(ProtectionState.OFF, control.state)

            assertEquals(MasterPasswordOutcome.DONE, control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
            assertEquals(ProtectionState.UNLOCKED, control.state)
            val preset = preset()
            assertIs<PresetSaved>(presets.save(preset).get(WAIT, TimeUnit.SECONDS))
            assertEquals("AESGCM", protectionOf(context, preset.id))

            assertEquals(MasterPasswordOutcome.DONE, control.lock().get(WAIT, TimeUnit.SECONDS))
            val locked = presets.load(preset.id).get(WAIT, TimeUnit.SECONDS)
            assertEquals(PresetSecrets.Locked(setOf(TOKEN)), locked?.secrets)

            assertEquals(MasterPasswordOutcome.DONE, control.unlock(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
            val revealed = presets.load(preset.id).get(WAIT, TimeUnit.SECONDS)
            assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to SECRET)), revealed?.secrets)
        }
    }

    @Test
    fun `degraded mode has no master password control`() {
        val location = StorageDirectory.locationIn(createTempDirectory("dev-utils-master").resolve("store"))
        val factory = ConfigurationStoreFactory { throw UnsatisfiedLinkError("no duckdb") }
        DevUtilsBootstrap(location, storeFactory = factory).assemble().use { context ->
            assertNull(context.presetService)
            assertNull(context.masterPassword)
        }
    }

    private fun protectionOf(context: DevUtilsContext, id: UUID): String =
        assertNotNull(context.database).connection.prepareStatement(
            "SELECT protection FROM utility_preset_secret WHERE configuration_id = CAST(? AS UUID)"
        ).use { statement ->
            statement.setString(1, id.toString())
            statement.executeQuery().use { rows ->
                check(rows.next())
                rows.getString(1)
            }
        }

    private fun preset(): Preset {
        val now = Instant.parse("2026-02-03T04:05:06Z")
        return Preset(
            id = UUID.randomUUID(),
            utilityId = "crypto.hmac",
            key = "Signing",
            description = null,
            options = emptyMap(),
            secrets = mapOf(TOKEN to SECRET),
            inputText = null,
            secondaryText = null,
            charset = "UTF-8",
            autoRun = false,
            createdAt = now,
            modifiedAt = now,
            lastUsedAt = null
        )
    }

    companion object {
        private const val MASTER = "correct horse battery"
        private const val TOKEN = "key"
        private const val SECRET = "s3cret-value"
        private const val WAIT = 30L

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
