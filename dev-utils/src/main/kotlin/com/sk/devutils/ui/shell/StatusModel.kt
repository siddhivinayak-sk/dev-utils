package com.sk.devutils.ui.shell

import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class ApplicationStatus(val messageKey: String, val indicatorRgb: Int) {
    READY("status.ready", 0x9E9E9E),
    WORKING("status.working", 0x1E88E5),
    SUCCEEDED("status.succeeded", 0x43A047),
    FAILED("status.failed", 0xE53935);

    val returnsToReady: Boolean
        get() = this == SUCCEEDED || this == FAILED
}

data class ActiveTabSummary(val tabName: String, val inputLength: Int, val outputLength: Int) {
    init {
        require(inputLength >= 0) { "inputLength must not be negative" }
        require(outputLength >= 0) { "outputLength must not be negative" }
    }
}

data class EditorContextSummary(
    val caretLine: Int,
    val caretColumn: Int,
    val selectedLength: Int,
    val charsetName: String,
    val lineEnding: LineEnding
) {
    init {
        require(caretLine >= 1) { "caretLine must be at least 1" }
        require(caretColumn >= 1) { "caretColumn must be at least 1" }
        require(selectedLength >= 0) { "selectedLength must not be negative" }
    }
}

data class PresetSegment(val key: String, val modified: Boolean)

data class LastRunSummary(val at: LocalTime, val elapsedMillis: Long?, val succeeded: Boolean) {
    init {
        require(elapsedMillis == null || elapsedMillis >= 0) { "elapsedMillis must not be negative" }
    }
}

data class StatusSnapshot(
    val versionLabel: String,
    val status: ApplicationStatus,
    val activeTab: ActiveTabSummary?,
    val editorContext: EditorContextSummary?,
    val message: String? = null,
    val preset: PresetSegment? = null,
    val lastRun: LastRunSummary? = null
)

fun interface StatusResetHandle {
    fun cancel()
}

fun interface StatusResetScheduler {
    fun schedule(delay: Duration, action: () -> Unit): StatusResetHandle
}

object ApplicationVersionText {
    private const val FALLBACK_LABEL = "v0.0.0"
    private val versionPattern = Regex("""^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(-[0-9A-Za-z.-]+)?""")

    fun format(rawVersion: String): String {
        val match = versionPattern.find(rawVersion.trim()) ?: return FALLBACK_LABEL
        val major = match.groupValues[1].toBigInteger()
        val minor = match.groupValues[2].ifEmpty { "0" }.toBigInteger()
        val patch = match.groupValues[3].ifEmpty { "0" }.toBigInteger()
        val preRelease = match.groupValues[4]
        return "v$major.$minor.$patch$preRelease"
    }
}

class StatusModel(
    rawApplicationVersion: String,
    private val resetScheduler: StatusResetScheduler,
    private val readyResetDelay: Duration = READY_RESET_DELAY,
    private val messageDelay: Duration = MESSAGE_DELAY
) {
    private val changeListeners = CopyOnWriteArrayList<(StatusSnapshot) -> Unit>()
    private var pendingReset: StatusResetHandle? = null
    private var statusGeneration: Long = 0
    private var pendingMessageClear: StatusResetHandle? = null
    private var messageGeneration: Long = 0

    var snapshot: StatusSnapshot = StatusSnapshot(
        versionLabel = ApplicationVersionText.format(rawApplicationVersion),
        status = ApplicationStatus.READY,
        activeTab = null,
        editorContext = null
    )
        private set

    fun addChangeListener(listener: (StatusSnapshot) -> Unit) {
        changeListeners.add(listener)
    }

    fun removeChangeListener(listener: (StatusSnapshot) -> Unit) {
        changeListeners.remove(listener)
    }

    fun setStatus(status: ApplicationStatus) {
        pendingReset?.cancel()
        pendingReset = null
        statusGeneration += 1
        val scheduledGeneration = statusGeneration
        publish(snapshot.copy(status = status))
        if (status.returnsToReady) {
            pendingReset = resetScheduler.schedule(readyResetDelay) {
                returnToReady(scheduledGeneration)
            }
        }
    }

    fun notify(message: String) {
        pendingMessageClear?.cancel()
        pendingMessageClear = null
        messageGeneration += 1
        val scheduledGeneration = messageGeneration
        publish(snapshot.copy(message = message))
        pendingMessageClear = resetScheduler.schedule(messageDelay) { clearMessage(scheduledGeneration) }
    }

    fun clearMessage() {
        pendingMessageClear?.cancel()
        pendingMessageClear = null
        messageGeneration += 1
        publish(snapshot.copy(message = null))
    }

    fun setActiveTab(tabName: String, inputLength: Int, outputLength: Int) {
        publish(snapshot.copy(activeTab = ActiveTabSummary(tabName, inputLength, outputLength)))
    }

    fun clearActiveTab() {
        publish(snapshot.copy(activeTab = null, preset = null, lastRun = null))
    }

    fun setPreset(key: String?, modified: Boolean) {
        val segment = key?.takeIf { it.isNotBlank() }?.let { PresetSegment(it, modified) }
        publish(snapshot.copy(preset = segment))
    }

    fun setLastRun(lastRun: LastRunSummary?) {
        publish(snapshot.copy(lastRun = lastRun))
    }

    fun setEditorContext(
        caretLine: Int,
        caretColumn: Int,
        selectedLength: Int,
        charsetName: String,
        lineEnding: LineEnding
    ) {
        val editorContext = EditorContextSummary(caretLine, caretColumn, selectedLength, charsetName, lineEnding)
        publish(snapshot.copy(editorContext = editorContext))
    }

    fun clearEditorContext() {
        publish(snapshot.copy(editorContext = null))
    }

    private fun clearMessage(scheduledGeneration: Long) {
        if (scheduledGeneration != messageGeneration) return
        pendingMessageClear = null
        publish(snapshot.copy(message = null))
    }

    private fun returnToReady(scheduledGeneration: Long) {
        if (scheduledGeneration != statusGeneration) return
        pendingReset = null
        publish(snapshot.copy(status = ApplicationStatus.READY))
    }

    private fun publish(updated: StatusSnapshot) {
        if (updated == snapshot) return
        snapshot = updated
        changeListeners.forEach { listener -> listener(updated) }
    }

    companion object {
        val READY_RESET_DELAY: Duration = Duration.ofSeconds(5)
        val MESSAGE_DELAY: Duration = Duration.ofSeconds(3)
    }
}

