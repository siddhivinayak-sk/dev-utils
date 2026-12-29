package com.sk.devutils.ui.preset

import com.sk.cryptoutils.app.AppLogger
import com.sk.devutils.app.ApplyReport
import com.sk.devutils.app.PresetChange
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.InvalidPresetKey
import com.sk.devutils.persist.Preset
import com.sk.devutils.persist.PresetKeyProblem
import com.sk.devutils.persist.PresetKeyTaken
import com.sk.devutils.persist.PresetKeys
import com.sk.devutils.persist.PresetLoad
import com.sk.devutils.persist.PresetSaveOutcome
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetSecretsLocked
import com.sk.devutils.persist.PresetSummary
import com.sk.devutils.ui.shell.TabTitles
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SecretOptions
import java.awt.Component
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import javax.swing.AbstractAction
import javax.swing.AbstractListModel
import javax.swing.Action
import javax.swing.ComboBoxModel
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import javax.swing.plaf.basic.BasicComboBoxEditor

data class PresetItem(val id: UUID, val key: String, val description: String?, val holdsSecrets: Boolean) {
    override fun toString(): String = key

    companion object {
        fun of(summary: PresetSummary): PresetItem =
            PresetItem(summary.preset.id, summary.preset.key, summary.preset.description, summary.holdsSecrets)
    }
}

