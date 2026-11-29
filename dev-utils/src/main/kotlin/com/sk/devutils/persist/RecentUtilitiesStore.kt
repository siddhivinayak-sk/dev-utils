package com.sk.devutils.persist

class RecentUtilitiesStore(
    private val sessionService: SessionService,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val resolve: (String) -> String = { it }
) {

    private val lock = Any()

    init {
        require(maxEntries >= 1) { "The recent-utilities cap must be at least 1" }
    }

    fun entries(): List<String> = normalize(sessionService.load().state.recentUtilities)

    fun record(utilityId: String): Boolean {
        require(utilityId.isNotBlank()) { "A recent utility must have an id" }
        return synchronized(lock) {
            val id = resolve(utilityId)
            sessionService.update { state ->
                state.copy(recentUtilities = normalize(listOf(id) + state.recentUtilities))
            }
        }
    }

    fun clear(): Boolean = synchronized(lock) { sessionService.update { it.copy(recentUtilities = emptyList()) } }

    private fun normalize(ids: List<String>): List<String> =
        ids.map(resolve).filter { it.isNotBlank() }.distinct().take(maxEntries)

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 8
    }
}
