package com.sk.devutils.ui.shell

import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.SessionService
import com.sk.devutils.persist.SessionState
import com.sk.devutils.persist.SessionUpdate
import com.sk.devutils.persist.SessionWriter
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.tab.BinaryInput
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.LegacyInputMigration
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.Utility
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

fun interface PresetSecretSource {
    fun secrets(presetId: UUID): PresetSecrets?
}

class TabManager(
    private val sessionService: SessionService,
    private val autoPersist: Boolean = true,
    private val writer: SessionWriter = SessionWriter.immediate(sessionService)
) {

    private val tabs = ArrayList<UtilityTab>()
    private val listeners = CopyOnWriteArrayList<TabManagerListener>()
    private val closedTabs = ClosedTabs()
    private var nextId = 1L

    var activeIndex: Int = SessionState.NO_ACTIVE_TAB
        private set

    val size: Int get() = tabs.size

    val closedCount: Int get() = closedTabs.size

    fun closedTabs(): List<ClosedTab> = closedTabs.entries()

    fun openTabs(): List<UtilityTab> = tabs.toList()

    fun activeTab(): UtilityTab? = tabs.getOrNull(activeIndex)

    fun indexOf(tab: UtilityTab): Int = tabs.indexOfFirst { it === tab }

    fun addListener(listener: TabManagerListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: TabManagerListener) {
        listeners.remove(listener)
    }

    fun open(
        utility: Utility,
        inputText: String = "",
        charset: String? = null,
        binaryInput: BinaryInput? = null
    ): UtilityTab {
        val policy = sessionService.policy
        val tab = UtilityTab(
            id = nextId++,
            utility = utility,
            title = defaultTitle(utility),
            inputText = inputText,
            options = emptyMap(),
            charset = charset ?: policy.defaultCharset,
            lineEnding = policy.defaultLineEnding
        )
        tab.binaryInput = binaryInput
        return insert(tab, tabs.size)
    }

    fun duplicate(tab: UtilityTab): UtilityTab {
        val index = requireOpen(tab)
        val title = TabTitles.nextCopyTitle(tab.title, tabs.map { it.title })
        val copy = fromSnapshot(tab.snapshot().copy(title = title, output = null))
        return insert(copy, index + 1)
    }

    fun close(tab: UtilityTab) {
        val index = requireOpen(tab)
        val wasActive = index == activeIndex
        removeAt(index)
        when {
            tabs.isEmpty() -> setActive(SessionState.NO_ACTIVE_TAB)
            wasActive -> setActive(minOf(index, tabs.lastIndex), force = true)
            index < activeIndex -> activeIndex -= 1
        }
        changed()
    }

    fun closeOthers(tab: UtilityTab) {
        requireOpen(tab)
        closeMany(tabs.filter { it !== tab })
    }

    fun closeToTheRight(tab: UtilityTab) {
        val index = requireOpen(tab)
        closeMany(tabs.subList(index + 1, tabs.size).toList())
    }

    fun closeAll() {
        closeMany(tabs.toList())
    }

    fun reopenLast(): UtilityTab? {
        val closed = closedTabs.pop() ?: return null
        val tab = fromSnapshot(closed.snapshot)
        return insert(tab, minOf(closed.index, tabs.size))
    }

    fun rename(tab: UtilityTab, name: String) {
        setTitle(tab, name, byUser = true)
    }

    fun retitle(tab: UtilityTab, name: String) {
        setTitle(tab, name, byUser = false)
    }

    private fun setTitle(tab: UtilityTab, name: String, byUser: Boolean) {
        requireOpen(tab)
        val title = normalizeTitle(name)
        require(title != null) { "A tab name must be 1-${SessionPolicy.MAX_TITLE_LENGTH} characters" }
        if (title == tab.title) return
        tab.title = title
        if (byUser) tab.titleRenamed = true
        listeners.forEach { it.tabRenamed(tab) }
        changed()
    }

    fun move(fromIndex: Int, toIndex: Int) {
        requireIndex(fromIndex)
        requireIndex(toIndex)
        if (fromIndex == toIndex) return
        val active = activeTab()
        val tab = tabs.removeAt(fromIndex)
        tabs.add(toIndex, tab)
        activeIndex = if (active == null) SessionState.NO_ACTIVE_TAB else indexOf(active)
        listeners.forEach { it.tabMoved(tab, fromIndex, toIndex) }
        changed()
    }

    fun activate(index: Int) {
        requireIndex(index)
        if (setActive(index)) changed()
    }

    fun activate(tab: UtilityTab) {
        activate(requireOpen(tab))
    }

    fun next() {
        if (tabs.isEmpty()) return
        activate(Math.floorMod(activeIndex + 1, tabs.size))
    }

    fun previous() {
        if (tabs.isEmpty()) return
        activate(Math.floorMod(activeIndex - 1, tabs.size))
    }

    fun restore(registry: UtilityRegistry, presetSecrets: PresetSecretSource? = null): TabRestore {
        val loaded = sessionService.load()
        val state = loaded.state
        val restored = ArrayList<UtilityTab>()
        val skipped = ArrayList<String>()
        val replaced = ArrayList<ReplacedUtility>()
        var keptBeforeActive = 0
        state.tabs.forEachIndexed { index, persisted ->
            val hidden = registry.find(persisted.utilityId)
            val replacementId = registry.replacementFor(persisted.utilityId)
            val utility = replacementId?.let(registry::find) ?: hidden
            if (utility == null) {
                skipped.add(persisted.utilityId)
            } else {
                val source = if (utility.descriptor.id == persisted.utilityId) {
                    persisted
                } else {
                    replaced.add(
                        ReplacedUtility(
                            persisted.utilityId,
                            hidden?.descriptor?.displayName ?: persisted.utilityId,
                            utility.descriptor.id,
                            utility.descriptor.displayName
                        )
                    )
                    replacedTab(persisted, hidden, utility)
                }
                restored.add(fromPersisted(source, utility, presetSecrets))
                if (index < state.activeTabIndex) keptBeforeActive += 1
            }
        }
        tabs.clear()
        tabs.addAll(restored)
        closedTabs.clear()
        activeIndex = if (tabs.isEmpty()) SessionState.NO_ACTIVE_TAB else minOf(keptBeforeActive, tabs.lastIndex)
        val snapshot = openTabs()
        listeners.forEach { it.tabsReplaced(snapshot, activeIndex) }
        listeners.forEach { it.activeTabChanged(activeTab(), activeIndex) }
        return TabRestore(loaded.outcome, snapshot, activeIndex, skipped, replaced)
    }

    private fun replacedTab(persisted: PersistedTab, hidden: Utility?, replacement: Utility): PersistedTab {
        val title = if (hidden == null || TabTitles.isAutomatic(persisted.title, hidden)) {
            defaultTitle(replacement)
        } else {
            persisted.title
        }
        val replacementId = replacement.descriptor.id
        val kept = replacement.descriptor.options.mapTo(HashSet()) { it.key }
        kept += SecretOptions.MARKER_KEY
        LegacyInputMigration.legacyKeys[replacementId]?.let(kept::add)
        val options = CatalogConsolidation.migrateOptions(persisted.utilityId, persisted.options)
        return persisted.copy(utilityId = replacementId, title = title, options = options.filterKeys { it in kept })
    }

    fun toPersisted(): List<PersistedTab> = tabs.map { it.toPersisted() }

    fun persist(): Boolean {
        writer.flush()
        return sessionService.update(tabUpdate())
    }

    fun flushPendingWrites() {
        writer.flush()
    }

    private fun tabUpdate(): SessionUpdate {
        val persisted = toPersisted()
        val active = activeIndex
        return { state -> state.copy(tabs = persisted, activeTabIndex = active) }
    }

    private fun fromPersisted(persisted: PersistedTab, utility: Utility, presetSecrets: PresetSecretSource?): UtilityTab {
        val content = persisted.inputContent
        val text = if (content is TabContent.Stored) content.text else ""
        val truncatedBytes = (content as? TabContent.Truncated)?.originalBytes
        val options = persisted.options - SecretOptions.MARKER_KEY
        val migrated = LegacyInputMigration.apply(utility.descriptor.id, options, persisted.secondaryText)
        val tab = UtilityTab(
            id = nextId++,
            utility = utility,
            title = normalizeTitle(persisted.title) ?: defaultTitle(utility),
            inputText = text,
            options = migrated.options,
            charset = persisted.charset,
            lineEnding = persisted.lineEnding,
            restoredTruncatedBytes = truncatedBytes
        )
        tab.secondaryText = migrated.secondaryText
        tab.presetId = persisted.presetId
        tab.autoRun = persisted.autoRun ?: utility.descriptor.autoRunDefault
        tab.titleRenamed = !TabTitles.isAutomatic(tab.title, utility)
        restoreSecrets(tab, SecretOptions.droppedRoles(persisted.options), presetSecrets)
        return tab
    }

    private fun restoreSecrets(tab: UtilityTab, dropped: List<String>, presetSecrets: PresetSecretSource?) {
        val roles = SecretOptions.roles(tab.utility.descriptor)
        val pending = dropped.filter { it in roles }
        tab.pendingSecrets = pending
        val presetId = tab.presetId
        if (pending.isEmpty() || presetId == null || presetSecrets == null) return
        val revealed = when (val secrets = presetSecrets.secrets(presetId)) {
            is PresetSecrets.Revealed -> secrets.values
            PresetSecrets.None, is PresetSecrets.Locked, null -> return
        }
        val options = LinkedHashMap(tab.options)
        val filled = HashSet<String>()
        pending.forEach { role ->
            val value = revealed[role]?.takeIf { it.isNotEmpty() } ?: return@forEach
            when (role) {
                SecretOptions.INPUT_ROLE -> if (tab.inputText.isEmpty()) tab.inputText = value
                SecretOptions.SECONDARY_ROLE -> if (tab.secondaryText.isNullOrEmpty()) tab.secondaryText = value
                else -> options[role] = value
            }
            filled += role
        }
        tab.options = options
        tab.pendingSecrets = pending.filter { it !in filled }
    }

    private fun fromSnapshot(snapshot: TabSnapshot): UtilityTab {
        val tab = UtilityTab(
            id = nextId++,
            utility = snapshot.utility,
            title = normalizeTitle(snapshot.title) ?: defaultTitle(snapshot.utility),
            inputText = snapshot.inputText,
            options = snapshot.options,
            charset = snapshot.charset,
            lineEnding = snapshot.lineEnding
        )
        tab.output = snapshot.output
        tab.secondaryText = snapshot.secondaryText
        tab.pendingSecrets = snapshot.pendingSecrets
        tab.presetId = snapshot.presetId
        tab.titleRenamed = snapshot.titleRenamed
        tab.autoRun = snapshot.autoRun
        return tab
    }

    private fun insert(tab: UtilityTab, index: Int): UtilityTab {
        tabs.add(index, tab)
        if (activeIndex != SessionState.NO_ACTIVE_TAB && index <= activeIndex) activeIndex += 1
        listeners.forEach { it.tabOpened(tab, index) }
        setActive(index)
        changed()
        return tab
    }

    private fun removeAt(index: Int) {
        val tab = tabs.removeAt(index)
        closedTabs.push(ClosedTab(tab.snapshot(), index))
        listeners.forEach { it.tabClosed(tab, index) }
    }

    private fun closeMany(targets: List<UtilityTab>) {
        if (targets.isEmpty()) return
        val indices = targets.map(::requireOpen).distinct().sortedDescending()
        val survivors = tabs.filterIndexed { index, _ -> index !in indices }
        val active = activeTab()
        if (active != null && survivors.none { it === active }) {
            val replacement = survivors.firstOrNull { indexOf(it) > activeIndex } ?: survivors.lastOrNull()
            if (replacement != null) setActive(indexOf(replacement))
        }
        indices.forEach { index ->
            removeAt(index)
            if (index < activeIndex) activeIndex -= 1
        }
        if (tabs.isEmpty()) setActive(SessionState.NO_ACTIVE_TAB, force = true)
        changed()
    }

    private fun setActive(index: Int, force: Boolean = false): Boolean {
        if (index == activeIndex && !force) return false
        activeIndex = index
        listeners.forEach { it.activeTabChanged(activeTab(), index) }
        return true
    }

    private fun changed() {
        if (autoPersist) writer.submit(::tabUpdate)
    }

    private fun requireOpen(tab: UtilityTab): Int {
        val index = indexOf(tab)
        require(index >= 0) { "Tab ${tab.id} is not open" }
        return index
    }

    private fun requireIndex(index: Int) {
        if (index !in tabs.indices) throw IndexOutOfBoundsException("Tab index $index is outside 0 until ${tabs.size}")
    }

    companion object {

        fun normalizeTitle(name: String): String? {
            val trimmed = name.trim()
            val length = trimmed.codePointCount(0, trimmed.length)
            return if (length in 1..SessionPolicy.MAX_TITLE_LENGTH) trimmed else null
        }

        fun defaultTitle(utility: Utility): String {
            val name = utility.descriptor.displayName.trim().ifEmpty { utility.descriptor.id.trim() }
            val length = name.codePointCount(0, name.length)
            if (length <= SessionPolicy.MAX_TITLE_LENGTH) return name.ifEmpty { SessionPolicy.DEFAULT_EMPTY_TAB_TITLE }
            val end = name.offsetByCodePoints(0, SessionPolicy.MAX_TITLE_LENGTH)
            return name.substring(0, end).trim()
        }
    }
}
