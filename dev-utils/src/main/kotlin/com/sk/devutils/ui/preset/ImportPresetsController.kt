package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.PresetService
import com.sk.devutils.app.ProtectionState
import com.sk.devutils.app.SkipReason
import com.sk.devutils.app.SkippedOption
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.BundleLocation
import com.sk.devutils.persist.BundleOutcome
import com.sk.devutils.persist.BundlePreset
import com.sk.devutils.persist.BundlePresetEntry
import com.sk.devutils.persist.BundleRecipe
import com.sk.devutils.persist.BundleRecipeEntry
import com.sk.devutils.persist.InvalidPresetKey
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetBatchOutcome
import com.sk.devutils.persist.PresetBatchRejected
import com.sk.devutils.persist.PresetBatchSaved
import com.sk.devutils.persist.PresetBundle
import com.sk.devutils.persist.PresetBundleCodec
import com.sk.devutils.persist.PresetKeyProblem
import com.sk.devutils.persist.PresetKeyTaken
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetSecretsLocked
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.persist.RecipeImport
import com.sk.devutils.persist.RecipeStore
import com.sk.devutils.persist.SecretsChoice
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.UtilityDescriptor
import java.awt.Component
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.IllegalCharsetNameException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import javax.swing.SwingUtilities

enum class ImportStatus { NEW, CONFLICT, UNKNOWN_UTILITY, INVALID }

enum class ImportAction { CREATE, SKIP, OVERWRITE, RENAME }

sealed interface PassphraseReply {
    class Entered(val passphrase: CharArray) : PassphraseReply {
        override fun toString(): String = "Entered(passphrase=***)"
    }

    data object WithoutSecrets : PassphraseReply

    data object Cancel : PassphraseReply
}

interface ImportPrompts {
    fun chooseFile(parent: Component?): Path?

    fun askPassphrase(parent: Component?, secretCount: Int, wrong: Boolean): PassphraseReply

    fun showError(parent: Component?, message: String)

    fun preview(parent: Component?, preview: ImportPreview)

    fun showSummary(parent: Component?, summary: ImportSummary)
}

class ImportRow internal constructor(
    val index: Int,
    val utilityId: String?,
    val targetUtilityId: String?,
    val utilityName: String,
    val key: String,
    val status: ImportStatus,
    val reason: String?,
    val skipped: List<SkippedOption>,
    val excludedSecretRoles: Set<String>,
    internal val prepared: Preset?,
    val existing: PresetSummary?
) {
    var action: ImportAction = defaultAction(status)
        internal set

    var renameTo: String? = null
        internal set

    val actions: List<ImportAction>
        get() = if (status == ImportStatus.CONFLICT) CONFLICT_ACTIONS else listOf(action)

    val editable: Boolean get() = status == ImportStatus.CONFLICT

    val label: String get() = Messages.text("preset.manage.label", utilityName, key)

    override fun toString(): String = "ImportRow(index=$index, utilityId=$utilityId, key=$key, status=$status, action=$action)"

    companion object {
        val CONFLICT_ACTIONS: List<ImportAction> = listOf(ImportAction.SKIP, ImportAction.OVERWRITE, ImportAction.RENAME)

        private fun defaultAction(status: ImportStatus): ImportAction =
            if (status == ImportStatus.NEW) ImportAction.CREATE else ImportAction.SKIP
    }
}

data class ImportedDefaults(val label: String, val options: List<String>)

