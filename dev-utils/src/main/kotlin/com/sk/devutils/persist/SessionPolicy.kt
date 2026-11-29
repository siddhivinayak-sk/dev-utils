package com.sk.devutils.persist

data class SessionPolicy(
    val maxTabContentBytes: Long = DEFAULT_MAX_TAB_CONTENT_BYTES,
    val emptyTabUtilityId: String = DEFAULT_EMPTY_TAB_UTILITY_ID,
    val emptyTabTitle: String = DEFAULT_EMPTY_TAB_TITLE,
    val defaultCharset: String = DEFAULT_CHARSET,
    val defaultLineEnding: LineEnding = LineEnding.LF,
    val maxRecentFiles: Int = DEFAULT_MAX_RECENT_FILES
) {
    init {
        require(maxTabContentBytes >= 0) { "The per-tab size cap must not be negative" }
        require(maxRecentFiles >= 1) { "The recent-files cap must be at least 1" }
        require(emptyTabTitle.length in 1..MAX_TITLE_LENGTH) { "The empty tab title must be 1-64 characters" }
    }

    fun emptyTab(): PersistedTab =
        PersistedTab(
            utilityId = emptyTabUtilityId,
            title = emptyTabTitle,
            options = emptyMap(),
            inputContent = TabContent.Stored(""),
            charset = defaultCharset,
            lineEnding = defaultLineEnding
        )

    fun emptySession(): SessionState =
        SessionState(
            windowBounds = null,
            windowMaximized = false,
            appearance = PersistedAppearance.EMPTY,
            tabs = listOf(emptyTab()),
            activeTabIndex = 0,
            favorites = emptyList(),
            recentFiles = emptyList(),
            dismissedSecurityNotices = emptyList()
        )

    companion object {
        const val DEFAULT_MAX_TAB_CONTENT_BYTES: Long = 1_048_576
        const val DEFAULT_EMPTY_TAB_UTILITY_ID: String = "base64"
        const val DEFAULT_EMPTY_TAB_TITLE: String = "Untitled"
        const val DEFAULT_CHARSET: String = "UTF-8"
        const val MAX_TITLE_LENGTH: Int = 64
        const val DEFAULT_MAX_RECENT_FILES: Int = 10
    }
}
