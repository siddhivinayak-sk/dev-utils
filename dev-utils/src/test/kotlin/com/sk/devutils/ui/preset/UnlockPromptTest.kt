package com.sk.devutils.ui.preset

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.MasterPasswordOutcome
import com.sk.devutils.app.PresetApplication
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.awt.Component
import java.time.Instant
import java.util.LinkedList
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnlockPromptTest {

    private class SampleUtility(id: String, secret: Boolean) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = id,
            category = UtilityCategory.CRYPTO,
            summary = id,
            inputKind = InputKind.TEXT,
            options = listOfNotNull(
                UtilityOption.Choice(MODE, "Mode", listOf("A", "B"), "A"),
                if (secret) UtilityOption.TextField(TOKEN, "Token", "", required = false, secret = true) else null
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingUnlockPrompts : UnlockPrompts {
        val answers = LinkedList<String?>()
        val problems = CopyOnWriteArrayList<String?>()
        val informed = CopyOnWriteArrayList<String>()

        override fun askPassword(parent: Component?, problem: String?): CharArray? {
            problems += problem
            return answers.poll()?.toCharArray()
        }

        override fun inform(parent: Component?, message: String) {
            informed += message
        }
    }

    private class QuietPresetPrompts : PresetPrompts {
        val informed = CopyOnWriteArrayList<String>()
        var submit: ((SavePresetInput) -> CompletableFuture<SavePresetResult>)? = null

        override fun confirmUpdate(parent: Component, key: String): Boolean = true

        override fun saveAs(
            parent: Component,
            defaults: SavePresetDefaults,
            submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
        ) {
            this.submit = submit
        }

        override fun inform(parent: Component, message: String) {
            informed += message
        }
    }

    private class Fixture(
        val service: PresetService,
        val control: MasterPasswordControl,
        val executor: UtilityExecutor
    ) {
        val unlockPrompts = RecordingUnlockPrompts()
        val presetPrompts = QuietPresetPrompts()
        val unlock = UnlockPrompt(control, unlockPrompts)
        val opened = CopyOnWriteArrayList<Component>()
        val support = PresetSupport(service, { _, _ -> }, presetPrompts, PresetSecurity(unlock) { opened += it })

        fun open(utility: Utility = signer, presets: PresetSupport = support): UtilityTabView {
            val tab = UtilityTab(1, utility, utility.descriptor.displayName, "", emptyMap(), "UTF-8", LineEnding.LF)
            val view = onEdt { UtilityTabView(tab, executor, presets = presets) }
            onEdt { assertNotNull(view.presetBar).refresh() }.get(WAIT, TimeUnit.SECONDS)
            return view
        }

        fun seed(key: String): Preset {
            val preset = Preset(
                id = UUID.randomUUID(),
                utilityId = signer.descriptor.id,
                key = key,
                description = null,
                options = mapOf(MODE to "B"),
                secrets = mapOf(TOKEN to SECRET),
                inputText = null,
                secondaryText = null,
                charset = "UTF-8",
                autoRun = false,
                createdAt = CREATED_AT,
                modifiedAt = CREATED_AT,
                lastUsedAt = null
            )
            assertIs<PresetSaved>(service.save(preset).get(WAIT, TimeUnit.SECONDS))
            return preset
        }

        fun protectAndLock() {
            assertEquals(MasterPasswordOutcome.DONE, control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
            assertEquals(MasterPasswordOutcome.DONE, control.lock().get(WAIT, TimeUnit.SECONDS))
            onEdt { }
            assertEquals(ProtectionState.LOCKED, control.state)
        }
    }

    @Test
    fun `cancelling the prompt applies the preset without secrets and does not ask again this session`() =
        withFixture { fixture ->
            val first = fixture.seed("First")
            val second = fixture.seed("Second")
            fixture.protectAndLock()
            fixture.unlockPrompts.answers += null as String?
            val view = fixture.open()
            val bar = assertNotNull(view.presetBar)

            val report = assertNotNull(onEdt { bar.choose(first.id) }.get(WAIT, TimeUnit.SECONDS))
            assertEquals(setOf(TOKEN), report.lockedRoles)
            assertEquals(listOf<String?>(null), fixture.unlockPrompts.problems.toList())
            onEdt {
                assertEquals("B", view.optionForm.state.values[MODE])
                assertEquals("", view.optionForm.state.values[TOKEN].orEmpty())
                assertTrue(fixture.unlock.declined)
            }

            val again = assertNotNull(onEdt { bar.choose(second.id) }.get(WAIT, TimeUnit.SECONDS))
            assertEquals(setOf(TOKEN), again.lockedRoles)
            assertEquals(1, fixture.unlockPrompts.problems.size)
            assertEquals(ProtectionState.LOCKED, fixture.control.state)
            onEdt { view.close() }
        }

    @Test
    fun `entering the master password unlocks once and applies the secrets`() = withFixture { fixture ->
        val first = fixture.seed("First")
        val second = fixture.seed("Second")
        fixture.protectAndLock()
        fixture.unlockPrompts.answers += "not the password"
        fixture.unlockPrompts.answers += MASTER
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)

        val report = assertNotNull(onEdt { bar.choose(first.id) }.get(WAIT, TimeUnit.SECONDS))
        assertTrue(report.lockedRoles.isEmpty())
        assertEquals(listOf(null, Messages.text("masterPassword.password.wrong")), fixture.unlockPrompts.problems.toList())
        assertEquals(ProtectionState.UNLOCKED, fixture.control.state)
        onEdt { assertEquals(SECRET, view.optionForm.state.values[TOKEN]) }

        assertNotNull(onEdt { bar.choose(second.id) }.get(WAIT, TimeUnit.SECONDS))
        assertEquals(2, fixture.unlockPrompts.problems.size)
        onEdt { view.close() }
    }

    @Test
    fun `saving a preset applied while locked asks to unlock and keeps its stored secrets`() = withFixture { fixture ->
        val preset = fixture.seed("First")
        fixture.protectAndLock()
        fixture.unlockPrompts.answers += null as String?
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)
        onEdt { bar.choose(preset.id) }.get(WAIT, TimeUnit.SECONDS)
        onEdt { view.presetTarget.applyFields(PresetApplication(mapOf(MODE to "A"), null, null, null)) }

        fixture.unlockPrompts.answers += MASTER
        val saved = onEdt { bar.save() }.get(WAIT, TimeUnit.SECONDS)
        assertIs<SavePresetResult.Saved>(saved)
        assertEquals(2, fixture.unlockPrompts.problems.size)
        val stored = assertNotNull(fixture.service.load(preset.id).get(WAIT, TimeUnit.SECONDS))
        assertEquals("A", stored.preset.options[MODE])
        assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to SECRET)), stored.secrets)
        onEdt {
            assertFalse(bar.modified)
            view.close()
        }
    }

    @Test
    fun `save as refused while locked asks to unlock and then saves`() = withFixture { fixture ->
        fixture.protectAndLock()
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)
        onEdt {
            view.presetTarget.applyFields(PresetApplication(mapOf(MODE to "B", TOKEN to "typed-secret"), null, null, null))
            bar.saveAs()
        }
        val submit = assertNotNull(fixture.presetPrompts.submit)

        fixture.unlockPrompts.answers += null as String?
        val refused = onEdt { submit(SavePresetInput("Fresh", "", false)) }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(SavePresetResult.Rejected(Messages.text("preset.save.locked")), refused)

        fixture.unlockPrompts.answers += MASTER
        val saved = assertIs<SavePresetResult.Saved>(onEdt { submit(SavePresetInput("Fresh", "", false)) }.get(WAIT, TimeUnit.SECONDS))
        assertEquals(2, fixture.unlockPrompts.problems.size)
        val stored = assertNotNull(fixture.service.load(saved.preset.id).get(WAIT, TimeUnit.SECONDS))
        assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to "typed-secret")), stored.secrets)
        onEdt { view.close() }
    }

    @Test
    fun `save dialog states that secrets are unencrypted only while protection is off`() = withFixture { fixture ->
        val secretView = fixture.open()
        val plainView = fixture.open(plain)
        val unprotectedSupport = PresetSupport(fixture.service, { _, _ -> }, fixture.presetPrompts)
        val withoutSecurity = fixture.open(signer, unprotectedSupport)
        onEdt {
            val defaults = assertNotNull(secretView.presetBar).saveDefaults()
            assertEquals(Messages.text("preset.save.unencrypted"), defaults.note)
            val link = assertNotNull(defaults.securityLink)
            assertTrue(link.applies())
            link.open(secretView)
            assertEquals(listOf<Component>(secretView), fixture.opened.toList())
            assertNull(assertNotNull(plainView.presetBar).saveDefaults().note)
            assertNull(assertNotNull(withoutSecurity.presetBar).saveDefaults().note)
        }
        assertEquals(MasterPasswordOutcome.DONE, fixture.control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
        onEdt {
            val defaults = assertNotNull(secretView.presetBar).saveDefaults()
            assertNull(defaults.note)
            assertNull(defaults.securityLink)
            listOf(secretView, plainView, withoutSecurity).forEach { it.close() }
        }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
            )
            PresetService(PresetStore(connection, protection)).use { service ->
                UtilityExecutor(workerCount = 1).use { executor ->
                    val fixture = Fixture(service, MasterPasswordControl(protection, service), executor)
                    try {
                        block(fixture)
                    } finally {
                        fixture.unlock.close()
                    }
                }
            }
        }
    }

    private companion object {
        const val MODE = "mode"
        const val TOKEN = "token"
        const val SECRET = "s3cret-value"
        const val MASTER = "correct horse battery"
        const val WAIT = 30L
        val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        val signer = SampleUtility("signer", secret = true)
        val plain = SampleUtility("plain", secret = false)

        fun <T> onEdt(block: () -> T): T {
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return assertNotNull(result).getOrThrow()
        }
    }
}