data class ImportSummary(
    val created: Int,
    val overwritten: Int,
    val renamed: Int,
    val skipped: Int,
    val invalid: Int,
    val secretsNotImported: Int,
    val defaults: List<ImportedDefaults> = emptyList(),
    val recipes: RecipeImport? = null,
    val invalidRecipes: Int = 0,
    val recipesFailed: Boolean = false
) {
    fun text(): String {
        val lines = ArrayList<String>()
        lines += Messages.text("preset.import.summary.counts", created, overwritten, renamed, skipped, invalid)
        lines += Messages.text("preset.import.summary.secrets", secretsNotImported)
        recipes?.takeIf { it.added + it.renamed + it.skipped > 0 }?.let {
            lines += Messages.text("preset.import.summary.recipes", it.added, it.renamed, it.skipped)
        }
        if (invalidRecipes > 0) lines += Messages.text("preset.import.summary.recipes.invalid", invalidRecipes)
        if (recipesFailed) lines += Messages.text("preset.import.summary.recipes.failed")
        defaults.forEach { lines += Messages.text("preset.import.summary.defaults", it.label, it.options.joinToString(LIST_SEPARATOR)) }
        return lines.joinToString("\n")
    }

    private companion object {
        const val LIST_SEPARATOR = ", "
    }
}

