package com.sk.devutils.ui.tab

import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.persist.DismissedNoticeStore
import com.sk.devutils.persist.RecentFilesStore
import com.sk.devutils.ui.help.HelpSupport
import com.sk.devutils.ui.preset.PresetSupport
import com.sk.devutils.ui.settings.AppearanceService
import com.sk.devutils.ui.settings.KeyboardShortcutScheme
import com.sk.devutils.ui.shell.StatusBar
import com.sk.devutils.ui.shell.UtilityTab

data class UtilityTabSettings(
    val historyCapacity: Int = OperationHistory.DEFAULT_CAPACITY,
    val validationDelayMillis: Int = DEFAULT_VALIDATION_DELAY_MILLIS,
    val clipboard: ClipboardSource = ClipboardImageReader.system,
    val autoRunDelayMillis: Int = AutoRunController.DEFAULT_DELAY_MILLIS,
    val autoRunTimers: AutoRunTimerFactory = SwingAutoRunTimers
) {
    init {
        require(historyCapacity >= 1) { "The operation history must keep at least 1 entry" }
        require(validationDelayMillis >= 0) { "The validation delay must not be negative" }
    }

    companion object {
        const val DEFAULT_VALIDATION_DELAY_MILLIS = 300
    }
}

class UtilityTabFactory(
    private val executor: UtilityExecutor,
    private val statusBar: StatusBar? = null,
    private val recentFiles: RecentFilesStore? = null,
    private val appearanceService: AppearanceService? = null,
    var settings: UtilityTabSettings = UtilityTabSettings(),
    private val fileDialogs: TabFileDialogs = SwingTabFileDialogs(),
    private val dismissedNotices: DismissedNoticeStore? = null,
    private val presets: PresetSupport? = null,
    private val shortcuts: KeyboardShortcutScheme = KeyboardShortcutScheme(),
    private val help: HelpSupport? = null,
    private val panels: UtilityPanelFactory = UtilityPanelFactory.NONE
) {
    fun create(tab: UtilityTab): UtilityTabView =
        UtilityTabView(
            tab = tab,
            executor = executor,
            statusBar = statusBar,
            recentFiles = recentFiles,
            appearanceService = appearanceService,
            settings = settings,
            fileDialogs = fileDialogs,
            dismissedNotices = dismissedNotices,
            presets = presets,
            shortcuts = shortcuts,
            help = help,
            panels = panels
        )
}
