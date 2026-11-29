package com.sk.devutils.persist

class FavoritesStore(private val sessionService: SessionService) {

    fun favorites(): List<String> = sessionService.load().state.favorites.distinct()

    fun isFavorite(utilityId: String): Boolean = utilityId in sessionService.load().state.favorites

    fun mark(utilityId: String): Boolean {
        require(utilityId.isNotBlank()) { "A favorite must name a utility" }
        return sessionService.update { state ->
            state.copy(favorites = (state.favorites + utilityId).distinct())
        }
    }

    fun unmark(utilityId: String): Boolean =
        sessionService.update { state ->
            state.copy(favorites = state.favorites.filter { it != utilityId }.distinct())
        }

    fun setFavorite(utilityId: String, favorite: Boolean): Boolean =
        if (favorite) mark(utilityId) else unmark(utilityId)
}
