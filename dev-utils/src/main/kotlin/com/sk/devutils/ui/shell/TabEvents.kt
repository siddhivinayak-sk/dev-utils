package com.sk.devutils.ui.shell

import com.sk.devutils.persist.RestoreOutcome

interface TabManagerListener {

    fun tabOpened(tab: UtilityTab, index: Int) {}

    fun tabClosed(tab: UtilityTab, index: Int) {}

    fun tabRenamed(tab: UtilityTab) {}

    fun tabMoved(tab: UtilityTab, fromIndex: Int, toIndex: Int) {}

    fun activeTabChanged(tab: UtilityTab?, index: Int) {}

    fun tabsReplaced(tabs: List<UtilityTab>, activeIndex: Int) {}
}

data class TabRestore(
    val outcome: RestoreOutcome,
    val tabs: List<UtilityTab>,
    val activeIndex: Int,
    val skippedUtilityIds: List<String>,
    val replacedUtilities: List<ReplacedUtility> = emptyList()
) {
    val truncatedTabs: List<UtilityTab> get() = tabs.filter { it.wasTruncatedOnRestore }

    val secretTabs: List<UtilityTab> get() = tabs.filter { it.missingSecrets.isNotEmpty() }
}

data class ReplacedUtility(
    val hiddenId: String,
    val hiddenName: String,
    val replacementId: String,
    val replacementName: String
)
