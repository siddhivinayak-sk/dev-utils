package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.PresetService
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetBundleCodec
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetLoad
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.persist.Recipe
import com.sk.devutils.persist.SecretsExport
import java.awt.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Clock
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import javax.swing.SwingUtilities

data class ExportRow(val summary: PresetSummary, val utilityName: String) {
    val preset: Preset get() = summary.preset
    val id: UUID get() = summary.preset.id
    val key: String get() = summary.preset.key
    val holdsSecrets: Boolean get() = summary.holdsSecrets
}

sealed interface ExportResult {
    data class Exported(
        val path: Path,
        val presets: Int,
        val recipes: Int,
        val secrets: Int,
        val excludedSecrets: Int,
        val secretsLocked: Boolean
    ) : ExportResult

    data class Rejected(val message: String) : ExportResult
}

class ExportPresetsController(
    private val service: PresetService,
    private val utilityName: (String) -> String,
    private val recipes: (() -> List<Recipe>)?,
    private val unlock: UnlockPrompt? = null,
    private val codec: PresetBundleCodec = PresetBundleCodec(),
    private val clock: Clock = Clock.systemDefaultZone(),
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) {

    private val listeners = ArrayList<() -> Unit>()
    private val selection = LinkedHashSet<UUID>()

    var rows: List<ExportRow> = emptyList()
        private set

    var filter: String = ""
        private set

    var includeRecipes: Boolean = false
        private set

    var includeSecrets: Boolean = false
        private set

    var busy: Boolean = false
        private set

    var message: String? = null
        private set

    val recipesAvailable: Boolean get() = recipes != null

    val shown: List<ExportRow> get() = rows.filter { matches(it, filter) }

    val selectedRows: List<ExportRow> get() = rows.filter { it.id in selection }

    val canExport: Boolean get() = !busy && selection.isNotEmpty()

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun refresh(preselected: Collection<UUID> = emptyList()): CompletableFuture<List<ExportRow>> {
        busy = true
        changed()
        val done = CompletableFuture<List<ExportRow>>()
        service.list().whenCompleteAsync({ summaries, failure ->
            busy = false
            if (failure != null || summaries == null) {
                warn("list", failure)
                message = Messages.text("preset.list.failed")
            } else {
                rows = summaries.map { ExportRow(it, utilityName(it.preset.utilityId)) }.sortedWith(ROW_ORDER)
                val wanted = preselected.toSet()
                selection.clear()
                rows.filterTo(ArrayList()) { wanted.isEmpty() || it.id in wanted }.mapTo(selection) { it.id }
            }
            changed()
            done.complete(rows)
        }, eventThread)
        return done
    }

    fun isSelected(id: UUID): Boolean = id in selection

    fun setSelected(id: UUID, selected: Boolean) {
        if (rows.none { it.id == id }) return
        val changedNow = if (selected) selection.add(id) else selection.remove(id)
        if (changedNow) changed()
    }

    fun selectShown(selected: Boolean) {
        val ids = shown.map { it.id }
        if (selected) selection.addAll(ids) else selection.removeAll(ids.toSet())
        changed()
    }

    fun filterBy(text: String) {
        val query = text.trim()
        if (query == filter) return
        filter = query
        changed()
    }

    fun setIncludeRecipes(include: Boolean) {
        val value = include && recipesAvailable
        if (value == includeRecipes) return
        includeRecipes = value
        changed()
    }

    fun setIncludeSecrets(include: Boolean) {
        if (include == includeSecrets) return
        includeSecrets = include
        changed()
    }

    fun defaultFileName(): String = PresetBundleCodec.defaultFileName(LocalDate.now(clock))

    fun passphraseProblem(passphrase: CharArray, confirmation: CharArray): String? = when {
        passphrase.size < PresetBundleCodec.MIN_PASSPHRASE_LENGTH ->
            Messages.text("preset.export.passphrase.short", PresetBundleCodec.MIN_PASSPHRASE_LENGTH)
        !passphrase.contentEquals(confirmation) -> Messages.text("preset.export.passphrase.mismatch")
        else -> null
    }

    fun export(
        path: Path,
        passphrase: CharArray?,
        confirmation: CharArray?,
        parent: Component? = null
    ): CompletableFuture<ExportResult> {
        val secret = if (includeSecrets) passphrase?.copyOf() ?: CharArray(0) else null
        val confirm = confirmation?.copyOf() ?: CharArray(0)
        passphrase?.fill(BLANK)
        confirmation?.fill(BLANK)
        val problem = when {
            busy -> Messages.text("preset.manage.busy")
            selection.isEmpty() -> Messages.text("preset.export.none")
            secret != null -> passphraseProblem(secret, confirm)
            else -> null
        }
        confirm.fill(BLANK)
        if (problem != null) {
            secret?.fill(BLANK)
            message = problem
            changed()
            return CompletableFuture.completedFuture(ExportResult.Rejected(problem))
        }
        val target = withExtension(path)
        val chosen = selectedRows
        val withRecipes = includeRecipes
        busy = true
        message = Messages.text("preset.export.working")
        changed()
        val ready = if (secret != null && chosen.any { it.holdsSecrets } && unlock != null) {
            unlock.request(parent).thenApply { }
        } else {
            CompletableFuture.completedFuture(Unit)
        }
        val done = CompletableFuture<ExportResult>()
        ready.thenCompose { loadAll(chosen, secret != null) }
            .thenCompose { loads -> service.background { write(target, chosen, loads, secret, withRecipes) } }
            .whenCompleteAsync({ result, failure ->
                secret?.fill(BLANK)
                busy = false
                val outcome = result ?: failed(failure)
                message = when (outcome) {
                    is ExportResult.Exported -> summaryText(outcome)
                    is ExportResult.Rejected -> outcome.message
                }
                changed()
                done.complete(outcome)
            }, eventThread)
        return done
    }

    fun summaryText(result: ExportResult.Exported): String {
        val lines = ArrayList<String>()
        lines += Messages.text("preset.export.done", result.presets, result.path.fileName?.toString() ?: result.path.toString())
        if (result.recipes > 0) lines += Messages.text("preset.export.done.recipes", result.recipes)
        if (result.secrets > 0) lines += Messages.text("preset.export.done.secrets", result.secrets)
        if (result.excludedSecrets > 0) lines += Messages.text("preset.export.done.excluded", result.excludedSecrets)
        if (result.secretsLocked) lines += Messages.text("preset.export.done.locked")
        return lines.joinToString("\n")
    }

    private fun loadAll(chosen: List<ExportRow>, reveal: Boolean): CompletableFuture<Map<UUID, PresetLoad?>> {
        if (!reveal) return CompletableFuture.completedFuture(emptyMap())
        val loads = chosen.filter { it.holdsSecrets }.associate { it.id to service.load(it.id) }
        return CompletableFuture.allOf(*loads.values.toTypedArray()).thenApply {
            loads.mapValues { (_, future) -> future.join() }
        }
    }

    private fun write(
        target: Path,
        chosen: List<ExportRow>,
        loads: Map<UUID, PresetLoad?>,
        secret: CharArray?,
        withRecipes: Boolean
    ): ExportResult {
        val locked = secret != null && loads.values.any { it?.secrets is PresetSecrets.Locked }
        val encrypted = secret != null && !locked
        val presets = chosen.mapNotNull { row ->
            val load = loads[row.id]
            when {
                encrypted && row.holdsSecrets -> load?.preset
                encrypted -> row.preset
                else -> {
                    val roles = load?.secretRoles ?: row.summary.secretRoles
                    (load?.preset ?: row.preset).copy(secrets = roles.associateWith { "" })
                }
            }
        }
        val exportedRecipes = if (withRecipes) recipes?.invoke().orEmpty() else emptyList()
        val mode = if (encrypted && secret != null) SecretsExport.Encrypted(secret) else SecretsExport.None
        val text = codec.encode(presets, exportedRecipes, mode)
        Files.writeString(
            target,
            text,
            Charsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE
        )
        val secretCount = presets.sumOf { it.secrets.size }
        AppLogger.info(
            "component=presets stage=export presets=${presets.size} recipes=${exportedRecipes.size} " +
                "encrypted=$encrypted locked=$locked"
        )
        return ExportResult.Exported(
            path = target,
            presets = presets.size,
            recipes = exportedRecipes.size,
            secrets = if (encrypted) secretCount else 0,
            excludedSecrets = if (encrypted) 0 else secretCount,
            secretsLocked = locked
        )
    }

    private fun failed(failure: Throwable?): ExportResult {
        warn("export", failure)
        return ExportResult.Rejected(Messages.text("preset.export.failed"))
    }

    private fun warn(stage: String, failure: Throwable?) {
        val root = if (failure is CompletionException) failure.cause ?: failure else failure
        AppLogger.warn("component=presets stage=export-$stage error=${root?.javaClass?.name}")
    }

    private fun matches(row: ExportRow, query: String): Boolean {
        if (query.isEmpty()) return true
        return row.utilityName.contains(query, ignoreCase = true) || row.key.contains(query, ignoreCase = true)
    }

    private fun changed() {
        listeners.toList().forEach { it() }
    }

    companion object {
        const val EXTENSION: String = ".yaml"
        private const val ALTERNATE_EXTENSION = ".yml"
        private const val BLANK = '\u0000'
        private val ROW_ORDER: Comparator<ExportRow> = compareBy(
            { it.utilityName.lowercase(Locale.ROOT) },
            { PresetKeys.fold(it.key) }
        )

        fun withExtension(path: Path): Path {
            val name = path.fileName?.toString() ?: return path
            val lower = name.lowercase(Locale.ROOT)
            if (lower.endsWith(EXTENSION) || lower.endsWith(ALTERNATE_EXTENSION)) return path
            return path.resolveSibling(name + EXTENSION)
        }
    }
}
