package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.PresetService
import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.DialogSupport
import com.sk.devutils.persist.InvalidPresetKey
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetKeyProblem
import com.sk.devutils.persist.PresetKeyTaken
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetNotFound
import com.sk.devutils.persist.PresetRenameOutcome
import com.sk.devutils.persist.PresetRenamed
import com.sk.devutils.persist.PresetSaveOutcome
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecretsLocked
import com.sk.devutils.persist.PresetSummary
import java.awt.Component
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

data class PresetRow(val summary: PresetSummary, val utilityName: String) {
    val preset: Preset get() = summary.preset
    val id: UUID get() = summary.preset.id
    val key: String get() = summary.preset.key
    val description: String get() = summary.preset.description.orEmpty()
    val holdsSecrets: Boolean get() = summary.holdsSecrets
    val label: String get() = Messages.text("preset.manage.label", utilityName, key)
}

interface PresetTransfer {
    fun exportPresets(parent: Component?, presets: List<PresetSummary>)

    fun importPresets(parent: Component?): CompletableFuture<Unit>
}

interface ManagePresetsPrompts {
    fun askKey(parent: Component?, current: String, problem: String?): String?

    fun confirmDelete(parent: Component?, labels: List<String>): Boolean

    fun inform(parent: Component?, message: String)
}

object PresetTimes {
    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    fun format(instant: Instant?, zone: ZoneId = ZoneId.systemDefault()): String =
        if (instant == null) Messages.text("preset.manage.never") else FORMAT.withZone(zone).format(instant)
}

