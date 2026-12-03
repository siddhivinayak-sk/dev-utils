package com.sk.devutils.util.text

import com.sk.devutils.persist.SessionService

internal object TextActionSettings {
    fun read(sessionService: SessionService, key: String): List<TextActionId> =
        decode(sessionService.load().state.appearance.value(key))

    fun update(
        sessionService: SessionService,
        key: String,
        transform: (List<TextActionId>) -> List<TextActionId>
    ): Boolean =
        sessionService.update { state ->
            val next = transform(decode(state.appearance.value(key))).distinct()
            state.copy(appearance = state.appearance.with(key, next.joinToString("\n") { it.value }))
        }

    private fun decode(raw: String?): List<TextActionId> =
        raw.orEmpty().split('\n').mapNotNull { TextActionId.parseOrNull(it.trim()) }.distinct()
}

class TextActionFavoritesStore(private val sessionService: SessionService) {

    fun favorites(): List<TextActionId> = TextActionSettings.read(sessionService, KEY)

    fun isFavorite(id: TextActionId): Boolean = id in favorites()

    fun mark(id: TextActionId): Boolean = TextActionSettings.update(sessionService, KEY) { it + id }

    fun unmark(id: TextActionId): Boolean =
        TextActionSettings.update(sessionService, KEY) { list -> list.filter { it != id } }

    fun setFavorite(id: TextActionId, favorite: Boolean): Boolean = if (favorite) mark(id) else unmark(id)

    companion object {
        const val KEY: String = "text.actions.favorites"
    }
}

class TextActionRecentStore(
    private val sessionService: SessionService,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {

    private val lock = Any()

    init {
        require(maxEntries >= 1) { "The recent-actions cap must be at least 1" }
    }

    fun entries(): List<TextActionId> = TextActionSettings.read(sessionService, KEY).take(maxEntries)

    fun record(id: TextActionId): Boolean =
        synchronized(lock) {
            TextActionSettings.update(sessionService, KEY) { (listOf(id) + it).take(maxEntries) }
        }

    fun clear(): Boolean = synchronized(lock) { TextActionSettings.update(sessionService, KEY) { emptyList() } }

    companion object {
        const val KEY: String = "text.actions.recent"
        const val DEFAULT_MAX_ENTRIES: Int = 8
    }
}
