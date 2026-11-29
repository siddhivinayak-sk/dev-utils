package com.sk.devutils.ui.preset

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.PresetChange
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetRenamed
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.catalog.PaletteEntry
import com.sk.devutils.ui.catalog.PalettePresets
import com.sk.devutils.ui.catalog.PaletteSearch
import com.sk.devutils.ui.shell.PresetLaunch
import com.sk.devutils.ui.shell.PresetLauncher
import com.sk.devutils.ui.shell.PresetTabSync
import com.sk.devutils.ui.shell.TabBar
import com.sk.devutils.ui.shell.TabManager
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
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
import java.awt.GraphicsEnvironment
import java.sql.Connection
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import org.junit.jupiter.api.Assumptions.assumeFalse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ManagePresetsTest {

    private class SampleUtility(id: String, name: String) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.FORMATTING,
            summary = name,
            inputKind = InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice(MODE, "Mode", listOf("A", "B"), "A"),
                UtilityOption.TextField(TOKEN, "Token", "", required = false, secret = true)
            ),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()

        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)

        override fun supportsStreaming(): Boolean = false
    }

    private class QuietPrompts : PresetPrompts {
        val informed = CopyOnWriteArrayList<String>()

        override fun confirmUpdate(parent: Component, key: String): Boolean = true

        override fun saveAs(
            parent: Component,
            defaults: SavePresetDefaults,
            submit: (SavePresetInput) -> CompletableFuture<SavePresetResult>
        ) = Unit

        override fun inform(parent: Component, message: String) {
            informed += message
        }
    }

    private class RecordingManagePrompts : ManagePresetsPrompts {
        val answers = ArrayDeque<String?>()
        val asked = CopyOnWriteArrayList<Pair<String, String?>>()
        val confirmations = CopyOnWriteArrayList<List<String>>()
        val informed = CopyOnWriteArrayList<String>()
        var confirm = true

        override fun askKey(parent: Component?, current: String, problem: String?): String? {
            asked += current to problem
            return answers.removeFirstOrNull()
        }

        override fun confirmDelete(parent: Component?, labels: List<String>): Boolean {
            confirmations += labels
            return confirm
        }

        override fun inform(parent: Component?, message: String) {
            informed += message
        }
    }

    private class RecordingTransfer : PresetTransfer {
        val exported = CopyOnWriteArrayList<List<String>>()
        var imports = 0

        override fun exportPresets(parent: Component?, presets: List<PresetSummary>) {
            exported += presets.map { it.preset.key }
        }

        override fun importPresets(parent: Component?): CompletableFuture<Unit> {
            imports++
            return CompletableFuture.completedFuture(Unit)
        }
    }

    private class Fixture(
        val connection: Connection,
        val service: PresetService,
        val manager: TabManager,
        val tabBar: TabBar,
        val launcher: PresetLauncher
    ) {
        val prompts = RecordingManagePrompts()
        val launches = CopyOnWriteArrayList<PresetLaunch>()

        fun controller(transfer: PresetTransfer? = null): ManagePresetsController =
            ManagePresetsController(
                service = service,
                utilityName = { id -> registry.find(service.utilityIdFor(id))?.descriptor?.displayName ?: id },
                opener = { preset -> launcher.open(preset)?.also(launches::add) != null },
                prompts = prompts,
                transfer = transfer
            )

        fun loaded(transfer: PresetTransfer? = null): ManagePresetsController {
            val controller = controller(transfer)
            onEdt { controller.refresh() }.get(WAIT, TimeUnit.SECONDS)
            return controller
        }

        fun view(tab: UtilityTab): UtilityTabView = onEdt { assertNotNull(tabBar.viewFor(tab)) }

        fun bar(tab: UtilityTab): PresetBar = assertNotNull(view(tab).presetBar)

        fun launch(preset: Preset): PresetLaunch {
            val launch = assertNotNull(onEdt { launcher.open(preset) })
            launch.applied.get(WAIT, TimeUnit.SECONDS)
            return launch
        }

        fun seed(
            utilityId: String,
            key: String,
            description: String? = null,
            options: Map<String, String> = emptyMap(),
            secrets: Map<String, String> = emptyMap(),
            lastUsedAt: Instant? = null
        ): Preset {
            val preset = Preset(
                id = UUID.randomUUID(),
                utilityId = utilityId,
                key = key,
                description = description,
                options = options,
                secrets = secrets,
                inputText = null,
                secondaryText = null,
                charset = "UTF-8",
                autoRun = false,
                createdAt = CREATED_AT,
                modifiedAt = CREATED_AT,
                lastUsedAt = lastUsedAt
            )
            assertIs<PresetSaved>(service.save(preset).get(WAIT, TimeUnit.SECONDS))
            return preset
        }
    }

    @Test
    fun `table lists every preset with times and secrets and filters case-insensitively`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging", description = "live gateway", secrets = mapOf(TOKEN to SECRET))
        fixture.seed(other.descriptor.id, "Alpha", lastUsedAt = USED_AT)
        val controller = fixture.loaded()

        onEdt {
            val model = PresetTableModel()
            model.setRows(controller.shown)
            assertEquals(
                listOf("Formatter", "Staging", "live gateway", PresetTimes.format(CREATED_AT), "Never", "Yes"),
                (0 until model.columnCount).map { model.textAt(0, it) }
            )
            assertEquals(
                listOf("Other", "Alpha", "", PresetTimes.format(CREATED_AT), PresetTimes.format(USED_AT), "No"),
                (0 until model.columnCount).map { model.textAt(1, it) }
            )
            assertEquals(
                listOf("Utility", "Key", "Description", "Modified", "Last used", "Secrets"),
                (0 until model.columnCount).map(model::getColumnName)
            )
            assertEquals(Instant::class.java, model.getColumnClass(PresetTableModel.LAST_USED))
            controller.filterBy("LIVE")
            assertEquals(listOf("Staging"), controller.shown.map { it.key })
            controller.filterBy(" oth ")
            assertEquals(listOf("Alpha"), controller.shown.map { it.key })
            controller.filterBy("stag")
            assertEquals(listOf("Staging"), controller.shown.map { it.key })
            controller.filterBy("")
            assertEquals(2, controller.shown.size)
            controller.close()
        }
        assertEquals("2026-01-02 03:04", PresetTimes.format(CREATED_AT, ZoneOffset.UTC))
    }

    @Test
    fun `rename re-prompts with the key rule and retitles tabs that applied the preset`() = withFixture { fixture ->
        val production = fixture.seed(formatter.descriptor.id, "Production", options = mapOf(MODE to "B"))
        fixture.seed(formatter.descriptor.id, "Staging")
        val controller = fixture.loaded()
        val applied = fixture.launch(production)
        val renamedByUser = fixture.launch(production)
        onEdt {
            assertEquals("Formatter: Production", applied.tab.title)
            fixture.manager.rename(renamedByUser.tab, "Mine")
        }
        fixture.prompts.answers.addAll(listOf("STAGING", "  ", "Live"))
        val row = onEdt { controller.rows.single { it.key == "Production" } }

        val outcome = onEdt { controller.rename(row) }.get(WAIT, TimeUnit.SECONDS)

        assertIs<PresetRenamed>(outcome)
        assertEquals(
            listOf(
                "Production" to null,
                "STAGING" to Messages.text("preset.save.taken", "STAGING"),
                "  " to Messages.text("preset.save.invalid.blank", PresetKeys.MAX_LENGTH)
            ),
            fixture.prompts.asked.toList()
        )
        onEdt {
            assertEquals(listOf("Live", "Staging"), controller.rows.map { it.key })
            assertEquals(Messages.text("preset.manage.renamed", "Production", "Live"), controller.message)
        }
        val bar = fixture.bar(applied.tab)
        eventually { applied.tab.title == "Formatter: Live" && bar.appliedPreset?.key == "Live" }
        eventually { bar.presets.map { it.key } == listOf("Live", "Staging") }
        onEdt { assertEquals("Mine", renamedByUser.tab.title) }
        onEdt { controller.close() }
    }

    @Test
    fun `duplicate copies options and secrets under a unique key`() = withFixture { fixture ->
        val original = fixture.seed(
            formatter.descriptor.id,
            "Gateway",
            options = mapOf(MODE to "B"),
            secrets = mapOf(TOKEN to SECRET),
            lastUsedAt = USED_AT
        )
        val controller = fixture.loaded()
        val row = onEdt { controller.rows.single() }

        val first = assertIs<PresetSaved>(onEdt { controller.duplicate(row) }.get(WAIT, TimeUnit.SECONDS))
        val second = assertIs<PresetSaved>(onEdt { controller.duplicate(row) }.get(WAIT, TimeUnit.SECONDS))

        assertEquals("Gateway (2)", first.preset.key)
        assertEquals("Gateway (3)", second.preset.key)
        val copy = assertNotNull(fixture.service.find(formatter.descriptor.id, "gateway (2)").get(WAIT, TimeUnit.SECONDS))
        assertNotEquals(original.id, copy.preset.id)
        assertEquals(mapOf(MODE to "B"), copy.preset.options)
        assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to SECRET)), copy.secrets)
        assertNull(copy.preset.lastUsedAt)
        onEdt {
            assertEquals(listOf("Gateway", "Gateway (2)", "Gateway (3)"), controller.rows.map { it.key })
            assertTrue(controller.rows.all { it.holdsSecrets })
            assertEquals(second.preset.id, controller.focusId)
            assertEquals(Messages.text("preset.manage.duplicated", "Gateway (3)"), controller.message)
            controller.close()
        }
    }

    @Test
    fun `delete asks for confirmation and clears the preset from tabs that applied it`() = withFixture { fixture ->
        val staging = fixture.seed(formatter.descriptor.id, "Staging", options = mapOf(MODE to "B"))
        fixture.seed(formatter.descriptor.id, "Keep")
        val controller = fixture.loaded()
        val applied = fixture.launch(staging)
        val row = onEdt { controller.rows.single { it.key == "Staging" } }

        fixture.prompts.confirm = false
        assertEquals(0, onEdt { controller.delete(listOf(row)) }.get(WAIT, TimeUnit.SECONDS))
        assertNotNull(fixture.service.load(staging.id).get(WAIT, TimeUnit.SECONDS))
        fixture.prompts.confirm = true
        assertEquals(1, onEdt { controller.delete(listOf(row)) }.get(WAIT, TimeUnit.SECONDS))

        assertEquals(listOf(listOf("Formatter > Staging"), listOf("Formatter > Staging")), fixture.prompts.confirmations.toList())
        assertNull(fixture.service.load(staging.id).get(WAIT, TimeUnit.SECONDS))
        onEdt {
            assertEquals(listOf("Keep"), controller.rows.map { it.key })
            assertEquals(Messages.text("preset.manage.deleted", 1), controller.message)
        }
        val bar = fixture.bar(applied.tab)
        eventually { applied.tab.presetId == null && bar.appliedPreset == null && bar.presets.map { it.key } == listOf("Keep") }
        onEdt {
            assertEquals("Formatter: Staging", applied.tab.title)
            assertEquals("", bar.displayedText)
            assertFalse(bar.revertAction.isEnabled)
            assertEquals("B", fixture.view(applied.tab).optionForm.state.values[MODE])
            controller.close()
        }
    }

    @Test
    fun `open creates a tab per selected preset with the preset applied`() = withFixture { fixture ->
        val staging = fixture.seed(formatter.descriptor.id, "Staging", options = mapOf(MODE to "B"))
        val legacy = fixture.seed(LEGACY_ID, "Old", options = mapOf(MODE to "B"))
        fixture.seed("gone", "Orphan")
        val controller = fixture.loaded()

        val opened = onEdt { controller.open(controller.rows) }

        assertEquals(2, opened)
        assertEquals(listOf(Messages.text("preset.manage.open.unavailable", "gone > Orphan")), fixture.prompts.informed.toList())
        fixture.launches.forEach { it.applied.get(WAIT, TimeUnit.SECONDS) }
        onEdt {
            val tabs = fixture.manager.openTabs()
            assertEquals(listOf("Formatter: Old", "Formatter: Staging"), tabs.map { it.title })
            assertEquals(listOf(legacy.id, staging.id), tabs.map { it.presetId })
            tabs.forEach { tab -> assertEquals("B", fixture.view(tab).optionForm.state.values[MODE]) }
            assertEquals(staging.id, fixture.bar(tabs[1]).appliedPreset?.id)
            controller.close()
        }
    }

    @Test
    fun `palette lists cached presets and opening an entry applies it`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging")
        PresetListCache(fixture.service).use { cache ->
            cache.refresh().get(WAIT, TimeUnit.SECONDS)
            val search = PaletteSearch(
                registry,
                presets = PalettePresets({ cache.summaries }, fixture.service::utilityIdFor)
            )
            assertEquals(listOf("Formatter > Staging"), search.search("stag").map { it.displayName })

            fixture.seed(formatter.descriptor.id, "Production", options = mapOf(MODE to "B"))
            eventually { search.search("prod").map { it.displayName } == listOf("Formatter > Production") }
            val entry = assertIs<PaletteEntry.PresetEntry>(search.search("prod").single())
            val launch = fixture.launch(entry.summary.preset)
            onEdt {
                assertEquals(entry.summary.preset.id, launch.tab.presetId)
                assertEquals("Formatter: Production", launch.tab.title)
                assertEquals("B", fixture.view(launch.tab).optionForm.state.values[MODE])
            }
        }
    }

    @Test
    fun `preset bar lists refresh when presets change elsewhere`() = withFixture { fixture ->
        val tab = onEdt { fixture.manager.open(formatter) }
        val bar = fixture.bar(tab)
        onEdt { bar.refresh() }.get(WAIT, TimeUnit.SECONDS)
        assertTrue(onEdt { bar.presets.isEmpty() })

        fixture.seed(formatter.descriptor.id, "Fresh")
        fixture.seed(other.descriptor.id, "Elsewhere")

        eventually { bar.presets.map { it.key } == listOf("Fresh") }
    }

    @Test
    fun `tab sync clears deleted presets and retitles automatic titles`() = withFixture { fixture ->
        val manager = TabManager(SessionService(fixture.connection), autoPersist = false)
        val retitled = ArrayList<Pair<UtilityTab, String>>()
        val sync = PresetTabSync(manager) { tab, title -> retitled += tab to title }
        val id = UUID.randomUUID()
        val automatic = manager.open(formatter)
        manager.retitle(automatic, "Formatter: Old")
        automatic.presetId = id
        val copied = manager.open(formatter)
        manager.retitle(copied, "Formatter: Old (2)")
        copied.presetId = id
        val unrelated = manager.open(formatter)

        val renamed = Preset(
            id, formatter.descriptor.id, "New", null, emptyMap(), emptyMap(), null, null, "UTF-8", false,
            CREATED_AT, CREATED_AT, null
        )
        sync.apply(PresetChange.Renamed(PresetSummary(renamed, emptySet()), "Old"))
        assertEquals(listOf(automatic to "Formatter: New"), retitled)

        sync.apply(PresetChange.Deleted(id))
        assertNull(automatic.presetId)
        assertNull(copied.presetId)
        assertNull(unrelated.presetId)
    }

    @Test
    fun `dialog enables actions by selection and keeps transfer buttons off without a transfer`() = withFixture { fixture ->
        assumeFalse(GraphicsEnvironment.isHeadless())
        fixture.seed(formatter.descriptor.id, "Staging")
        fixture.seed(formatter.descriptor.id, "Production")
        val plain = fixture.controller()
        val dialog = onEdt { ManagePresetsDialog(null, plain) }
        onEdt { plain.refresh() }.get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertEquals(Messages.text("preset.manage.title"), dialog.title)
            assertEquals(2, dialog.table.rowCount)
            assertEquals(Messages.text("preset.manage.count", 2), dialog.statusLabel.text)
            assertFalse(dialog.openAction.isEnabled)
            assertFalse(dialog.importAction.isEnabled)
            dialog.table.setRowSelectionInterval(0, 0)
            assertTrue(dialog.openAction.isEnabled)
            assertTrue(dialog.renameAction.isEnabled)
            assertTrue(dialog.duplicateAction.isEnabled)
            assertTrue(dialog.deleteAction.isEnabled)
            assertFalse(dialog.exportAction.isEnabled)
            dialog.table.setRowSelectionInterval(0, 1)
            assertFalse(dialog.renameAction.isEnabled)
            assertTrue(dialog.deleteAction.isEnabled)
            dialog.filterField.text = "STAG"
            assertEquals(1, dialog.table.rowCount)
            assertEquals(listOf("Staging"), dialog.selectedRows().map { it.key })
            dialog.dispose()
        }

        val transfer = RecordingTransfer()
        val withTransfer = fixture.controller(transfer)
        val second = onEdt { ManagePresetsDialog(null, withTransfer) }
        onEdt { withTransfer.refresh() }.get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertTrue(second.importAction.isEnabled)
            second.table.setRowSelectionInterval(0, 0)
            assertTrue(second.exportAction.isEnabled)
            second.exportAction.actionPerformed(null)
            second.importAction.actionPerformed(null)
        }
        assertEquals(listOf(listOf("Production")), transfer.exported.toList())
        assertEquals(1, transfer.imports)
        onEdt { second.dispose() }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            SessionSchema().apply(connection)
            val protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, SecretTable("utility_preset_secret"))
            )
            val replacements = mapOf(LEGACY_ID to formatter.descriptor.id)
            PresetService(PresetStore(connection, protection), replacementFor = replacements::get).use { service ->
                UtilityExecutor(workerCount = 1).use { executor ->
                    val manager = TabManager(SessionService(connection), autoPersist = false)
                    val support = PresetSupport(service, { tab, title -> manager.retitle(tab, title) }, QuietPrompts())
                    val tabBar = onEdt {
                        TabBar(manager, { tab -> UtilityTabView(tab, executor, presets = support) }, {}, { manager.close(it) })
                    }
                    val sync = PresetTabSync(manager) { tab, title -> manager.retitle(tab, title) }
                    val subscription = service.addChangeListener { change -> sync.apply(change) }
                    try {
                        val launcher = PresetLauncher(registry, manager, service, tabBar::viewFor)
                        block(Fixture(connection, service, manager, tabBar, launcher))
                    } finally {
                        subscription.close()
                        onEdt { tabBar.close() }
                    }
                }
            }
        }
    }

    private companion object {
        const val MODE = "mode"
        const val TOKEN = "token"
        const val SECRET = "S3CRET-TOKEN"
        const val LEGACY_ID = "legacy.formatter"
        const val WAIT = 10L
        const val EVENTUALLY_MILLIS = 10_000L
        val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        val USED_AT: Instant = Instant.parse("2026-02-03T04:05:06Z")
        val formatter = SampleUtility("formatter", "Formatter")
        val other = SampleUtility("other", "Other")
        val registry = UtilityRegistry(listOf(formatter, other))

        fun <T> onEdt(block: () -> T): T {
            if (SwingUtilities.isEventDispatchThread()) return block()
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return assertNotNull(result).getOrThrow()
        }

        fun eventually(condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + EVENTUALLY_MILLIS
            while (System.currentTimeMillis() < deadline) {
                if (onEdt(condition)) return
                Thread.sleep(20)
            }
            fail("The condition did not hold within $EVENTUALLY_MILLIS ms")
        }
    }
}