class PresetBar(
    private val view: UtilityTabView,
    private val support: PresetSupport,
    private val eventThread: Executor = Executor { SwingUtilities.invokeLater(it) }
) : JPanel(FlowLayout(FlowLayout.LEADING, GAP, 0)), AutoCloseable {

    private val service = support.service
    private val tab = view.tab
    private val descriptor = tab.utility.descriptor
    private val model = PresetSelectorModel()
    private val selectorEditor = SelectorEditor()
    private var applied: Preset? = null
    private var unknownRoles: Set<String> = emptySet()
    private var applying = false
    private var programmatic = false
    private var recomputeScheduled = false
    private var refreshingPopup = false
    private var generation = 0L
    private var closed = false
    private val stateListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val contentSubscription: AutoCloseable
    private val changeSubscription: AutoCloseable

    val selector = JComboBox<PresetItem>(model)

    val saveAction: Action = barAction("preset.bar.save", "preset.bar.save.tooltip") { save() }
    val saveAsAction: Action = barAction("preset.bar.saveAs", "preset.bar.saveAs.tooltip") { saveAs() }
    val revertAction: Action = barAction("preset.bar.revert", "preset.bar.revert.tooltip") { revert() }

    var modified: Boolean = false
        private set

    val appliedPreset: Preset? get() = applied

    val presets: List<PresetItem> get() = model.items

    val shownPresets: List<PresetItem> get() = model.shown

    val editorField: JTextField get() = selectorEditor.field

    val displayedText: String get() = selectorEditor.field.text

    init {
        isOpaque = false
        getAccessibleContext().accessibleName = Messages.text("preset.bar.accessible")
        val label = JLabel(Messages.text("preset.bar.label"))
        label.labelFor = selector
        selector.editor = selectorEditor
        selector.isEditable = true
        selector.renderer = ItemRenderer()
        selector.prototypeDisplayValue = PresetItem(UUID(0, 0), PROTOTYPE, null, false)
        selector.accessibleContext.accessibleName = Messages.text("preset.bar.selector.accessible")
        editorField.accessibleContext.accessibleName = Messages.text("preset.bar.selector.accessible")
        selector.addActionListener { selectionChosen() }
        selector.addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: PopupMenuEvent) = Unit

            override fun popupMenuWillBecomeInvisible(event: PopupMenuEvent) {
                if (!refreshingPopup) SwingUtilities.invokeLater { if (!closed) quietly { model.clearFilter() } }
            }

            override fun popupMenuCanceled(event: PopupMenuEvent) = Unit
        })
        editorField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = typed()

            override fun removeUpdate(event: DocumentEvent) = typed()

            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        add(label)
        add(selector)
        add(ActionButtons.configure(JButton(saveAction), ActionIcons.SAVE))
        add(ActionButtons.configure(JButton(saveAsAction), ActionIcons.PRESET_SAVE))
        add(ActionButtons.configure(JButton(revertAction), ActionIcons.RESET))
        contentSubscription = view.addContentListener { contentChanged() }
        changeSubscription = service.addChangeListener(::presetChanged)
        updateDisplay()
        tab.presetId?.let(::loadApplied)
        refresh()
    }

    fun refresh(): CompletableFuture<List<PresetItem>> {
        val pending = service.list(descriptor.id)
        return pending.handleAsync({ summaries, failure ->
            if (failure != null) {
                AppLogger.warn("utility=${descriptor.id} component=presets stage=list error=${rootOf(failure).javaClass.name}")
                return@handleAsync model.items
            }
            if (!closed) showItems(summaries.map(PresetItem::of))
            model.items
        }, eventThread)
    }

    fun choose(id: UUID): CompletableFuture<ApplyReport?> {
        val requested = ++generation
        val loaded = service.load(id).thenComposeAsync({ load -> unlockedLoad(id, load, requested) }, eventThread)
        return loaded.handleAsync({ load, failure ->
            when {
                closed || requested != generation -> null
                failure != null -> {
                    AppLogger.warn("utility=${descriptor.id} component=presets stage=load error=${rootOf(failure).javaClass.name}")
                    support.prompts.inform(this, Messages.text("preset.load.failed"))
                    syncEditor()
                    null
                }
                load == null -> {
                    support.prompts.inform(this, Messages.text("preset.load.missing"))
                    if (tab.presetId == id) forget()
                    refresh()
                    null
                }
                else -> applyLoaded(load)
            }
        }, eventThread)
    }

    fun save(): CompletableFuture<SavePresetResult?> {
        val preset = applied
        if (preset == null) {
            saveAs()
            return CompletableFuture.completedFuture(null)
        }
        if (unknownRoles.isEmpty()) return update(preset, emptySet())
        val security = support.security
        if (security == null) {
            support.prompts.inform(this, Messages.text("preset.update.locked"))
            return CompletableFuture.completedFuture(null)
        }
        val missing = unknownRoles
        return security.unlock.request(this).thenComposeAsync({ unlocked ->
            if (!unlocked || closed || applied?.id != preset.id) {
                CompletableFuture.completedFuture<SavePresetResult?>(null)
            } else {
                update(preset, missing)
            }
        }, eventThread)
    }

    private fun update(preset: Preset, missing: Set<String>): CompletableFuture<SavePresetResult?> {
        if (!support.prompts.confirmUpdate(this, preset.key)) return CompletableFuture.completedFuture(null)
        val includeInput = preset.inputText != null || preset.secondaryText != null ||
            (preset.secrets.keys + missing).any { it in INPUT_ROLES }
        val capture = service.capture(view.presetTarget)
        val autoRun = tab.autoRun
        val saving = if (missing.isEmpty()) {
            persist(service.updatedPreset(preset, capture, includeInput, autoRun))
        } else {
            service.load(preset.id).thenCompose { load ->
                when (val secrets = load?.secrets) {
                    is PresetSecrets.Locked -> CompletableFuture.completedFuture<PresetSaveOutcome>(PresetSecretsLocked)
                    else -> {
                        val stored = (secrets as? PresetSecrets.Revealed)?.values.orEmpty().filterKeys { it in missing }
                        val merged = capture.copy(secrets = stored + capture.secrets)
                        service.save(service.updatedPreset(preset, merged, includeInput, autoRun))
                    }
                }
            }
        }
        val stillMissing = missing - capture.secrets.keys
        return saving.handleAsync({ outcome, failure ->
            val result = resultOf(outcome, failure)
            when (result) {
                is SavePresetResult.Saved -> adopt(result.preset, retitle = false, missing = stillMissing)
                is SavePresetResult.Rejected -> support.prompts.inform(this, result.message)
            }
            result
        }, eventThread)
    }

    private fun persist(preset: Preset): CompletableFuture<PresetSaveOutcome> =
        service.save(preset).thenComposeAsync({ outcome ->
            val security = support.security
            if (outcome !== PresetSecretsLocked || security == null || closed) {
                CompletableFuture.completedFuture(outcome)
            } else {
                security.unlock.request(this).thenCompose { unlocked ->
                    if (unlocked) service.save(preset) else CompletableFuture.completedFuture(outcome)
                }
            }
        }, eventThread)

    private fun unlockedLoad(id: UUID, load: PresetLoad?, requested: Long): CompletableFuture<PresetLoad?> {
        val security = support.security
        if (load == null || load.secrets !is PresetSecrets.Locked || security == null || closed || requested != generation) {
            return CompletableFuture.completedFuture(load)
        }
        return security.unlock.offer(this).thenCompose { unlocked ->
            if (unlocked && !closed && requested == generation) service.load(id) else CompletableFuture.completedFuture(load)
        }
    }

    fun saveAs() {
        support.prompts.saveAs(this, saveDefaults(), ::submitNew)
    }

    fun submitNew(input: SavePresetInput): CompletableFuture<SavePresetResult> {
        val check = PresetKeys.check(input.key)
        if (check is PresetKeys.Check.Invalid) {
            return CompletableFuture.completedFuture(SavePresetResult.Rejected(keyRule(check.problem)))
        }
        val capture = service.capture(view.presetTarget)
        val preset = service.newPreset(capture, input.key, input.description, input.includeInput, tab.autoRun)
        return persist(preset).handleAsync({ outcome, failure ->
            val result = resultOf(outcome, failure)
            if (result is SavePresetResult.Saved && !closed) adopt(result.preset, retitle = true)
            result
        }, eventThread)
    }

    fun revert(): CompletableFuture<ApplyReport?> {
        val id = applied?.id ?: tab.presetId ?: return CompletableFuture.completedFuture(null)
        return choose(id)
    }

    fun focusSelector() {
        selector.requestFocusInWindow()
        if (selector.isShowing) selector.showPopup()
    }

    fun saveDefaults(): SavePresetDefaults {
        val fields = view.presetTarget.readFields()
        val acceptsText = descriptor.inputKind != InputKind.NONE && descriptor.inputKind != InputKind.IMAGE
        val textInput = acceptsText && tab.binaryInput == null
        val small = fields.inputText.toByteArray(Charsets.UTF_8).size <= INCLUDE_INPUT_LIMIT
        val current = applied
        val security = support.security
        val unencrypted = security != null && SecretOptions.roles(descriptor).isNotEmpty() && security.unprotected
        return SavePresetDefaults(
            key = current?.let { PresetKeys.unique(it.key, model.items.map(PresetItem::key)) }.orEmpty(),
            description = current?.description.orEmpty(),
            includeInput = textInput && fields.inputText.isNotEmpty() && small,
            includeInputEnabled = acceptsText,
            note = if (unencrypted) Messages.text("preset.save.unencrypted") else null,
            securityLink = if (unencrypted) {
                SaveSecurityLink({ security.unprotected }, security.openSettings)
            } else {
                null
            }
        )
    }

    fun recompute() {
        val preset = applied
        modified = preset != null && !closed && differs(preset)
        updateDisplay()
    }

    override fun close() {
        if (closed) return
        closed = true
        generation++
        contentSubscription.close()
        changeSubscription.close()
    }

    private fun presetChanged(change: PresetChange) {
        if (closed) return
        val current = applied
        when (change) {
            is PresetChange.Deleted -> if (change.presetId == tab.presetId || change.presetId == current?.id) forget()
            is PresetChange.Renamed -> if (current?.id == change.presetId) {
                applied = current.copy(key = change.summary.preset.key, modifiedAt = change.summary.preset.modifiedAt)
                stateListeners.forEach { it() }
            }
            is PresetChange.Saved -> if (current?.id == change.presetId && current !== change.preset) {
                applied = change.preset
                recompute()
            }
        }
        val utilityId = when (change) {
            is PresetChange.Saved -> change.preset.utilityId
            is PresetChange.Renamed -> change.summary.preset.utilityId
            is PresetChange.Deleted -> null
        }
        if (utilityId == null || utilityId == descriptor.id) refresh()
    }

    private fun applyLoaded(load: PresetLoad): ApplyReport? {
        applying = true
        val report = try {
            service.apply(load, view.presetTarget)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=${descriptor.id} component=presets stage=apply error=${failure.javaClass.name}")
            support.prompts.inform(this, Messages.text("preset.load.failed"))
            null
        } finally {
            applying = false
        }
        if (report == null) {
            syncEditor()
            return null
        }
        view.setAutoRun(load.preset.autoRun)
        applied = load.preset
        unknownRoles = report.lockedRoles
        report.title?.let { support.retitle(tab, it) }
        view.showPresetNotices(report.notices)
        selectQuietly(load.preset.id)
        recompute()
        return report
    }

    private fun adopt(preset: Preset, retitle: Boolean, missing: Set<String> = emptySet()) {
        applied = preset
        unknownRoles = missing
        view.presetTarget.presetApplied(preset.id)
        view.setAutoRun(preset.autoRun)
        if (retitle && !tab.titleRenamed) {
            support.retitle(tab, TabTitles.presetTitle(descriptor.displayName, preset.key))
        }
        view.showPresetNotices(listOf(Messages.text("preset.save.saved", preset.key)))
        val item = PresetItem(preset.id, preset.key, preset.description, preset.secrets.isNotEmpty())
        showItems((model.items.filter { it.id != preset.id } + item).sortedBy { PresetKeys.fold(it.key) })
        recompute()
        refresh()
    }

    private fun loadApplied(id: UUID) {
        val requested = ++generation
        service.load(id).handleAsync({ load, failure ->
            if (closed || requested != generation) return@handleAsync null
            when {
                failure != null ->
                    AppLogger.warn("utility=${descriptor.id} component=presets stage=restore error=${rootOf(failure).javaClass.name}")
                load == null -> forget()
                else -> {
                    applied = load.preset
                    unknownRoles = load.secretRoles - load.preset.secrets.keys
                    selectQuietly(load.preset.id)
                    recompute()
                }
            }
            null
        }, eventThread)
    }

    private fun forget() {
        tab.presetId = null
        applied = null
        unknownRoles = emptySet()
        selectQuietly(null)
        recompute()
    }

    private fun showItems(items: List<PresetItem>) {
        quietly { model.setItems(items, applied?.id ?: tab.presetId) }
        updateDisplay()
    }

    private fun selectQuietly(id: UUID?) {
        quietly { model.select(id) }
    }

    private fun quietly(block: () -> Unit) {
        val previous = programmatic
        programmatic = true
        try {
            selectorEditor.frozen(block)
        } finally {
            programmatic = previous
        }
        syncEditor()
    }

    private fun differs(preset: Preset): Boolean =
        try {
            service.isModified(preset, view.presetTarget, unknownRoles)
        } catch (failure: RuntimeException) {
            AppLogger.warn("utility=${descriptor.id} component=presets stage=modified error=${failure.javaClass.name}")
            false
        }

    private fun contentChanged() {
        if (applying || closed || applied == null || recomputeScheduled) return
        recomputeScheduled = true
        SwingUtilities.invokeLater {
            recomputeScheduled = false
            if (!closed) recompute()
        }
    }

    private fun selectionChosen() {
        if (programmatic || closed) return
        val item = model.selectedItem as? PresetItem
        if (item == null || item.id == applied?.id) {
            syncEditor()
            return
        }
        choose(item.id)
    }

    private fun typed() {
        if (programmatic || selectorEditor.settingText) return
        val text = stripMarker(editorField.text)
        selectorEditor.frozen { model.filterBy(text) }
        if (selector.isShowing) refreshPopup()
    }

    private fun refreshPopup() {
        refreshingPopup = true
        try {
            if (selector.isPopupVisible) selector.hidePopup()
            if (model.size > 0) selector.showPopup()
        } finally {
            refreshingPopup = false
        }
    }

    private fun updateDisplay() {
        val tooltip = if (modified) Messages.text("preset.bar.modified.tooltip") else Messages.text("preset.bar.selector.tooltip")
        selector.toolTipText = tooltip
        editorField.toolTipText = tooltip
        model.modifiedId = if (modified) applied?.id else null
        revertAction.isEnabled = !closed && (applied != null || tab.presetId != null)
        syncEditor()
        selector.repaint()
        stateListeners.forEach { it() }
    }

    fun addStateListener(listener: () -> Unit) {
        stateListeners.add(listener)
    }

    private fun syncEditor() {
        val previous = programmatic
        programmatic = true
        try {
            selectorEditor.setItem(model.selectedItem)
        } finally {
            programmatic = previous
        }
    }

    private fun display(item: PresetItem): String =
        if (item.id == model.modifiedId) Messages.text(MARKER_KEY, item.key) else item.key

    private fun stripMarker(text: String): String {
        val prefix = Messages.text(MARKER_KEY, "")
        return if (prefix.isNotEmpty() && text.startsWith(prefix)) text.substring(prefix.length) else text
    }

    private fun resultOf(outcome: PresetSaveOutcome?, failure: Throwable?): SavePresetResult =
        when {
            failure != null -> {
                AppLogger.warn("utility=${descriptor.id} component=presets stage=save error=${rootOf(failure).javaClass.name}")
                SavePresetResult.Rejected(Messages.text("preset.save.failed"))
            }
            outcome is PresetSaved -> SavePresetResult.Saved(outcome.preset)
            outcome is PresetKeyTaken -> SavePresetResult.Rejected(Messages.text("preset.save.taken", outcome.key))
            outcome is InvalidPresetKey -> SavePresetResult.Rejected(keyRule(outcome.problem))
            outcome === PresetSecretsLocked -> SavePresetResult.Rejected(Messages.text("preset.save.locked"))
            else -> SavePresetResult.Rejected(Messages.text("preset.save.failed"))
        }

    private fun keyRule(problem: PresetKeyProblem): String = when (problem) {
        PresetKeyProblem.BLANK -> Messages.text("preset.save.invalid.blank", PresetKeys.MAX_LENGTH)
        PresetKeyProblem.TOO_LONG -> Messages.text("preset.save.invalid.long", PresetKeys.MAX_LENGTH)
    }

    private fun rootOf(failure: Throwable): Throwable =
        if (failure is CompletionException) failure.cause ?: failure else failure

    private fun barAction(labelKey: String, tooltipKey: String, block: () -> Unit): Action =
        object : AbstractAction(Messages.text(labelKey)) {
            init {
                putValue(SHORT_DESCRIPTION, Messages.text(tooltipKey))
            }

            override fun actionPerformed(event: ActionEvent?) {
                if (!closed) block()
            }
        }

    private inner class SelectorEditor : BasicComboBoxEditor() {
        private var frozenDepth = 0

        var settingText = false
            private set

        val field: JTextField get() = editor

        override fun setItem(anObject: Any?) {
            if (frozenDepth > 0) return
            val shown = when (anObject) {
                is PresetItem -> display(anObject)
                null -> ""
                else -> return
            }
            if (editor.text == shown) return
            settingText = true
            try {
                editor.text = shown
            } finally {
                settingText = false
            }
        }

        override fun getItem(): Any = editor.text

        fun frozen(block: () -> Unit) {
            frozenDepth++
            try {
                block()
            } finally {
                frozenDepth--
            }
        }
    }

    private inner class ItemRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val component = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
            val item = value as? PresetItem ?: return component
            text = display(item)
            toolTipText = item.description?.takeIf { it.isNotBlank() }?.let {
                Messages.text("preset.bar.description.tooltip", escapeHtml(it))
            }
            return component
        }
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        const val INCLUDE_INPUT_LIMIT: Int = 1024 * 1024
        private const val GAP = 4
        private const val PROTOTYPE = "Production preset name"
        private const val MARKER_KEY = "preset.bar.modified.marker"
        private val INPUT_ROLES = setOf(SecretOptions.INPUT_ROLE, SecretOptions.SECONDARY_ROLE)
    }
}

