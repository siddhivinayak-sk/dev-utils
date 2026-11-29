package com.sk.devutils.ui.preset

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetSaved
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

class PresetBarTest {

    private class SampleUtility(id: String, name: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.FORMATTING,
            summary = name,
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice(MODE, "Mode", listOf("A", "B"), "A"),
                UtilityOption.IntRange(INDENT, "Indent", 0, 8, 2)
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingPrompts : PresetPrompts {
        var confirm = true
        val confirmed = CopyOnWriteArrayList<String>()
        val informed = CopyOnWriteArrayList<String>()
        var defaults: SavePresetDefaults? = null
        var submit: ((SavePresetInput) -> CompletableFuture<SavePresetResult>)? = null

        override fun confirmUpdate(parent: Component, key: String): Boolean {
            confirmed += key
            return confirm
        }

        override fun saveAs(
            parent: Component,
            defaults: SavePresetDefaults,
            submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
        ) {
            this.defaults = defaults
            this.submit = submit
        }

        override fun inform(parent: Component, message: String) {
            informed += message
        }
    }

    private class Fixture(
        val service: PresetService,
        val executor: UtilityExecutor,
        val prompts: RecordingPrompts,
        val titles: MutableList<String>
    ) {
        val support = PresetSupport(service, { _, title -> titles += title }, prompts)

        fun open(input: String = ""): UtilityTabView {
            val tab = UtilityTab(1, formatter, "Formatter", input, emptyMap(), "UTF-8", LineEnding.LF)
            val view = onEdt { UtilityTabView(tab, executor, presets = support) }
            onEdt { assertNotNull(view.presetBar).refresh() }.get(WAIT, TimeUnit.SECONDS)
            return view
        }

        fun seed(utilityId: String, key: String, description: String? = null, options: Map<String, String> = emptyMap()): Preset {
            val preset = Preset(
                id = UUID.randomUUID(),
                utilityId = utilityId,
                key = key,
                description = description,
                options = options,
                secrets = emptyMap(),
                inputText = STORED_INPUT,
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
    }

    @Test
    fun `selector lists the presets of the tab utility and filters as the user types`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging")
        fixture.seed(formatter.descriptor.id, "Production", description = "live gateway")
        fixture.seed(other.descriptor.id, "Staging elsewhere")
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)

        onEdt {
            assertEquals(listOf("Production", "Staging"), bar.presets.map { it.key })
            bar.editorField.text = "stag"
            assertEquals(listOf("Staging"), bar.shownPresets.map { it.key })
            bar.editorField.text = "LIVE"
            assertEquals(listOf("Production"), bar.shownPresets.map { it.key })
            bar.editorField.text = ""
            assertEquals(2, bar.shownPresets.size)
            assertEquals(Messages.text("preset.bar.selector.accessible"), bar.selector.accessibleContext.accessibleName)
            view.close()
        }
    }

    @Test
    fun `choosing a preset in the selector applies it retitles the tab and records the use`() = withFixture { fixture ->
        val preset = fixture.seed(formatter.descriptor.id, "Staging", options = mapOf(MODE to "B", INDENT to "4"))
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)

        onEdt { bar.selector.selectedItem = bar.presets.single() }
        val used = fixture.service.load(preset.id).get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertEquals("B", view.optionForm.state.values[MODE])
            assertEquals("4", view.optionForm.state.values[INDENT])
            assertEquals(STORED_INPUT, view.inputEditor.text)
            assertEquals(preset.id, view.tab.presetId)
            assertEquals(preset.id, bar.appliedPreset?.id)
            assertEquals(listOf("Formatter: Staging"), fixture.titles)
            assertFalse(bar.modified)
            assertEquals("Staging", bar.displayedText)
            assertTrue(bar.revertAction.isEnabled)
        }
        assertNotNull(used)
        assertNotNull(fixture.service.load(preset.id).get(WAIT, TimeUnit.SECONDS)?.preset?.lastUsedAt)
        onEdt { view.close() }
    }

    @Test
    fun `modified marker follows edits and clears on revert`() = withFixture { fixture ->
        val preset = fixture.seed(formatter.descriptor.id, "Staging", options = mapOf(MODE to "B"))
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)
        onEdt { bar.choose(preset.id) }.get(WAIT, TimeUnit.SECONDS)

        onEdt { view.inputEditor.text = "changed" }
        onEdt {
            assertTrue(bar.modified)
            assertEquals(Messages.text("preset.bar.modified.marker", "Staging"), bar.displayedText)
            assertEquals(Messages.text("preset.bar.modified.tooltip"), bar.selector.toolTipText)
        }
        onEdt { bar.revert() }.get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertFalse(bar.modified)
            assertEquals(STORED_INPUT, view.inputEditor.text)
            assertEquals("Staging", bar.displayedText)
            view.optionForm.resetToDefaults()
        }
        onEdt {
            assertTrue(bar.modified)
            view.close()
        }
    }

    @Test
    fun `save updates the applied preset only after confirmation`() = withFixture { fixture ->
        val preset = fixture.seed(formatter.descriptor.id, "Staging")
        val view = fixture.open()
        val bar = assertNotNull(view.presetBar)
        onEdt { bar.choose(preset.id) }.get(WAIT, TimeUnit.SECONDS)
        onEdt { view.inputEditor.text = "changed" }

        fixture.prompts.confirm = false
        assertNull(onEdt { bar.save() }.get(WAIT, TimeUnit.SECONDS))
        assertEquals(STORED_INPUT, fixture.service.load(preset.id).get(WAIT, TimeUnit.SECONDS)?.preset?.inputText)

        fixture.prompts.confirm = true
        assertIs<SavePresetResult.Saved>(onEdt { bar.save() }.get(WAIT, TimeUnit.SECONDS))
        assertEquals(listOf("Staging", "Staging"), fixture.prompts.confirmed)
        assertEquals("changed", fixture.service.load(preset.id).get(WAIT, TimeUnit.SECONDS)?.preset?.inputText)
        onEdt {
            assertFalse(bar.modified)
            view.close()
        }
    }

    @Test
    fun `save as keeps the dialog open for invalid or taken keys and adopts the new preset`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging")
        val view = fixture.open(input = "{\"a\":1}")
        val bar = assertNotNull(view.presetBar)

        onEdt { bar.save() }
        val defaults = assertNotNull(fixture.prompts.defaults)
        assertTrue(defaults.includeInput)
        assertTrue(defaults.includeInputEnabled)
        assertEquals("", defaults.key)
        val controller = SavePresetController(defaults, assertNotNull(fixture.prompts.submit))

        val blank = onEdt { controller.submit(SavePresetInput("  ", "", true)) }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(SavePresetResult.Rejected(Messages.text("preset.save.invalid.blank", PresetKeys.MAX_LENGTH)), blank)
        assertTrue(controller.open)
        val taken = onEdt { controller.submit(SavePresetInput("STAGING", "", true)) }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(SavePresetResult.Rejected(Messages.text("preset.save.taken", "STAGING")), taken)
        assertTrue(controller.open)
        assertEquals(Messages.text("preset.save.taken", "STAGING"), controller.message)

        val saved = onEdt { controller.submit(SavePresetInput(" Local ", "dev box", true)) }.get(WAIT, TimeUnit.SECONDS)
        val preset = assertIs<SavePresetResult.Saved>(saved).preset
        assertFalse(controller.open)
        assertEquals("Local", preset.key)
        assertEquals("{\"a\":1}", preset.inputText)
        onEdt {
            assertEquals(preset.id, view.tab.presetId)
            assertEquals(listOf("Local", "Staging"), bar.presets.map { it.key })
            assertEquals("Local", bar.displayedText)
            assertEquals(listOf("Formatter: Local"), fixture.titles)
            assertFalse(bar.modified)
        }
        val stored = fixture.service.find(formatter.descriptor.id, "local").get(WAIT, TimeUnit.SECONDS)
        assertEquals("dev box", stored?.preset?.description)
        onEdt { view.close() }
    }

    @Test
    fun `include input is off by default for empty or large input`() = withFixture { fixture ->
        val empty = fixture.open()
        val large = fixture.open(input = "x".repeat(PresetBar.INCLUDE_INPUT_LIMIT + 1))
        onEdt {
            assertFalse(assertNotNull(empty.presetBar).saveDefaults().includeInput)
            assertFalse(assertNotNull(large.presetBar).saveDefaults().includeInput)
            empty.close()
            large.close()
        }
    }

    @Test
    fun `restored tab shows its preset in the selector`() = withFixture { fixture ->
        val preset = fixture.seed(formatter.descriptor.id, "Staging")
        val tab = UtilityTab(1, formatter, "Formatter: Staging", STORED_INPUT, emptyMap(), "UTF-8", LineEnding.LF)
        tab.presetId = preset.id
        val view = onEdt { UtilityTabView(tab, fixture.executor, presets = fixture.support) }
        val bar = assertNotNull(view.presetBar)
        fixture.service.list().get(WAIT, TimeUnit.SECONDS)
        onEdt { bar.refresh() }.get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertEquals(preset.id, bar.appliedPreset?.id)
            assertEquals("Staging", bar.displayedText)
            assertFalse(bar.modified)
            view.close()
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
                    block(Fixture(service, executor, RecordingPrompts(), CopyOnWriteArrayList()))
                }
            }
        }
    }

    private companion object {
        const val MODE = "mode"
        const val INDENT = "indent"
        const val STORED_INPUT = "{}"
        const val WAIT = 10L
        val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        val formatter = SampleUtility("formatter", "Formatter")
        val other = SampleUtility("other", "Other")

        fun <T> onEdt(block: () -> T): T {
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return assertNotNull(result).getOrThrow()
        }
    }
}