class ManagePresetsController(
    private val service: PresetService,
    private val utilityName: (String) -> String,
    private val opener: (Preset) -> Boolean,
    private val prompts: ManagePresetsPrompts = SwingManagePresetsPrompts(),
    val transfer: PresetTransfer? = null,
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : AutoCloseable {

    private val listeners = ArrayList<() -> Unit>()
    private val subscription = service.addChangeListener { refresh() }
    private var generation = 0L
    private var appliedGeneration = 0L
    private var pending = 0
    private var closed = false

    var parent: Component? = null

    var rows: List<PresetRow> = emptyList()
        private set

    var filter: String = ""
        private set

    var message: String? = null
        private set

    var focusId: UUID? = null
        private set

    val busy: Boolean get() = pending > 0

    val shown: List<PresetRow> get() = rows.filter { matches(it, filter) }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun filterBy(text: String) {
        val query = text.trim()
        if (query == filter) return
        filter = query
        changed()
    }

    fun refresh(): CompletableFuture<List<PresetRow>> {
        val requested = ++generation
        return onEvent(track(service.list())) { summaries, failure ->
            if (!closed && requested > appliedGeneration) {
                appliedGeneration = requested
                if (failure != null || summaries == null) {
                    warn("list", failure)
                    message = Messages.text("preset.list.failed")
                } else {
                    rows = summaries.map { PresetRow(it, utilityName(it.preset.utilityId)) }.sortedWith(ROW_ORDER)
                }
                changed()
            }
            CompletableFuture.completedFuture(rows)
        }
    }

    fun open(selected: List<PresetRow>): Int {
        if (selected.isEmpty()) return 0
        val unavailable = ArrayList<String>()
        var opened = 0
        selected.forEach { row ->
            val launched = try {
                opener(row.preset)
            } catch (failure: RuntimeException) {
                warn("open", failure)
                false
            }
            if (launched) opened++ else unavailable += row.label
        }
        if (unavailable.isNotEmpty()) {
            prompts.inform(parent, Messages.text("preset.manage.open.unavailable", unavailable.joinToString(LIST_SEPARATOR)))
        }
        return opened
    }

    fun rename(row: PresetRow): CompletableFuture<PresetRenameOutcome?> = renameAttempt(row, row.key, null)

    fun duplicate(row: PresetRow): CompletableFuture<PresetSaveOutcome?> =
        onEvent(track(service.duplicate(row.id))) { outcome, failure ->
            when {
                failure != null -> failed("duplicate", failure)
                outcome is PresetSaved -> {
                    focusId = outcome.preset.id
                    message = Messages.text("preset.manage.duplicated", outcome.preset.key)
                }
                outcome === PresetSecretsLocked -> prompts.inform(parent, Messages.text("preset.manage.duplicate.locked"))
                outcome == null -> prompts.inform(parent, Messages.text("preset.load.missing"))
                else -> failed("duplicate", null)
            }
            refresh().thenApply<PresetSaveOutcome?> { outcome }
        }

    fun delete(selected: List<PresetRow>): CompletableFuture<Int> {
        if (selected.isEmpty()) return CompletableFuture.completedFuture(0)
        if (!prompts.confirmDelete(parent, selected.map(PresetRow::label))) return CompletableFuture.completedFuture(0)
        val deletions = selected.map { service.delete(it.id) }
        val all = CompletableFuture.allOf(*deletions.toTypedArray())
        return onEvent(track(all)) { _, failure ->
            val count = deletions.count { !it.isCompletedExceptionally && it.getNow(false) }
            if (failure != null) failed("delete", failure)
            message = Messages.text("preset.manage.deleted", count)
            refresh().thenApply { count }
        }
    }

    fun exportSelected(selected: List<PresetRow>) {
        val target = transfer ?: return
        if (selected.isEmpty()) return
        target.exportPresets(parent, selected.map(PresetRow::summary))
    }

    fun importPresets(): CompletableFuture<List<PresetRow>> {
        val target = transfer ?: return CompletableFuture.completedFuture(rows)
        val running = try {
            target.importPresets(parent)
        } catch (failure: RuntimeException) {
            CompletableFuture.failedFuture<Unit>(failure)
        }
        return onEvent(track(running)) { _, failure ->
            if (failure != null) failed("import", failure)
            refresh()
        }
    }

    fun matches(row: PresetRow, query: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return row.utilityName.contains(needle, ignoreCase = true) ||
            row.key.contains(needle, ignoreCase = true) ||
            row.description.contains(needle, ignoreCase = true)
    }

    fun consumeFocus(): UUID? {
        val id = focusId
        focusId = null
        return id
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
        listeners.clear()
    }

    private fun renameAttempt(row: PresetRow, proposed: String, problem: String?): CompletableFuture<PresetRenameOutcome?> {
        val entered = prompts.askKey(parent, proposed, problem) ?: return CompletableFuture.completedFuture(null)
        val check = PresetKeys.check(entered)
        if (check is PresetKeys.Check.Invalid) return renameAttempt(row, entered, keyRule(check.problem))
        if ((check as PresetKeys.Check.Valid).key == row.key) return CompletableFuture.completedFuture(null)
        return onEvent(track(service.rename(row.id, check.key))) { outcome, failure ->
            when {
                failure != null -> {
                    failed("rename", failure)
                    CompletableFuture.completedFuture<PresetRenameOutcome?>(null)
                }
                outcome is PresetRenamed -> {
                    message = Messages.text("preset.manage.renamed", outcome.previousKey, outcome.summary.preset.key)
                    focusId = row.id
                    refresh().thenApply<PresetRenameOutcome?> { outcome }
                }
                outcome is InvalidPresetKey -> renameAttempt(row, entered, keyRule(outcome.problem))
                outcome is PresetKeyTaken -> renameAttempt(row, entered, Messages.text("preset.save.taken", outcome.key))
                outcome === PresetNotFound -> {
                    prompts.inform(parent, Messages.text("preset.load.missing"))
                    refresh().thenApply<PresetRenameOutcome?> { outcome }
                }
                else -> CompletableFuture.completedFuture<PresetRenameOutcome?>(outcome)
            }
        }
    }

    private fun keyRule(problem: PresetKeyProblem): String = when (problem) {
        PresetKeyProblem.BLANK -> Messages.text("preset.save.invalid.blank", PresetKeys.MAX_LENGTH)
        PresetKeyProblem.TOO_LONG -> Messages.text("preset.save.invalid.long", PresetKeys.MAX_LENGTH)
    }

    private fun failed(stage: String, failure: Throwable?) {
        warn(stage, failure)
        prompts.inform(parent, Messages.text("preset.manage.failed"))
    }

    private fun warn(stage: String, failure: Throwable?) {
        val root = if (failure is CompletionException) failure.cause ?: failure else failure
        AppLogger.warn("component=presets stage=manage-$stage error=${root?.javaClass?.name}")
    }

    private fun <T> track(future: CompletableFuture<T>): CompletableFuture<T> {
        pending++
        changed()
        val settled = CompletableFuture<T>()
        future.whenCompleteAsync({ value, failure ->
            pending--
            changed()
            if (failure != null) settled.completeExceptionally(failure) else settled.complete(value)
        }, eventThread)
        return settled
    }

    private fun <T, R> onEvent(
        future: CompletableFuture<T>,
        block: (T?, Throwable?) -> CompletableFuture<R>
    ): CompletableFuture<R> =
        future.handle { value, failure -> block(value, failure) }.thenCompose { it }

    private fun changed() {
        if (closed) return
        listeners.toList().forEach { it() }
    }

    private companion object {
        const val LIST_SEPARATOR = ", "
        val ROW_ORDER: Comparator<PresetRow> = compareBy(
            { it.utilityName.lowercase(Locale.ROOT) },
            { PresetKeys.fold(it.key) }
        )
    }
}

class SwingManagePresetsPrompts : ManagePresetsPrompts {

    override fun askKey(parent: Component?, current: String, problem: String?): String? {
        val prompt = Messages.text("preset.manage.rename.prompt")
        val message = if (problem == null) prompt else problem + "\n" + prompt
        return DialogSupport.input(
            parent,
            message,
            Messages.text("preset.manage.rename.title"),
            current,
            if (problem == null) JOptionPane.QUESTION_MESSAGE else JOptionPane.WARNING_MESSAGE
        )
    }

    override fun confirmDelete(parent: Component?, labels: List<String>): Boolean {
        val listed = labels.take(DELETE_LIST_LIMIT).joinToString("\n")
        val more = labels.size - DELETE_LIST_LIMIT
        val names = if (more > 0) listed + "\n" + Messages.text("preset.manage.delete.more", more) else listed
        return DialogSupport.confirm(
            parent,
            Messages.text("preset.manage.delete.message", labels.size) + "\n\n" + names,
            Messages.text("preset.manage.delete.title"),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.OK_OPTION
    }

    override fun inform(parent: Component?, message: String) {
        DialogSupport.message(parent, message, Messages.text("preset.manage.title"), JOptionPane.INFORMATION_MESSAGE)
    }

    private companion object {
        const val DELETE_LIST_LIMIT = 15
    }
}