internal class PresetSelectorModel : AbstractListModel<PresetItem>(), ComboBoxModel<PresetItem> {
    private var selected: PresetItem? = null

    var items: List<PresetItem> = emptyList()
        private set

    var shown: List<PresetItem> = emptyList()
        private set

    var filter: String = ""
        private set

    var modifiedId: UUID? = null

    override fun getSize(): Int = shown.size

    override fun getElementAt(index: Int): PresetItem? = shown.getOrNull(index)

    override fun getSelectedItem(): Any? = selected

    override fun setSelectedItem(item: Any?) {
        when (item) {
            null -> selected = null
            is PresetItem -> items.firstOrNull { it.id == item.id }?.let { selected = it }
            else -> resolve(item.toString())?.let { selected = it }
        }
        fireContentsChanged(this, -1, -1)
    }

    fun setItems(values: List<PresetItem>, selectedId: UUID?) {
        items = values
        shown = matches(filter)
        selected = values.firstOrNull { it.id == selectedId }
        fireContentsChanged(this, 0, maxOf(values.size - 1, 0))
    }

    fun select(id: UUID?) {
        selected = items.firstOrNull { it.id == id }
        fireContentsChanged(this, -1, -1)
    }

    fun filterBy(text: String) {
        val query = text.trim()
        if (query == filter) return
        filter = query
        shown = matches(query)
        fireContentsChanged(this, 0, maxOf(items.size - 1, 0))
    }

    fun clearFilter() {
        if (filter.isEmpty()) return
        filter = ""
        shown = items
        fireContentsChanged(this, 0, maxOf(items.size - 1, 0))
    }

    fun matches(query: String): List<PresetItem> {
        val needle = query.trim()
        if (needle.isEmpty()) return items
        return items.filter { item ->
            item.key.contains(needle, ignoreCase = true) || item.description.orEmpty().contains(needle, ignoreCase = true)
        }
    }

    private fun resolve(text: String): PresetItem? {
        val query = text.trim()
        if (query.isEmpty()) return null
        val folded = PresetKeys.fold(query)
        items.firstOrNull { PresetKeys.fold(it.key) == folded }?.let { return it }
        return matches(query).singleOrNull()
    }
}
