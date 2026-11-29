package com.sk.devutils.ui.shell

import com.sk.devutils.app.ApplyReport
import com.sk.devutils.app.PresetChange
import com.sk.devutils.app.PresetService
import com.sk.devutils.persist.Preset
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.Utility
import java.util.concurrent.CompletableFuture

class PresetTabSync(
    private val tabManager: TabManager,
    private val retitle: (UtilityTab, String) -> Unit
) {

    fun apply(change: PresetChange) {
        when (change) {
            is PresetChange.Deleted -> tabManager.openTabs()
                .filter { it.presetId == change.presetId }
                .forEach { it.presetId = null }
            is PresetChange.Renamed -> renamed(change)
            is PresetChange.Saved -> Unit
        }
    }

    private fun renamed(change: PresetChange.Renamed) {
        val key = change.summary.preset.key
        tabManager.openTabs().filter { it.presetId == change.presetId && !it.titleRenamed }.forEach { tab ->
            val name = tab.utility.descriptor.displayName
            if (tab.title == TabTitles.presetTitle(name, change.previousKey)) retitle(tab, TabTitles.presetTitle(name, key))
        }
    }
}

class PresetLauncher(
    private val registry: UtilityRegistry,
    private val tabManager: TabManager,
    private val service: PresetService,
    private val viewFor: (UtilityTab) -> UtilityTabView?
) {

    fun utilityFor(preset: Preset): Utility? = registry.find(service.utilityIdFor(preset.utilityId))

    fun open(preset: Preset): PresetLaunch? {
        val utility = utilityFor(preset) ?: return null
        val tab = tabManager.open(utility)
        val applied = viewFor(tab)?.presetBar?.choose(preset.id) ?: CompletableFuture.completedFuture<ApplyReport?>(null)
        return PresetLaunch(tab, applied)
    }
}

class PresetLaunch(val tab: UtilityTab, val applied: CompletableFuture<ApplyReport?>)
