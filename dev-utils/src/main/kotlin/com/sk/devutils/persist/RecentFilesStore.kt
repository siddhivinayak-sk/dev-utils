package com.sk.devutils.persist

import java.time.Clock

class RecentFilesStore(
    private val sessionService: SessionService,
    val maxEntries: Int = sessionService.policy.maxRecentFiles,
    private val clock: Clock = Clock.systemUTC()
) {

    init {
        require(maxEntries >= 1) { "The recent-files cap must be at least 1" }
    }

    fun entries(): List<RecentFile> = normalize(sessionService.load().state.recentFiles)

    fun record(path: String, charset: String): Boolean {
        require(path.isNotBlank()) { "A recent file must have a path" }
        require(charset.isNotBlank()) { "A recent file must have a charset" }
        val entry = RecentFile(path, charset, clock.instant())
        return sessionService.update { state ->
            state.copy(recentFiles = normalize(listOf(entry) + state.recentFiles))
        }
    }

    fun remove(path: String): Boolean =
        sessionService.update { state ->
            state.copy(recentFiles = normalize(state.recentFiles.filter { it.path != path }))
        }

    fun clear(): Boolean = sessionService.update { it.copy(recentFiles = emptyList()) }

    private fun normalize(files: List<RecentFile>): List<RecentFile> =
        files.distinctBy { it.path }.take(maxEntries)
}
