package com.sk.devutils.ui.shell

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.PresetApplication
import com.sk.devutils.app.PresetFields
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.PresetTarget
import com.sk.devutils.app.SessionSecrets
import com.sk.devutils.app.StartupNotices
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetSessionTest {

    private class SampleUtility(
        id: String,
        name: String,
        inputKind: InputKind,
        sensitive: Boolean = false,
        autoRun: Boolean = false
    ) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.CRYPTO,
            summary = name,
            inputKind = inputKind,
            options = listOf(
                UtilityOption.TextField(KEY, "Key", "", required = false, secret = true),
                UtilityOption.TextField(MODE, "Mode", "", required = false)
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sensitiveInput = sensitive,
            autoRunDefault = autoRun
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private val compare = SampleUtility("compare", "Compare", InputKind.DUAL_TEXT, autoRun = true)
    private val hasher = SampleUtility("hasher", "Hasher", InputKind.DUAL_TEXT, sensitive = true)
    private val signer = SampleUtility("signer", "Signer", InputKind.TEXT)
    private val registry = UtilityRegistry(listOf(compare, hasher, signer))

    @Test
    fun `session keeps the applied preset the second editor and auto run`() {
        val location = StoreTestDatabase.newLocation()
        val presetId = UUID.randomUUID()
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service, autoPersist = false)
            val tab = manager.open(compare)
            assertTrue(tab.autoRun)
            tab.presetId = presetId
            tab.secondaryText = "right side"
            tab.autoRun = false
            manager.open(signer)
            assertTrue(manager.persist())
        }
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service, autoPersist = false)
            val (restored, plain) = manager.restore(registry).tabs
            assertEquals(presetId, restored.presetId)
            assertEquals("right side", restored.secondaryText)
            assertFalse(restored.autoRun)
            assertNull(plain.presetId)
            assertNull(plain.secondaryText)
            assertFalse(plain.autoRun)
        }
    }

    @Test
    fun `sensitive second input is dropped from the session and marked`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { connection ->
            val manager = TabManager(SessionService(connection, secretFields = SessionSecrets.lookup(registry)), autoPersist = false)
            val tab = manager.open(hasher)
            tab.inputText = "pw-$SECRET"
            tab.secondaryText = "salt-$SECRET"
            val persisted = tab.toPersisted()
            assertNull(persisted.secondaryText)
            assertEquals(
                listOf(SecretOptions.INPUT_ROLE, SecretOptions.SECONDARY_ROLE),
                SecretOptions.droppedRoles(persisted.options)
            )
            assertTrue(manager.persist())
            assertFalse(storedSessionText(connection).contains(SECRET))
        }
        StoreTestDatabase.withSession(location) { service ->
            val tab = TabManager(service, autoPersist = false).restore(registry).tabs.single()
            assertNull(tab.secondaryText)
            assertEquals(listOf(SecretOptions.INPUT_ROLE, SecretOptions.SECONDARY_ROLE), tab.missingSecrets)
        }
    }

    @Test
    fun `restore reloads secrets from the applied preset and drops the notice`() {
        val location = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(location).use { connection ->
            withPresets(connection) { presets ->
                val manager = TabManager(SessionService(connection), autoPersist = false)
                val tab = manager.open(signer)
                tab.options = mapOf(KEY to SECRET, MODE to "m")
                val other = manager.open(signer)
                manager.rename(other, "Unsaved")
                other.options = mapOf(KEY to SECRET, MODE to "x")
                val capture = presets.capture(TabFields(signer.descriptor, tab))
                val preset = presets.newPreset(capture, "Gateway", null, includeInput = false)
                assertIs<PresetSaved>(presets.save(preset).get(WAIT, TimeUnit.SECONDS))
                tab.presetId = preset.id
                assertTrue(manager.persist())
                assertFalse(storedSessionText(connection).contains(SECRET))

                val restore = TabManager(SessionService(connection), autoPersist = false)
                    .restore(registry, PresetSecretSource(presets::restoredSecrets))

                val (reloaded, unsaved) = restore.tabs
                assertEquals(mapOf(KEY to SECRET, MODE to "m"), reloaded.options)
                assertTrue(reloaded.missingSecrets.isEmpty())
                assertEquals(listOf(KEY), unsaved.missingSecrets)
                assertEquals(listOf("Unsaved"), restore.secretTabs.map { it.title })
                assertTrue(Messages.text("startup.notice.secrets", "Unsaved") in StartupNotices.of(restore))
            }
        }
    }

    @Test
    fun `locked preset secrets keep the startup notice`() {
        val location = StoreTestDatabase.newLocation()
        val presetId = UUID.randomUUID()
        StoreTestDatabase.withSession(location) { service ->
            val manager = TabManager(service, autoPersist = false)
            val tab = manager.open(signer)
            tab.options = mapOf(KEY to SECRET)
            tab.presetId = presetId
            assertTrue(manager.persist())
        }
        StoreTestDatabase.withSession(location) { service ->
            val requested = ArrayList<UUID>()
            val restore = TabManager(service, autoPersist = false).restore(registry) { id ->
                requested += id
                PresetSecrets.Locked(setOf(KEY))
            }
            assertEquals(listOf(presetId), requested)
            assertEquals(listOf("Signer"), restore.secretTabs.map { it.title })
            assertTrue(Messages.text("startup.notice.secrets", "Signer") in StartupNotices.of(restore))
        }
    }

    private class TabFields(override val descriptor: UtilityDescriptor, private val tab: UtilityTab) : PresetTarget {
        override val titleRenamed: Boolean get() = tab.titleRenamed

        override fun readFields(): PresetFields = PresetFields(tab.options, tab.inputText, tab.secondaryText, tab.charset)

        override fun applyFields(application: PresetApplication) = Unit

        override fun presetApplied(presetId: UUID) {
            tab.presetId = presetId
        }
    }

    private fun withPresets(connection: Connection, block: (PresetService) -> Unit) {
        val protection = DbSecretProtectionService(
            connection,
            sleeper = BackOffSleeper { },
            tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
        )
        PresetService(PresetStore(connection, protection)).use(block)
    }

    private fun storedSessionText(connection: Connection): String =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT options_json, content_text, secondary_text FROM session_tab").use { rows ->
                buildString {
                    while (rows.next()) {
                        append(rows.getString(1)).append(rows.getString(2)).append(rows.getString(3))
                    }
                }
            }
        }

    private companion object {
        const val KEY = "key"
        const val MODE = "mode"
        const val SECRET = "S3CRET-PRESET-VALUE"
        const val WAIT = 10L
    }
}