class ImportPreview internal constructor(
    val rows: List<ImportRow>,
    val recipes: List<BundleRecipe>,
    val invalidRecipes: Int,
    val secretsSkipped: Boolean,
    private val existingKeys: Map<String, Set<String>>,
    private val runner: (ImportPreview, Component?) -> CompletableFuture<ImportSummary?>
) {
    private val listeners = ArrayList<() -> Unit>()

    val finished: CompletableFuture<ImportSummary?> = CompletableFuture()

    var busy: Boolean = false
        internal set

    var message: String? = null
        internal set

    init {
        recomputeRenames()
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun setAction(row: ImportRow, action: ImportAction) {
        require(row in rows) { "The row is not part of this preview" }
        if (!row.editable || action !in row.actions || row.action == action) return
        row.action = action
        recomputeRenames()
        changed()
    }

    fun actionText(row: ImportRow, action: ImportAction = row.action): String = when (action) {
        ImportAction.CREATE -> Messages.text("preset.import.action.create")
        ImportAction.SKIP -> Messages.text("preset.import.action.skip")
        ImportAction.OVERWRITE -> Messages.text("preset.import.action.overwrite")
        ImportAction.RENAME -> row.renameTo?.takeIf { row.action == ImportAction.RENAME }
            ?.let { Messages.text("preset.import.action.renameTo", it) }
            ?: Messages.text("preset.import.action.rename")
    }

    fun count(status: ImportStatus): Int = rows.count { it.status == status }

    fun importNow(parent: Component? = null): CompletableFuture<ImportSummary?> {
        if (busy || finished.isDone) return finished
        return runner(this, parent)
    }

    fun cancel() {
        if (busy) return
        finished.complete(null)
        changed()
    }

    internal fun changed() {
        listeners.toList().forEach { it() }
    }

    private fun recomputeRenames() {
        val taken = HashMap<String, MutableSet<String>>()
        rows.forEach { row ->
            val target = row.targetUtilityId ?: return@forEach
            val keys = taken.getOrPut(target) { HashSet(existingKeys[target].orEmpty()) }
            row.existing?.let { keys += PresetKeys.fold(it.preset.key) }
            if (row.status == ImportStatus.NEW) keys += PresetKeys.fold(row.key)
        }
        rows.forEach { row ->
            row.renameTo = null
            val target = row.targetUtilityId ?: return@forEach
            if (row.status == ImportStatus.CONFLICT && row.action == ImportAction.RENAME) {
                val keys = taken.getValue(target)
                val unique = PresetKeys.unique(row.key, keys)
                row.renameTo = unique
                keys += PresetKeys.fold(unique)
            }
        }
    }
}

class ImportPresetsController(
    private val service: PresetService,
    private val descriptorFor: (String) -> UtilityDescriptor?,
    private val recipeStore: RecipeStore?,
    private val unlock: UnlockPrompt? = null,
    private val prompts: ImportPrompts,
    private val codec: PresetBundleCodec = PresetBundleCodec(),
    private val clock: Clock = Clock.systemUTC(),
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) {

    fun run(parent: Component?): CompletableFuture<ImportSummary?> {
        val path = prompts.chooseFile(parent) ?: return CompletableFuture.completedFuture(null)
        return open(path, parent)
    }

    fun open(path: Path, parent: Component?): CompletableFuture<ImportSummary?> {
        val result = CompletableFuture<ImportSummary?>()
        service.background { read(path) }.whenCompleteAsync({ text, failure ->
            when {
                failure != null -> {
                    warn("read", failure)
                    fail(parent, Messages.text("preset.import.read.failed", fileName(path)), result)
                }
                text == null -> fail(parent, Messages.text("preset.import.tooLarge", PresetBundleCodec.MAX_BUNDLE_MIB), result)
                else -> decode(text, SecretsChoice.Ask, parent, result)
            }
        }, eventThread)
        return result
    }

    fun openText(text: String, parent: Component?): CompletableFuture<ImportSummary?> {
        val result = CompletableFuture<ImportSummary?>()
        eventThread.execute { decode(text, SecretsChoice.Ask, parent, result) }
        return result
    }

    private fun decode(text: String, choice: SecretsChoice, parent: Component?, result: CompletableFuture<ImportSummary?>) {
        service.background {
            try {
                codec.decode(text, choice)
            } finally {
                (choice as? SecretsChoice.Open)?.passphrase?.fill(BLANK)
            }
        }.whenCompleteAsync({ outcome, failure ->
            if (failure != null || outcome == null) {
                warn("decode", failure)
                fail(parent, Messages.text("preset.import.failed"), result)
            } else {
                handle(text, outcome, parent, result)
            }
        }, eventThread)
    }

    private fun handle(text: String, outcome: BundleOutcome, parent: Component?, result: CompletableFuture<ImportSummary?>) {
        when (outcome) {
            is BundleOutcome.Ready -> preview(outcome.bundle, parent, result)
            is BundleOutcome.PassphraseRequired -> ask(text, outcome.secretCount, false, parent, result)
            BundleOutcome.WrongPassphrase -> ask(text, null, true, parent, result)
            is BundleOutcome.Malformed, is BundleOutcome.WrongFormat, is BundleOutcome.UnsupportedVersion ->
                fail(parent, problemText(outcome), result)
        }
    }

    private var secretCount = 0

    private fun ask(text: String, count: Int?, wrong: Boolean, parent: Component?, result: CompletableFuture<ImportSummary?>) {
        if (count != null) secretCount = count
        when (val reply = prompts.askPassphrase(parent, secretCount, wrong)) {
            is PassphraseReply.Entered -> decode(text, SecretsChoice.Open(reply.passphrase), parent, result)
            PassphraseReply.WithoutSecrets -> decode(text, SecretsChoice.Skip, parent, result)
            PassphraseReply.Cancel -> result.complete(null)
        }
    }

    private fun preview(bundle: PresetBundle, parent: Component?, result: CompletableFuture<ImportSummary?>) {
        service.list().whenCompleteAsync({ summaries, failure ->
            if (failure != null || summaries == null) {
                warn("list", failure)
                fail(parent, Messages.text("preset.list.failed"), result)
                return@whenCompleteAsync
            }
            val preview = buildPreview(bundle, summaries)
            preview.finished.whenComplete { summary, error ->
                if (error != null) result.completeExceptionally(error) else result.complete(summary)
            }
            prompts.preview(parent, preview)
        }, eventThread)
    }

    fun buildPreview(bundle: PresetBundle, existing: List<PresetSummary>): ImportPreview {
        val byUtility = existing.groupBy { it.preset.utilityId }
            .mapValues { (_, list) -> list.associateBy { PresetKeys.fold(it.preset.key) } }
        val seen = HashMap<String, MutableSet<String>>()
        val now = clock.instant()
        val rows = bundle.presets.mapIndexed { index, entry ->
            when (entry) {
                is BundlePresetEntry.Invalid -> invalidRow(index, entry.utilityId, entry.key, located(entry.reason, entry.location))
                is BundlePresetEntry.Decoded -> decodedRow(index, entry, byUtility, seen, now)
            }
        }
        val recipes = bundle.recipes.filterIsInstance<BundleRecipeEntry.Decoded>().map { it.recipe }
        return ImportPreview(
            rows = rows,
            recipes = if (recipeStore == null) emptyList() else recipes,
            invalidRecipes = bundle.recipes.count { it is BundleRecipeEntry.Invalid },
            secretsSkipped = bundle.secretsSkipped,
            existingKeys = byUtility.mapValues { (_, keys) -> keys.keys },
            runner = ::runImport
        )
    }

    private fun decodedRow(
        index: Int,
        entry: BundlePresetEntry.Decoded,
        byUtility: Map<String, Map<String, PresetSummary>>,
        seen: MutableMap<String, MutableSet<String>>,
        now: Instant
    ): ImportRow {
        val source = entry.preset
        val check = PresetKeys.check(source.key)
        if (check is PresetKeys.Check.Invalid) {
            return invalidRow(index, source.utilityId, source.key, located(keyRule(check.problem), entry.location))
        }
        val valid = check as PresetKeys.Check.Valid
        val descriptor = resolve(source.utilityId)
        if (descriptor == null) {
            return ImportRow(
                index, source.utilityId, null, source.utilityId, valid.key, ImportStatus.UNKNOWN_UTILITY,
                Messages.text("preset.import.reason.unknown", source.utilityId), emptyList(), source.excludedSecretRoles,
                null, null
            )
        }
        val target = descriptor.id
        if (!seen.getOrPut(target) { HashSet() }.add(valid.folded)) {
            return invalidRow(index, source.utilityId, valid.key, located(Messages.text("preset.import.reason.duplicate"), entry.location))
        }
        val prepared = prepare(source, valid.key, descriptor, now)
        val existing = byUtility[target]?.get(valid.folded)
        return ImportRow(
            index = index,
            utilityId = source.utilityId,
            targetUtilityId = target,
            utilityName = descriptor.displayName,
            key = valid.key,
            status = if (existing == null) ImportStatus.NEW else ImportStatus.CONFLICT,
            reason = null,
            skipped = prepared.second,
            excludedSecretRoles = source.excludedSecretRoles,
            prepared = prepared.first,
            existing = existing
        )
    }

    private fun prepare(
        source: BundlePreset,
        key: String,
        descriptor: UtilityDescriptor,
        now: Instant
    ): Pair<Preset, List<SkippedOption>> {
        val screened = service.screen(descriptor, source.options, source.secrets, source.secondaryText)
        val skipped = ArrayList(screened.skipped)
        val secondary = if (source.secondaryText == null && SecretOptions.SECONDARY_ROLE in source.secrets) {
            null
        } else {
            screened.secondaryText
        }
        val charset = if (supported(source.charset)) {
            source.charset
        } else {
            skipped += SkippedOption(CHARSET_KEY, Messages.text("preset.import.charset"), SkipReason.INVALID_VALUE, source.charset)
            PresetBundleCodec.DEFAULT_CHARSET
        }
        val preset = Preset(
            id = UUID.randomUUID(),
            utilityId = descriptor.id,
            key = key,
            description = source.description?.trim()?.ifEmpty { null },
            options = screened.options,
            secrets = screened.secrets,
            inputText = source.inputText,
            secondaryText = secondary,
            charset = charset,
            autoRun = source.autoRun,
            createdAt = now,
            modifiedAt = now,
            lastUsedAt = null
        )
        return preset to skipped
    }

    private fun runImport(preview: ImportPreview, parent: Component?): CompletableFuture<ImportSummary?> {
        val planned = preview.rows.filter { it.prepared != null && it.action != ImportAction.SKIP }
        val needsUnlock = planned.any { it.prepared?.secrets?.isNotEmpty() == true } &&
            unlock != null && unlock.control.state == ProtectionState.LOCKED
        preview.busy = true
        preview.message = Messages.text("preset.import.working")
        preview.changed()
        val ready = if (needsUnlock && unlock != null) unlock.request(parent) else CompletableFuture.completedFuture(true)
        ready.thenCompose { unlocked ->
            val presets = planned.map { finalPreset(it, keepSecrets = unlocked) }
            val stripped = if (unlocked) 0 else planned.sumOf { it.prepared?.secrets?.size ?: 0 }
            service.saveAll(presets).thenCompose { outcome -> afterSave(preview, planned, outcome, stripped) }
        }.whenCompleteAsync({ attempt, failure ->
            preview.busy = false
            when {
                failure != null || attempt == null -> {
                    warn("save", failure)
                    preview.message = Messages.text("preset.import.failed")
                }
                attempt.summary == null -> preview.message = attempt.problem
                else -> {
                    val summary = attempt.summary
                    preview.message = null
                    AppLogger.info(
                        "component=presets stage=import created=${summary.created} overwritten=${summary.overwritten} " +
                            "renamed=${summary.renamed} skipped=${summary.skipped} invalid=${summary.invalid}"
                    )
                    preview.finished.complete(summary)
                }
            }
            preview.changed()
        }, eventThread)
        return preview.finished
    }

    private fun afterSave(
        preview: ImportPreview,
        planned: List<ImportRow>,
        outcome: PresetBatchOutcome,
        stripped: Int
    ): CompletableFuture<ImportAttempt> = when (outcome) {
        is PresetBatchRejected ->
            CompletableFuture.completedFuture(ImportAttempt(null, rejection(planned.getOrNull(outcome.index), outcome)))
        is PresetBatchSaved -> importRecipes(preview).thenApply { recipes ->
            ImportAttempt(summarize(preview, planned, stripped, recipes), null)
        }
    }

    private fun importRecipes(preview: ImportPreview): CompletableFuture<RecipeOutcome> {
        val store = recipeStore
        if (store == null || preview.recipes.isEmpty()) return CompletableFuture.completedFuture(RecipeOutcome(null, false))
        return service.background { RecipeOutcome(store.importAll(preview.recipes), false) }
            .exceptionally { failure ->
                warn("recipes", failure)
                RecipeOutcome(null, true)
            }
            .thenApply { outcome -> if (outcome.imported == null) RecipeOutcome(null, true) else outcome }
    }

    private fun summarize(
        preview: ImportPreview,
        planned: List<ImportRow>,
        stripped: Int,
        recipes: RecipeOutcome
    ): ImportSummary {
        val rows = preview.rows
        return ImportSummary(
            created = rows.count { it.action == ImportAction.CREATE && it.prepared != null },
            overwritten = rows.count { it.action == ImportAction.OVERWRITE },
            renamed = rows.count { it.action == ImportAction.RENAME },
            skipped = rows.count { it.status == ImportStatus.UNKNOWN_UTILITY || (it.status == ImportStatus.CONFLICT && it.action == ImportAction.SKIP) },
            invalid = rows.count { it.status == ImportStatus.INVALID },
            secretsNotImported = planned.sumOf { it.excludedSecretRoles.size } + stripped,
            defaults = planned.filter { it.skipped.isNotEmpty() }.map { row ->
                ImportedDefaults(Messages.text("preset.manage.label", row.utilityName, finalKey(row)), row.skipped.map { it.label })
            },
            recipes = recipes.imported,
            invalidRecipes = preview.invalidRecipes,
            recipesFailed = recipes.failed
        )
    }

    private fun finalPreset(row: ImportRow, keepSecrets: Boolean): Preset {
        val prepared = checkNotNull(row.prepared)
        val base = if (keepSecrets) prepared else prepared.copy(secrets = emptyMap())
        val existing = row.existing?.preset
        return when (row.action) {
            ImportAction.OVERWRITE -> base.copy(
                id = checkNotNull(existing).id,
                key = existing.key,
                createdAt = existing.createdAt,
                lastUsedAt = existing.lastUsedAt
            )
            ImportAction.RENAME -> base.copy(key = checkNotNull(row.renameTo))
            else -> base
        }
    }

    private fun finalKey(row: ImportRow): String = when (row.action) {
        ImportAction.RENAME -> row.renameTo ?: row.key
        ImportAction.OVERWRITE -> row.existing?.preset?.key ?: row.key
        else -> row.key
    }

    private fun rejection(row: ImportRow?, outcome: PresetBatchRejected): String = when (outcome.outcome) {
        is PresetKeyTaken -> Messages.text("preset.import.changed", row?.label ?: outcome.outcome.key)
        PresetSecretsLocked -> Messages.text("preset.import.locked")
        is InvalidPresetKey -> Messages.text("preset.import.changed", row?.label.orEmpty())
        else -> Messages.text("preset.import.failed")
    }

    private fun invalidRow(index: Int, utilityId: String?, key: String?, reason: String): ImportRow {
        val target = utilityId?.let(::resolve)
        return ImportRow(
            index, utilityId, null, target?.displayName ?: utilityId.orEmpty(), key.orEmpty(), ImportStatus.INVALID,
            reason, emptyList(), emptySet(), null, null
        )
    }

    private fun resolve(utilityId: String): UtilityDescriptor? =
        descriptorFor(utilityId) ?: service.utilityIdFor(utilityId).takeIf { it != utilityId }?.let(descriptorFor)

    private fun located(reason: String, location: BundleLocation?): String =
        if (location == null) reason else Messages.text("preset.import.reason.located", reason, location.line, location.column)

    private fun keyRule(problem: PresetKeyProblem): String = when (problem) {
        PresetKeyProblem.BLANK -> Messages.text("preset.save.invalid.blank", PresetKeys.MAX_LENGTH)
        PresetKeyProblem.TOO_LONG -> Messages.text("preset.save.invalid.long", PresetKeys.MAX_LENGTH)
    }

    private fun problemText(outcome: BundleOutcome): String = when (outcome) {
        is BundleOutcome.Malformed -> if (outcome.line != null) {
            Messages.text("preset.import.malformed.located", outcome.reason, outcome.line, outcome.column ?: 1)
        } else {
            Messages.text("preset.import.malformed", outcome.reason)
        }
        is BundleOutcome.WrongFormat -> if (outcome.found == null) {
            Messages.text("preset.import.wrongFormat.none", PresetBundleCodec.FORMAT_NAME)
        } else {
            Messages.text("preset.import.wrongFormat", outcome.found, PresetBundleCodec.FORMAT_NAME)
        }
        is BundleOutcome.UnsupportedVersion -> Messages.text("preset.import.version", outcome.found, outcome.supported)
        else -> Messages.text("preset.import.failed")
    }

    private fun fail(parent: Component?, message: String, result: CompletableFuture<ImportSummary?>) {
        prompts.showError(parent, message)
        result.complete(null)
    }

    private fun read(path: Path): String? {
        if (Files.size(path) > MAX_FILE_BYTES) return null
        val bytes = Files.readAllBytes(path)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
                .removePrefix(BOM)
        } catch (failure: CharacterCodingException) {
            throw IOException("The file is not UTF-8 text", failure)
        }
    }

    private fun supported(charset: String): Boolean =
        try {
            Charset.isSupported(charset)
        } catch (failure: IllegalCharsetNameException) {
            false
        }

    private fun fileName(path: Path): String = path.fileName?.toString() ?: path.toString()

    private fun warn(stage: String, failure: Throwable?) {
        val root = if (failure is CompletionException) failure.cause ?: failure else failure
        AppLogger.warn("component=presets stage=import-$stage error=${root?.javaClass?.name}")
    }

    private class RecipeOutcome(val imported: RecipeImport?, val failed: Boolean)

    private class ImportAttempt(val summary: ImportSummary?, val problem: String?)

    private companion object {
        const val BLANK = '\u0000'
        const val BOM = "\uFEFF"
        const val CHARSET_KEY = "charset"
        const val MAX_FILE_BYTES = PresetBundleCodec.MAX_BUNDLE_CHARS.toLong() * 4
    }
}