object StatusBarText {
    fun statusLabel(status: ApplicationStatus, locale: Locale = Messages.activeLocale): String =
        Messages.text(locale, status.messageKey)

    fun statusAccessibleName(status: ApplicationStatus, locale: Locale = Messages.activeLocale): String =
        Messages.text(locale, "statusbar.status.accessible", statusLabel(status, locale))

    fun activeTabLabel(activeTab: ActiveTabSummary?, locale: Locale = Messages.activeLocale): String {
        if (activeTab == null) return ""
        return Messages.text(
            locale,
            "statusbar.tab",
            activeTab.tabName,
            activeTab.inputLength,
            activeTab.outputLength
        )
    }

    fun editorContextLabel(editorContext: EditorContextSummary?, locale: Locale = Messages.activeLocale): String {
        if (editorContext == null) return ""
        return Messages.text(
            locale,
            "statusbar.editor",
            editorContext.caretLine,
            editorContext.caretColumn,
            editorContext.selectedLength,
            editorContext.charsetName,
            editorContext.lineEnding.name
        )
    }

    fun presetLabel(preset: PresetSegment?, locale: Locale = Messages.activeLocale): String {
        if (preset == null) return ""
        val key = if (preset.modified) "statusbar.preset.modified" else "statusbar.preset"
        return Messages.text(locale, key, preset.key)
    }

    fun presetAccessibleName(preset: PresetSegment?, locale: Locale = Messages.activeLocale): String {
        if (preset == null) return Messages.text(locale, "statusbar.preset.none")
        val key = if (preset.modified) "statusbar.preset.modified.accessible" else "statusbar.preset.accessible"
        return Messages.text(locale, key, preset.key)
    }

    fun presetTooltip(preset: PresetSegment?, locale: Locale = Messages.activeLocale): String? {
        if (preset == null) return null
        val key = if (preset.modified) "statusbar.preset.modified.tooltip" else "statusbar.preset.tooltip"
        return Messages.text(locale, key, preset.key)
    }

    fun lastRunLabel(lastRun: LastRunSummary?, locale: Locale = Messages.activeLocale): String {
        if (lastRun == null) return ""
        val time = LAST_RUN_TIME.format(lastRun.at)
        val elapsed = lastRun.elapsedMillis
        return when {
            !lastRun.succeeded -> Messages.text(locale, "statusbar.lastRun.failed", time)
            elapsed == null -> Messages.text(locale, "statusbar.lastRun.untimed", time)
            else -> Messages.text(locale, "statusbar.lastRun", time, elapsed)
        }
    }

    fun lastRunAccessibleName(lastRun: LastRunSummary?, locale: Locale = Messages.activeLocale): String =
        if (lastRun == null) {
            Messages.text(locale, "statusbar.lastRun.none")
        } else {
            Messages.text(locale, "statusbar.lastRun.accessible", lastRunLabel(lastRun, locale))
        }

    fun lastRunTooltip(lastRun: LastRunSummary?, locale: Locale = Messages.activeLocale): String? =
        if (lastRun == null) null else Messages.text(locale, "statusbar.lastRun.tooltip")

    private val LAST_RUN_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun copied(characters: Long, locale: Locale = Messages.activeLocale): String =
        Messages.text(locale, "statusbar.copied", characters)

    fun versionAccessibleName(versionLabel: String, locale: Locale = Messages.activeLocale): String =
        Messages.text(locale, "statusbar.version.accessible", versionLabel)

    fun statusBarAccessibleName(locale: Locale = Messages.activeLocale): String =
        Messages.text(locale, "statusbar.accessible")
}
