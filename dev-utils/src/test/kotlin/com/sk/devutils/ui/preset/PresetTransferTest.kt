package com.sk.devutils.ui.preset

import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.devutils.app.MasterPasswordControl
import com.sk.devutils.app.MasterPasswordOutcome
import com.sk.devutils.app.PresetChange
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.BundleOutcome
import com.sk.devutils.persist.BundleSecretsMode
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetBundleCodec
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.RecipeImport
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SecretsExport
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.ui.shell.ShellActionIds
import com.sk.devutils.ui.shell.ShellActionRules
import com.sk.devutils.ui.shell.ShellContext
import java.awt.Component
import java.awt.GraphicsEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.LinkedList
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.io.path.createTempDirectory
import org.junit.jupiter.api.Assumptions.assumeFalse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresetTransferTest {

    private class SampleUtility(
        id: String,
        name: String,
        inputKind: InputKind = InputKind.TEXT,
        options: List<UtilityOption> = listOf(
            UtilityOption.Choice(MODE, "Mode", listOf("A", "B"), "A"),
            UtilityOption.TextField(TOKEN, "Token", "", required = false, secret = true)
        )
    ) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.FORMATTING,
            summary = name,
            inputKind = inputKind,
            options = options,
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
        var asked = 0

        override fun askPassword(parent: Component?, problem: String?): CharArray? {
            asked++
            return answers.poll()?.toCharArray()
        }

        override fun inform(parent: Component?, message: String) = Unit
    }

    private class RecordingImportPrompts : ImportPrompts {
        val replies = LinkedList<PassphraseReply>()
        val asked = CopyOnWriteArrayList<Pair<Int, Boolean>>()
        val errors = CopyOnWriteArrayList<String>()
        val previews = LinkedBlockingQueue<ImportPreview>()
        var file: Path? = null

        override fun chooseFile(parent: Component?): Path? = file

        override fun askPassphrase(parent: Component?, secretCount: Int, wrong: Boolean): PassphraseReply {
            asked += secretCount to wrong
            return replies.poll() ?: PassphraseReply.Cancel
        }

        override fun showError(parent: Component?, message: String) {
            errors += message
        }

        override fun preview(parent: Component?, preview: ImportPreview) {
            previews += preview
        }

        override fun showSummary(parent: Component?, summary: ImportSummary) = Unit
    }

    private class Fixture(
        val service: PresetService,
        val control: MasterPasswordControl,
        val recipes: RecipeStore,
        val directory: Path
    ) {
        val unlockPrompts = RecordingUnlockPrompts()
        val unlock = UnlockPrompt(control, unlockPrompts)
        val importPrompts = RecordingImportPrompts()
        val codec = PresetBundleCodec(appVersion = "test")
        val changes = CopyOnWriteArrayList<PresetChange>()

        fun exporter(): ExportPresetsController =
            ExportPresetsController(service, { id -> registry.find(id)?.descriptor?.displayName ?: id }, { recipes.list() }, unlock, codec)

        fun importer(): ImportPresetsController =
            ImportPresetsController(service, { id -> registry.find(id)?.descriptor }, recipes, unlock, importPrompts, codec)

        fun seed(
            utilityId: String,
            key: String,
            options: Map<String, String> = emptyMap(),
            secrets: Map<String, String> = emptyMap()
        ): Preset {
            val preset = Preset(
                UUID.randomUUID(), utilityId, key, null, options, secrets, null, null, "UTF-8", false, CREATED_AT, CREATED_AT, null
            )
            assertIs<PresetSaved>(service.save(preset).get(WAIT, TimeUnit.SECONDS))
            return preset
        }

        fun keys(utilityId: String): List<String> =
            service.list(utilityId).get(WAIT, TimeUnit.SECONDS).map { it.preset.key }

        fun find(utilityId: String, key: String) = assertNotNull(service.find(utilityId, key).get(WAIT, TimeUnit.SECONDS))

        fun protectAndLock() {
            assertEquals(MasterPasswordOutcome.DONE, control.enable(MASTER.toCharArray()).get(WAIT, TimeUnit.SECONDS))
            assertEquals(MasterPasswordOutcome.DONE, control.lock().get(WAIT, TimeUnit.SECONDS))
            onEdt { }
            assertEquals(ProtectionState.LOCKED, control.state)
        }

        fun startImport(text: String): Pair<CompletableFuture<ImportSummary?>, ImportPreview> {
            val result = onEdt { importer().openText(text, null) }
            return result to assertNotNull(importPrompts.previews.poll(WAIT, TimeUnit.SECONDS))
        }

        fun finish(result: CompletableFuture<ImportSummary?>, preview: ImportPreview): ImportSummary {
            onEdt { preview.importNow() }
            return assertNotNull(result.get(WAIT, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `export writes the selected presets with recipes and encrypted secrets`() = withFixture { fixture ->
        val staging = fixture.seed(formatter.descriptor.id, "Staging", mapOf(MODE to "B"), mapOf(TOKEN to SECRET))
        fixture.seed(formatter.descriptor.id, "Skipped", secrets = mapOf(TOKEN to "other"))
        val alpha = fixture.seed(other.descriptor.id, "Alpha")
        assertNotNull(fixture.recipes.save("decode", listOf(PipelineStep(formatter.descriptor.id, mapOf(MODE to "A")))))
        val controller = fixture.exporter()
        onEdt { controller.refresh(listOf(staging.id, alpha.id)) }.get(WAIT, TimeUnit.SECONDS)
        val target = fixture.directory.resolve("bundle")

        val result = onEdt {
            assertEquals(listOf("Staging", "Alpha"), controller.selectedRows.map { it.key }.sortedDescending())
            controller.setIncludeRecipes(true)
            controller.setIncludeSecrets(true)
            controller.export(target, PASSPHRASE.toCharArray(), PASSPHRASE.toCharArray())
        }.get(WAIT, TimeUnit.SECONDS)

        val exported = assertIs<ExportResult.Exported>(result)
        assertEquals(fixture.directory.resolve("bundle.yaml"), exported.path)
        assertEquals(ExportResult.Exported(exported.path, 2, 1, 1, 0, false), exported)
        val text = Files.readString(exported.path)
        assertFalse(text.contains(SECRET), text)
        val bundle = assertIs<BundleOutcome.Ready>(fixture.codec.decode(text, PASSPHRASE.toCharArray())).bundle
        assertEquals(BundleSecretsMode.ENCRYPTED, bundle.secretsMode)
        assertEquals(setOf("Staging", "Alpha"), bundle.decodedPresets.map { it.key }.toSet())
        val decoded = bundle.decodedPresets.single { it.key == "Staging" }
        assertEquals(mapOf(TOKEN to SECRET), decoded.secrets)
        assertEquals(mapOf(MODE to "B"), decoded.options)
        assertEquals(listOf("decode"), bundle.decodedRecipes.map { it.name })
        assertTrue(onEdt { controller.message.orEmpty().contains("bundle.yaml") })
    }

    @Test
    fun `export without secrets marks them excluded and selection follows the filter`() = withFixture { fixture ->
        val staging = fixture.seed(formatter.descriptor.id, "Staging", secrets = mapOf(TOKEN to SECRET))
        fixture.seed(other.descriptor.id, "Alpha")
        assertNotNull(fixture.recipes.save("decode", emptyList()))
        val controller = fixture.exporter()
        onEdt { controller.refresh() }.get(WAIT, TimeUnit.SECONDS)

        val result = onEdt {
            assertEquals(2, controller.selectedRows.size)
            controller.selectShown(false)
            assertFalse(controller.canExport)
            controller.filterBy("oth")
            controller.selectShown(true)
            controller.filterBy("")
            assertEquals(listOf("Alpha"), controller.selectedRows.map { it.key })
            controller.setSelected(staging.id, true)
            controller.export(fixture.directory.resolve("plain.yml"), null, null)
        }.get(WAIT, TimeUnit.SECONDS)

        val exported = assertIs<ExportResult.Exported>(result)
        assertEquals(ExportResult.Exported(fixture.directory.resolve("plain.yml"), 2, 0, 0, 1, false), exported)
        val bundle = assertIs<BundleOutcome.Ready>(fixture.codec.decode(Files.readString(exported.path))).bundle
        assertEquals(BundleSecretsMode.NONE, bundle.secretsMode)
        val decoded = bundle.decodedPresets.single { it.key == "Staging" }
        assertEquals(emptyMap(), decoded.secrets)
        assertEquals(setOf(TOKEN), decoded.excludedSecretRoles)
        assertTrue(bundle.decodedRecipes.isEmpty())
    }

    @Test
    fun `export requires a selection and a passphrase of eight characters entered twice`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging", secrets = mapOf(TOKEN to SECRET))
        val controller = fixture.exporter()
        onEdt { controller.refresh() }.get(WAIT, TimeUnit.SECONDS)
        val target = fixture.directory.resolve("never.yaml")

        onEdt {
            assertEquals(
                Messages.text("preset.export.passphrase.short", PresetBundleCodec.MIN_PASSPHRASE_LENGTH),
                controller.passphraseProblem("short".toCharArray(), "short".toCharArray())
            )
            assertEquals(
                Messages.text("preset.export.passphrase.mismatch"),
                controller.passphraseProblem(PASSPHRASE.toCharArray(), "different phrase".toCharArray())
            )
            assertNull(controller.passphraseProblem(PASSPHRASE.toCharArray(), PASSPHRASE.toCharArray()))
            assertEquals("dev-utils-presets-", controller.defaultFileName().take(18))
            assertTrue(controller.defaultFileName().endsWith(".yaml"))
            controller.setIncludeSecrets(true)
        }
        val entered = PASSPHRASE.toCharArray()
        val mismatch = onEdt { controller.export(target, entered, "another phrase".toCharArray()) }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(ExportResult.Rejected(Messages.text("preset.export.passphrase.mismatch")), mismatch)
        assertTrue(entered.all { it == '\u0000' })
        val empty = onEdt {
            controller.selectShown(false)
            controller.export(target, PASSPHRASE.toCharArray(), PASSPHRASE.toCharArray())
        }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(ExportResult.Rejected(Messages.text("preset.export.none")), empty)
        assertFalse(Files.exists(target))
    }

    @Test
    fun `locked export asks to unlock and leaves secrets out when declined`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "Staging", secrets = mapOf(TOKEN to SECRET))
        fixture.protectAndLock()
        val controller = fixture.exporter()
        onEdt { controller.refresh() }.get(WAIT, TimeUnit.SECONDS)
        onEdt { controller.setIncludeSecrets(true) }
        fixture.unlockPrompts.answers += null as String?

        val declined = onEdt {
            controller.export(fixture.directory.resolve("locked.yaml"), PASSPHRASE.toCharArray(), PASSPHRASE.toCharArray())
        }.get(WAIT, TimeUnit.SECONDS)

        val exported = assertIs<ExportResult.Exported>(declined)
        assertEquals(ExportResult.Exported(exported.path, 1, 0, 0, 1, true), exported)
        val bundle = assertIs<BundleOutcome.Ready>(fixture.codec.decode(Files.readString(exported.path))).bundle
        assertEquals(setOf(TOKEN), bundle.decodedPresets.single().excludedSecretRoles)
        assertTrue(onEdt { controller.message.orEmpty().contains(Messages.text("preset.export.done.locked")) })

        fixture.unlockPrompts.answers += MASTER
        val unlocked = onEdt {
            controller.export(fixture.directory.resolve("open.yaml"), PASSPHRASE.toCharArray(), PASSPHRASE.toCharArray())
        }.get(WAIT, TimeUnit.SECONDS)
        assertEquals(ExportResult.Exported(fixture.directory.resolve("open.yaml"), 1, 0, 1, 0, false), unlocked)
        assertEquals(2, fixture.unlockPrompts.asked)
    }

    @Test
    fun `import preview reports each status and applies skip overwrite and rename`() = withFixture { fixture ->
        val existing = fixture.seed(formatter.descriptor.id, "Staging", mapOf(MODE to "A"))
        fixture.seed(formatter.descriptor.id, "Staging (2)")
        val alpha = fixture.seed(other.descriptor.id, "Alpha", mapOf(MODE to "A"))
        assertNotNull(fixture.recipes.save("decode", listOf(PipelineStep(other.descriptor.id, emptyMap()))))
        assertNotNull(fixture.recipes.save("keep", listOf(PipelineStep(formatter.descriptor.id, mapOf(MODE to "A")))))
        val subscription = fixture.service.addChangeListener { fixture.changes += it }

        val (result, preview) = fixture.startImport(MIXED_BUNDLE)

        val rows = preview.rows
        assertEquals(
            listOf(
                ImportStatus.CONFLICT, ImportStatus.NEW, ImportStatus.UNKNOWN_UTILITY, ImportStatus.NEW,
                ImportStatus.CONFLICT, ImportStatus.INVALID, ImportStatus.INVALID
            ),
            rows.map { it.status }
        )
        assertEquals(listOf("Formatter", "Formatter", "gone", "Formatter", "Other"), rows.take(5).map { it.utilityName })
        assertEquals(listOf("Mode", "extra"), rows[1].skipped.map { it.label })
        assertEquals(setOf(TOKEN), rows[1].excludedSecretRoles)
        assertEquals(existing.id, rows[0].existing?.preset?.id)
        assertTrue(rows[5].reason.orEmpty().contains("key is missing"), rows[5].reason)
        assertEquals(Messages.text("preset.import.reason.duplicate"), rows[6].reason?.substringBefore(" (line"))
        onEdt {
            assertEquals(List(7) { if (it == 1 || it == 3) ImportAction.CREATE else ImportAction.SKIP }, rows.map { it.action })
            preview.setAction(rows[1], ImportAction.SKIP)
            assertEquals(ImportAction.CREATE, rows[1].action)
            preview.setAction(rows[0], ImportAction.RENAME)
            preview.setAction(rows[4], ImportAction.OVERWRITE)
            assertEquals("STAGING (3)", rows[0].renameTo)
            val model = ImportTableModel(preview)
            assertEquals(listOf("Formatter", "STAGING", "Conflict", "Rename to STAGING (3)"), (0..3).map { model.textAt(0, it) })
            assertEquals("Unknown utility", model.textAt(2, ImportTableModel.STATUS))
            assertTrue(model.isCellEditable(0, ImportTableModel.ACTION))
            assertFalse(model.isCellEditable(1, ImportTableModel.ACTION))
        }

        val summary = fixture.finish(result, preview)

        assertEquals(
            ImportSummary(
                created = 2, overwritten = 1, renamed = 1, skipped = 1, invalid = 2, secretsNotImported = 1,
                defaults = listOf(ImportedDefaults("Formatter > Prod", listOf("Mode", "extra"))),
                recipes = RecipeImport(added = 1, renamed = 1, skipped = 1)
            ),
            summary
        )
        assertTrue(summary.text().startsWith(Messages.text("preset.import.summary.counts", 2, 1, 1, 1, 2)), summary.text())
        assertEquals(listOf("Legacy", "Prod", "Staging", "Staging (2)", "STAGING (3)"), fixture.keys(formatter.descriptor.id))
        assertEquals(mapOf(MODE to "A"), fixture.find(formatter.descriptor.id, "Staging").preset.options)
        assertEquals(mapOf(MODE to "B"), fixture.find(formatter.descriptor.id, "staging (3)").preset.options)
        assertEquals(emptyMap(), fixture.find(formatter.descriptor.id, "Prod").preset.options)
        val overwritten = fixture.find(other.descriptor.id, "Alpha").preset
        assertEquals(alpha.id, overwritten.id)
        assertEquals(mapOf(MODE to "B"), overwritten.options)
        assertEquals(alpha.createdAt, overwritten.createdAt)
        assertEquals(listOf("decode", "keep", "decode (2)", "fresh"), fixture.recipes.names())
        onEdt { }
        assertEquals(4, fixture.changes.filterIsInstance<PresetChange.Saved>().size)
        subscription.close()
    }

    @Test
    fun `conflicts default to skip and imported keys count when renaming`() = withFixture { fixture ->
        fixture.seed(formatter.descriptor.id, "A", mapOf(MODE to "A"))
        fixture.seed(formatter.descriptor.id, "A (2)", mapOf(MODE to "A"))
        val text = fixture.codec.encode(
            listOf(
                bundled("a").copy(options = mapOf(MODE to "B")),
                bundled("A (3)"),
                bundled("a (2)").copy(options = mapOf(MODE to "B"))
            ),
            emptyList(),
            SecretsExport.None
        )

        val (skipping, untouched) = fixture.startImport(text)
        assertEquals(listOf(ImportStatus.CONFLICT, ImportStatus.NEW, ImportStatus.CONFLICT), untouched.rows.map { it.status })
        assertEquals(
            listOf(ImportAction.SKIP, ImportAction.CREATE, ImportAction.SKIP),
            untouched.rows.map { it.action }
        )
        val skipped = fixture.finish(skipping, untouched)
        assertEquals(1, skipped.created)
        assertEquals(2, skipped.skipped)
        assertEquals(setOf("A", "A (2)", "A (3)"), fixture.keys(formatter.descriptor.id).toSet())
        assertEquals(mapOf(MODE to "A"), fixture.find(formatter.descriptor.id, "a").preset.options)

        val (renaming, preview) = fixture.startImport(text)
        assertEquals(
            listOf(ImportStatus.CONFLICT, ImportStatus.CONFLICT, ImportStatus.CONFLICT),
            preview.rows.map { it.status }
        )
        onEdt {
            preview.setAction(preview.rows[0], ImportAction.RENAME)
            preview.setAction(preview.rows[2], ImportAction.RENAME)
            assertEquals(listOf("a (4)", null, "a (2) (2)"), preview.rows.map { it.renameTo })
        }
        val renamed = fixture.finish(renaming, preview)
        assertEquals(2, renamed.renamed)
        assertEquals(1, renamed.skipped)
        assertEquals(
            setOf("A", "A (2)", "A (3)", "a (4)", "a (2) (2)"),
            fixture.keys(formatter.descriptor.id).toSet()
        )
        assertEquals(mapOf(MODE to "B"), fixture.find(formatter.descriptor.id, "a (4)").preset.options)
    }

    @Test
    fun `wrong passphrase can be retried or the presets imported without secrets`() = withFixture { fixture ->
        val source = Preset(
            UUID.randomUUID(), formatter.descriptor.id, "Signer", null, mapOf(MODE to "B"), mapOf(TOKEN to SECRET),
            null, null, "UTF-8", false, CREATED_AT, CREATED_AT, null
        )
        val text = fixture.codec.encode(listOf(source), emptyList(), SecretsExport.Encrypted(PASSPHRASE.toCharArray()))
        fixture.importPrompts.replies += PassphraseReply.Entered("wrong passphrase".toCharArray())
        fixture.importPrompts.replies += PassphraseReply.WithoutSecrets

        val (first, skipped) = fixture.startImport(text)
        assertTrue(skipped.secretsSkipped)
        val withoutSecrets = fixture.finish(first, skipped)

        assertEquals(listOf(1 to false, 1 to true), fixture.importPrompts.asked.toList())
        assertEquals(1, withoutSecrets.created)
        assertEquals(1, withoutSecrets.secretsNotImported)
        assertEquals(PresetSecrets.None, fixture.find(formatter.descriptor.id, "Signer").secrets)

        fixture.importPrompts.asked.clear()
        fixture.importPrompts.replies += PassphraseReply.Entered("still wrong!".toCharArray())
        fixture.importPrompts.replies += PassphraseReply.Entered(PASSPHRASE.toCharArray())
        val (second, retried) = fixture.startImport(text)
        val row = retried.rows.single()
        assertEquals(ImportStatus.CONFLICT, row.status)
        onEdt { retried.setAction(row, ImportAction.OVERWRITE) }
        val withSecrets = fixture.finish(second, retried)

        assertEquals(listOf(1 to false, 1 to true), fixture.importPrompts.asked.toList())
        assertEquals(1, withSecrets.overwritten)
        assertEquals(0, withSecrets.secretsNotImported)
        assertEquals(PresetSecrets.Revealed(mapOf(TOKEN to SECRET)), fixture.find(formatter.descriptor.id, "Signer").secrets)

        fixture.importPrompts.replies += PassphraseReply.Cancel
        val cancelled = onEdt { fixture.importer().openText(text, null) }.get(WAIT, TimeUnit.SECONDS)
        assertNull(cancelled)
    }

    @Test
    fun `files that are malformed or of another format or version import nothing`() = withFixture { fixture ->
        val malformed = fixture.directory.resolve("broken.yaml")
        Files.writeString(malformed, "format: dev-utils-presets\nformatVersion: 1\npresets: [\n")
        fixture.importPrompts.file = malformed
        assertNull(onEdt { fixture.importer().run(null) }.get(WAIT, TimeUnit.SECONDS))
        val other = onEdt { fixture.importer().openText("format: something-else\nformatVersion: 1\n", null) }
        assertNull(other.get(WAIT, TimeUnit.SECONDS))
        val newer = onEdt { fixture.importer().openText("format: dev-utils-presets\nformatVersion: 9\n", null) }
        assertNull(newer.get(WAIT, TimeUnit.SECONDS))

        val errors = fixture.importPrompts.errors.toList()
        assertEquals(3, errors.size)
        assertTrue(errors[0].startsWith(Messages.text("preset.import.malformed", "").trim()), errors[0])
        assertTrue(errors[0].contains("Line "), errors[0])
        assertEquals(Messages.text("preset.import.wrongFormat", "something-else", PresetBundleCodec.FORMAT_NAME), errors[1])
        assertEquals(Messages.text("preset.import.version", 9L, PresetBundleCodec.FORMAT_VERSION), errors[2])
        assertTrue(fixture.importPrompts.previews.isEmpty())
        assertTrue(fixture.keys(formatter.descriptor.id).isEmpty())
    }

    @Test
    fun `import saves nothing when one preset fails inside the transaction`() = withFixture { fixture ->
        val text = fixture.codec.encode(
            listOf(bundled("First"), bundled("Second"), bundled("Third")),
            emptyList(),
            SecretsExport.None
        )
        val (result, preview) = fixture.startImport(text)
        assertEquals(List(3) { ImportStatus.NEW }, preview.rows.map { it.status })
        val taken = fixture.seed(formatter.descriptor.id, "second")

        onEdt { preview.importNow() }
        val deadline = System.currentTimeMillis() + WAIT * 1000
        while (onEdt { preview.busy } && System.currentTimeMillis() < deadline) Thread.sleep(20)

        onEdt {
            assertFalse(preview.busy)
            assertEquals(Messages.text("preset.import.changed", "Formatter > Second"), preview.message)
            assertFalse(result.isDone)
            preview.cancel()
        }
        assertNull(result.get(WAIT, TimeUnit.SECONDS))
        assertEquals(listOf(taken.key), fixture.keys(formatter.descriptor.id))
    }

    @Test
    fun `import into a locked store asks to unlock and drops secrets when declined`() = withFixture { fixture ->
        val source = bundled("Signer").copy(secrets = mapOf(TOKEN to SECRET))
        val text = fixture.codec.encode(listOf(source), emptyList(), SecretsExport.Encrypted(PASSPHRASE.toCharArray()))
        fixture.protectAndLock()
        fixture.importPrompts.replies += PassphraseReply.Entered(PASSPHRASE.toCharArray())
        fixture.unlockPrompts.answers += null as String?

        val (result, preview) = fixture.startImport(text)
        val summary = fixture.finish(result, preview)

        assertEquals(1, fixture.unlockPrompts.asked)
        assertEquals(1, summary.created)
        assertEquals(1, summary.secretsNotImported)
        assertEquals(PresetSecrets.None, fixture.find(formatter.descriptor.id, "Signer").secrets)
    }

    @Test
    fun `import moves legacy schema options into the second input`() = withFixture { fixture ->
        val legacy = bundled("Schema").copy(
            utilityId = jsonFormatter.descriptor.id,
            options = mapOf("schema" to SCHEMA, INDENT to "4")
        )
        val text = fixture.codec.encode(listOf(legacy), emptyList(), SecretsExport.None)

        val (result, preview) = fixture.startImport(text)
        assertTrue(preview.rows.single().skipped.isEmpty())
        fixture.finish(result, preview)

        val stored = fixture.find(jsonFormatter.descriptor.id, "Schema").preset
        assertEquals(mapOf(INDENT to "4"), stored.options)
        assertEquals(SCHEMA, stored.secondaryText)
    }

    @Test
    fun `preset transfer menu items are enabled with the preset store`() {
        val context = ShellContext.EMPTY.copy(presetStoreAvailable = true)
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.IMPORT_PRESETS, context))
        assertTrue(ShellActionRules.isEnabled(ShellActionIds.EXPORT_PRESETS, context))
        assertFalse(ShellActionRules.isEnabled(ShellActionIds.IMPORT_PRESETS, ShellContext.EMPTY))
    }

    @Test
    fun `dialogs name their controls and follow the controller state`() = withFixture { fixture ->
        assumeFalse(GraphicsEnvironment.isHeadless())
        fixture.seed(formatter.descriptor.id, "Staging", secrets = mapOf(TOKEN to SECRET))
        val controller = fixture.exporter()
        val prompts = object : ExportPrompts {
            override fun chooseFile(parent: Component?, defaultName: String): Path? = null

            override fun inform(parent: Component?, message: String) = Unit
        }
        val dialog = onEdt { ExportPresetsDialog(null, controller, prompts) }
        onEdt { controller.refresh() }.get(WAIT, TimeUnit.SECONDS)
        onEdt {
            assertEquals(1, dialog.table.rowCount)
            assertTrue(dialog.exportAction.isEnabled)
            assertFalse(dialog.passphraseField.isEnabled)
            dialog.includeSecrets.doClick()
            assertTrue(dialog.passphraseField.isEnabled)
            dialog.passphraseField.text = "short"
            dialog.confirmField.text = "short"
            assertEquals(
                Messages.text("preset.export.passphrase.short", PresetBundleCodec.MIN_PASSPHRASE_LENGTH),
                dialog.passphraseError.text
            )
            dialog.selectNoneAction.actionPerformed(null)
            assertFalse(dialog.exportAction.isEnabled)
            listOf(dialog.table, dialog.filterField, dialog.includeRecipes, dialog.includeSecrets, dialog.passphraseField, dialog.confirmField)
                .forEach { assertFalse(it.accessibleContext.accessibleName.isNullOrBlank()) }
            dialog.dispose()
        }

        val (_, preview) = fixture.startImport(fixture.codec.encode(listOf(bundled("Staging")), emptyList(), SecretsExport.None))
        onEdt {
            val importDialog = ImportPresetsDialog(null, preview)
            assertEquals(1, importDialog.table.rowCount)
            assertFalse(importDialog.table.accessibleContext.accessibleName.isNullOrBlank())
            preview.cancel()
            assertFalse(importDialog.isDisplayable)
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
            val replacements = mapOf(LEGACY_ID to formatter.descriptor.id)
            PresetService(PresetStore(connection, protection), replacementFor = replacements::get).use { service ->
                val fixture = Fixture(
                    service,
                    MasterPasswordControl(protection, service),
                    RecipeStore(SessionService(connection)),
                    createTempDirectory("dev-utils-transfer")
                )
                try {
                    block(fixture)
                } finally {
                    fixture.unlock.close()
                }
            }
        }
    }

    private companion object {
        const val MODE = "mode"
        const val TOKEN = "token"
        const val INDENT = "indent"
        const val SECRET = "S3CRET-TOKEN"
        const val PASSPHRASE = "bundle passphrase"
        const val MASTER = "correct horse battery"
        const val LEGACY_ID = "legacy.formatter"
        const val SCHEMA = "{\"type\":\"object\"}"
        const val WAIT = 30L
        val CREATED_AT: Instant = Instant.parse("2026-01-02T03:04:05Z")
        val formatter = SampleUtility("formatter", "Formatter")
        val other = SampleUtility("other", "Other")
        val jsonFormatter = SampleUtility(
            JsonFormatterTool.ID,
            "JSON Formatter",
            InputKind.DUAL_TEXT,
            listOf(UtilityOption.Choice(INDENT, "Indent", listOf("2", "4"), "2"))
        )
        val registry = UtilityRegistry(listOf(formatter, other, jsonFormatter))

        val MIXED_BUNDLE = """
            format: dev-utils-presets
            formatVersion: 1
            secrets:
              mode: NONE
            presets:
              - utility: formatter
                key: STAGING
                options:
                  mode: B
              - utility: formatter
                key: Prod
                options:
                  mode: Z
                  extra: "1"
                secrets:
                  token: { excluded: true }
              - utility: gone
                key: X
              - utility: legacy.formatter
                key: Legacy
              - utility: other
                key: alpha
                options:
                  mode: B
              - utility: formatter
                description: no key
              - utility: formatter
                key: prod
            recipes:
              - name: decode
                steps:
                  - { utility: formatter, options: { mode: A } }
              - name: keep
                steps:
                  - { utility: formatter, options: { mode: A } }
              - name: fresh
                steps:
                  - { utility: other, options: {} }
        """.trimIndent()

        fun bundled(key: String): Preset =
            Preset(
                UUID.randomUUID(), formatter.descriptor.id, key, null, emptyMap(), emptyMap(), null, null, "UTF-8", false,
                CREATED_AT, CREATED_AT, null
            )

        fun <T> onEdt(block: () -> T): T {
            if (SwingUtilities.isEventDispatchThread()) return block()
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return assertNotNull(result).getOrThrow()
        }
    }
}
