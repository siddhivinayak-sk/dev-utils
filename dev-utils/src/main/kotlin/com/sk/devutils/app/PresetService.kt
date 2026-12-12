package com.sk.devutils.app

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetBatchOutcome
import com.sk.devutils.persist.PresetBatchSaved
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetLoad
import com.sk.devutils.persist.PresetRenameOutcome
import com.sk.devutils.persist.PresetRenamed
import com.sk.devutils.persist.PresetSaveOutcome
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetSecretsLocked
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.ui.shell.TabTitles
import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.LegacyInputMigration
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OneShotOptions
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityOption
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

class PresetService(
    private val store: PresetStore,
    private val replacementFor: (String) -> String? = { null },
    private val displayNameFor: (String) -> String? = { null },
    private val clock: Clock = Clock.systemUTC(),
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : AutoCloseable {

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, THREAD_NAME).apply { isDaemon = true }
    }

    private val changeListeners = CopyOnWriteArrayList<(PresetChange) -> Unit>()

    fun list(utilityId: String? = null): CompletableFuture<List<PresetSummary>> = background { store.list(utilityId) }

    fun find(utilityId: String, key: String): CompletableFuture<PresetLoad?> = background { store.find(utilityId, key) }

    fun load(id: UUID): CompletableFuture<PresetLoad?> = background { store.findById(id) }

    fun save(preset: Preset): CompletableFuture<PresetSaveOutcome> =
        notifying(background { store.save(preset) }, ::savedChange)

    fun saveAll(presets: List<Preset>): CompletableFuture<PresetBatchOutcome> {
        val future = background { store.saveAll(presets) }
        future.thenAccept { outcome ->
            (outcome as? PresetBatchSaved)?.presets?.forEach { publish(PresetChange.Saved(it)) }
        }
        return future
    }

    fun rename(id: UUID, key: String): CompletableFuture<PresetRenameOutcome> =
        notifying(background { store.rename(id, key, clock.instant()) }) { outcome ->
            (outcome as? PresetRenamed)?.let { PresetChange.Renamed(it.summary, it.previousKey) }
        }

    fun delete(id: UUID): CompletableFuture<Boolean> =
        notifying(background { store.delete(id) }) { deleted -> if (deleted) PresetChange.Deleted(id) else null }

    fun duplicate(id: UUID): CompletableFuture<PresetSaveOutcome?> =
        notifying(background { duplicateNow(id) }) { outcome -> outcome?.let(::savedChange) }

    fun addChangeListener(listener: (PresetChange) -> Unit): AutoCloseable {
        changeListeners.add(listener)
        return AutoCloseable { changeListeners.remove(listener) }
    }

    fun touch(id: UUID): CompletableFuture<Boolean> = background { store.touch(id, clock.instant()) }

    fun restoredSecrets(id: UUID): PresetSecrets? {
        check(!SwingUtilities.isEventDispatchThread()) { "Restored secrets must not be loaded on the event dispatch thread" }
        return try {
            load(id).get(RESTORE_WAIT_SECONDS, TimeUnit.SECONDS)?.secrets
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (failure: Exception) {
            AppLogger.warn("component=presets stage=restore-secrets error=${rootOf(failure).javaClass.name}")
            null
        }
    }

    fun utilityIdFor(utilityId: String): String = replacementFor(utilityId) ?: utilityId

    fun open(id: UUID, target: PresetTarget): CompletableFuture<ApplyReport?> =
        load(id).thenApplyAsync({ loaded -> loaded?.let { apply(it, target) } }, eventThread)

    fun capture(target: PresetTarget): PresetCapture {
        val descriptor = target.descriptor
        val fields = target.readFields()
        val secretKeys = SecretOptions.keys(descriptor)
        val oneShotKeys = OneShotOptions.keys(descriptor)
        val resolved = OptionValidator.resolve(descriptor.options, fields.options)
        val secrets = LinkedHashMap<String, String>()
        resolved.filterTo(secrets) { (key, value) -> key in secretKeys && value.isNotEmpty() }
        var inputText = if (acceptsText(descriptor)) fields.inputText else null
        var secondaryText = if (descriptor.inputKind == InputKind.DUAL_TEXT) fields.secondaryText.orEmpty() else null
        if (descriptor.sensitiveInput) {
            if (!inputText.isNullOrEmpty()) secrets[SecretOptions.INPUT_ROLE] = inputText
            if (!secondaryText.isNullOrEmpty()) secrets[SecretOptions.SECONDARY_ROLE] = secondaryText
            inputText = null
            secondaryText = null
        }
        return PresetCapture(
            utilityId = descriptor.id,
            options = resolved.filterKeys { it !in secretKeys && it !in oneShotKeys },
            secrets = secrets,
            inputText = inputText,
            secondaryText = secondaryText,
            charset = fields.charset
        )
    }

    fun newPreset(
        capture: PresetCapture,
        key: String,
        description: String?,
        includeInput: Boolean,
        autoRun: Boolean = false
    ): Preset {
        val now = clock.instant()
        val identity = Identity(UUID.randomUUID(), key.trim(), description?.trim()?.ifEmpty { null }, now, null)
        return build(capture, includeInput, identity, autoRun, now)
    }

    fun updatedPreset(
        existing: Preset,
        capture: PresetCapture,
        includeInput: Boolean,
        autoRun: Boolean = existing.autoRun
    ): Preset {
        val identity = Identity(existing.id, existing.key, existing.description, existing.createdAt, existing.lastUsedAt)
        return build(capture, includeInput, identity, autoRun, clock.instant())
    }

    fun apply(load: PresetLoad, target: PresetTarget): ApplyReport {
        val preset = load.preset
        val descriptor = target.descriptor
        val replaced = replacedFrom(preset.utilityId, descriptor.id)
        val locked = (load.secrets as? PresetSecrets.Locked)?.roles.orEmpty()
        val plan = plan(preset, revealedSecrets(load), descriptor)
        target.applyFields(PresetApplication(plan.options, plan.inputText, plan.secondaryText, plan.charset))
        target.presetApplied(preset.id)
        val title = if (target.titleRenamed) null else TabTitles.presetTitle(descriptor.displayName, preset.key)
        touch(preset.id).whenComplete { _, failure ->
            if (failure != null) AppLogger.warn("component=presets stage=touch error=${rootOf(failure).javaClass.name}")
        }
        return ApplyReport(
            presetId = preset.id,
            utilityId = descriptor.id,
            title = title,
            skipped = plan.skipped,
            lockedRoles = locked,
            replacedUtilityId = replaced,
            notices = notices(descriptor, plan.skipped, locked, replaced)
        )
    }

    fun isModified(preset: Preset, target: PresetTarget, unknownRoles: Set<String> = emptySet()): Boolean {
        val descriptor = target.descriptor
        replacedFrom(preset.utilityId, descriptor.id)
        val plan = plan(preset, preset.secrets, descriptor)
        val current = target.readFields()
        val currentOptions = OptionValidator.resolve(descriptor.options, current.options)
        val shared = descriptor.sharedOptions.flatMap { group -> group.map { it to group } }.toMap()
        val optionsDiffer = descriptor.options.any { option ->
            val key = option.key
            if (key in unknownRoles || key == descriptor.actionOption ||
                option is UtilityOption.Toggle && option.oneShot) return@any false
            val saved = plan.options[key]
            val now = currentOptions[key]
            if (saved == now) return@any false
            val group = shared[key] ?: return@any true
            val savedInGroup = group.mapNotNull { plan.options[it]?.takeIf(String::isNotEmpty) }.toSet()
            !(now != null && now in savedInGroup && (saved.isNullOrEmpty() || saved == descriptor.options.defaultOf(key)))
        }
        if (optionsDiffer) return true
        val input = plan.inputText
        if (input != null && SecretOptions.INPUT_ROLE !in unknownRoles && input != current.inputText) return true
        val secondary = plan.secondaryText
        if (secondary != null && current.secondaryText != null && secondary != current.secondaryText) return true
        val charset = plan.charset
        return charset != null && !charset.equals(current.charset, ignoreCase = true)
    }

    private fun List<UtilityOption>.defaultOf(key: String): String? = when (val option = firstOrNull { it.key == key }) {
        is UtilityOption.Choice -> option.default
        is UtilityOption.TextField -> option.default
        else -> null
    }

    fun <T> exclusive(block: () -> T): CompletableFuture<T> = background { store.exclusive(block) }

    internal fun <T> background(block: () -> T): CompletableFuture<T> =
        try {
            CompletableFuture.supplyAsync(block, worker)
        } catch (rejected: RejectedExecutionException) {
            CompletableFuture.failedFuture(rejected)
        }

    override fun close() {
        worker.shutdown()
        try {
            if (!worker.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)) worker.shutdownNow()
        } catch (interrupted: InterruptedException) {
            worker.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    private fun duplicateNow(id: UUID): PresetSaveOutcome? {
        val load = store.findById(id) ?: return null
        if (load.secrets is PresetSecrets.Locked) return PresetSecretsLocked
        val original = load.preset
        val taken = store.list(original.utilityId).map { it.preset.key }
        val now = clock.instant()
        val copy = original.copy(
            id = UUID.randomUUID(),
            key = PresetKeys.unique(original.key, taken),
            createdAt = now,
            modifiedAt = now,
            lastUsedAt = null
        )
        return store.save(copy)
    }

    private fun savedChange(outcome: PresetSaveOutcome): PresetChange? =
        (outcome as? PresetSaved)?.let { PresetChange.Saved(it.preset) }

    private fun <T> notifying(future: CompletableFuture<T>, change: (T) -> PresetChange?): CompletableFuture<T> {
        future.thenAccept { value -> change(value)?.let(::publish) }
        return future
    }

    private fun publish(change: PresetChange) {
        if (changeListeners.isEmpty()) return
        try {
            eventThread.execute {
                changeListeners.forEach { listener ->
                    try {
                        listener(change)
                    } catch (failure: RuntimeException) {
                        AppLogger.warn("component=presets stage=change-listener error=${failure.javaClass.name}")
                    }
                }
            }
        } catch (rejected: RejectedExecutionException) {
            AppLogger.warn("component=presets stage=change-publish error=${rejected.javaClass.name}")
        }
    }

    private fun build(
        capture: PresetCapture,
        includeInput: Boolean,
        identity: Identity,
        autoRun: Boolean,
        modifiedAt: Instant
    ): Preset =
        Preset(
            id = identity.id,
            utilityId = capture.utilityId,
            key = identity.key,
            description = identity.description,
            options = capture.options,
            secrets = if (includeInput) capture.secrets else capture.secrets.filterKeys { it !in INPUT_ROLES },
            inputText = if (includeInput) capture.inputText else null,
            secondaryText = if (includeInput) capture.secondaryText else null,
            charset = capture.charset,
            autoRun = autoRun,
            createdAt = identity.createdAt,
            modifiedAt = modifiedAt,
            lastUsedAt = identity.lastUsedAt
        )

    private fun replacedFrom(presetUtilityId: String, targetUtilityId: String): String? {
        if (presetUtilityId == targetUtilityId) return null
        require(replacementFor(presetUtilityId) == targetUtilityId) {
            "A preset of $presetUtilityId cannot be applied to $targetUtilityId"
        }
        return presetUtilityId
    }

    private fun revealedSecrets(load: PresetLoad): Map<String, String> =
        when (val secrets = load.secrets) {
            is PresetSecrets.Revealed -> secrets.values
            PresetSecrets.None, is PresetSecrets.Locked -> emptyMap()
        }

    fun screen(
        descriptor: UtilityDescriptor,
        options: Map<String, String>,
        secrets: Map<String, String>,
        secondaryText: String?
    ): ScreenedValues {
        val declared = descriptor.options.associateBy { it.key }
        val secretKeys = SecretOptions.keys(descriptor)
        val fromSecrets = secrets.keys.filterTo(HashSet()) { it !in INPUT_ROLES }
        val stored = LinkedHashMap(options)
        secrets.forEach { (role, value) -> if (role in fromSecrets) stored[role] = value }
        val secondaryIn = secondaryText ?: secrets[SecretOptions.SECONDARY_ROLE]
        val migrated = LegacyInputMigration.apply(descriptor.id, stored, secondaryIn)
        val skipped = ArrayList<SkippedOption>()
        val acceptedOptions = LinkedHashMap<String, String>()
        val acceptedSecrets = LinkedHashMap<String, String>()
        for ((key, value) in migrated.options) {
            val option = declared[key]
            val secret = key in fromSecrets || key in secretKeys
            val shown = if (secret) null else value
            when {
                option == null -> skipped += SkippedOption(key, key, SkipReason.UNKNOWN_OPTION, shown)
                option is UtilityOption.Toggle && option.oneShot ->
                    skipped += SkippedOption(key, option.label, SkipReason.INVALID_VALUE, shown)
                !accepts(option, value) -> skipped += SkippedOption(key, option.label, SkipReason.INVALID_VALUE, shown)
                secret -> acceptedSecrets[key] = value
                else -> acceptedOptions[key] = value
            }
        }
        secrets.forEach { (role, value) -> if (role in INPUT_ROLES) acceptedSecrets[role] = value }
        migrated.discarded.forEach { (key, value) ->
            skipped += SkippedOption(key, key, SkipReason.LEGACY_DISCARDED, value)
        }
        return ScreenedValues(acceptedOptions, acceptedSecrets, migrated.secondaryText, skipped)
    }

    private fun plan(preset: Preset, revealed: Map<String, String>, descriptor: UtilityDescriptor): Plan {
        val options = if (preset.utilityId == descriptor.id) {
            preset.options
        } else {
            CatalogConsolidation.migrateOptions(preset.utilityId, preset.options)
        }
        val screened = screen(descriptor, options, revealed, preset.secondaryText)
        val accepted = LinkedHashMap(screened.options)
        screened.secrets.forEach { (role, value) -> if (role !in INPUT_ROLES) accepted[role] = value }
        val inputText = if (acceptsText(descriptor)) preset.inputText ?: revealed[SecretOptions.INPUT_ROLE] else null
        val secondaryText = if (descriptor.inputKind == InputKind.DUAL_TEXT) screened.secondaryText else null
        return Plan(
            options = OptionValidator.resolve(descriptor.options, accepted),
            inputText = inputText,
            secondaryText = secondaryText,
            charset = if (inputText != null) preset.charset else null,
            skipped = screened.skipped
        )
    }

    private fun accepts(option: UtilityOption, value: String): Boolean =
        option is UtilityOption.TextField || OptionValidator.check(option, value) == null

    private fun acceptsText(descriptor: UtilityDescriptor): Boolean =
        descriptor.inputKind != InputKind.NONE && descriptor.inputKind != InputKind.IMAGE

    private fun notices(
        descriptor: UtilityDescriptor,
        skipped: List<SkippedOption>,
        locked: Set<String>,
        replaced: String?
    ): List<String> {
        val notices = ArrayList<String>()
        if (replaced != null) {
            notices += Messages.text("preset.apply.replaced", displayNameFor(replaced) ?: replaced, descriptor.displayName)
        }
        val defaulted = skipped.filter { it.reason != SkipReason.LEGACY_DISCARDED }
        if (defaulted.isNotEmpty()) {
            notices += Messages.text("preset.apply.skipped", defaulted.joinToString(LIST_SEPARATOR) { it.label })
        }
        val discarded = skipped.filter { it.reason == SkipReason.LEGACY_DISCARDED }
        if (discarded.isNotEmpty()) {
            notices += Messages.text("preset.apply.discarded", discarded.joinToString(LIST_SEPARATOR) { it.label })
        }
        if (locked.isNotEmpty()) {
            val labels = descriptor.options.associate { it.key to it.label }
            notices += Messages.text("preset.apply.locked", locked.joinToString(LIST_SEPARATOR) { roleLabel(it, labels) })
        }
        return notices
    }

    private fun roleLabel(role: String, labels: Map<String, String>): String = when (role) {
        SecretOptions.INPUT_ROLE -> Messages.text("preset.role.input")
        SecretOptions.SECONDARY_ROLE -> Messages.text("preset.role.secondary")
        else -> labels[role] ?: role
    }

    private fun rootOf(failure: Throwable): Throwable =
        if (failure is CompletionException || failure is ExecutionException) failure.cause ?: failure else failure

    private class Identity(
        val id: UUID,
        val key: String,
        val description: String?,
        val createdAt: Instant,
        val lastUsedAt: Instant?
    )

    private class Plan(
        val options: Map<String, String>,
        val inputText: String?,
        val secondaryText: String?,
        val charset: String?,
        val skipped: List<SkippedOption>
    )

    companion object {
        const val THREAD_NAME: String = "dev-utils-presets"
        private const val SHUTDOWN_SECONDS = 5L
        private const val RESTORE_WAIT_SECONDS = 10L
        private const val LIST_SEPARATOR = ", "
        private val INPUT_ROLES = setOf(SecretOptions.INPUT_ROLE, SecretOptions.SECONDARY_ROLE)
    }
}
