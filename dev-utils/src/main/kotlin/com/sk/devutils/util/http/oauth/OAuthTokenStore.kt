package com.sk.devutils.util.http.oauth

import java.time.Clock
import java.time.Duration

interface OAuthTokenVault {
    fun write(key: String, sealedJson: String)
    fun read(key: String): String?
    fun delete(key: String)
}

class VaultUnavailableException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class OAuthTokenStore(
    private val clock: Clock = Clock.systemUTC(),
    private val vault: OAuthTokenVault? = null
) {
    private val tokens = HashMap<String, OAuthTokenSet>()

    @Volatile
    var remember: Boolean = false

    @Synchronized
    fun put(key: String, set: OAuthTokenSet) {
        tokens[key] = set
        if (remember) vault?.write(key, set.toJson())
    }

    @Synchronized
    fun get(key: String): OAuthTokenSet? {
        tokens[key]?.let { return it }
        if (!remember) return null
        val restored = vault?.read(key)?.let { runCatching { OAuthTokenSet.fromJson(it) }.getOrNull() } ?: return null
        tokens[key] = restored
        return restored
    }

    @Synchronized
    fun clear(key: String) {
        tokens.remove(key)
        vault?.delete(key)
    }

    fun needsRefresh(set: OAuthTokenSet, leadSeconds: Long = DEFAULT_LEAD_SECONDS): Boolean {
        val expiresAt = set.expiresAt ?: return false
        return !clock.instant().plus(Duration.ofSeconds(leadSeconds)).isBefore(expiresAt)
    }

    fun current(key: String, autoRefresh: Boolean, leadSeconds: Long = DEFAULT_LEAD_SECONDS, refresher: (OAuthTokenSet) -> OAuthTokenSet): OAuthTokenSet? {
        val set = get(key) ?: return null
        if (!autoRefresh || !needsRefresh(set, leadSeconds)) return set
        val renewed = refresher(set)
        put(key, renewed)
        return renewed
    }

    companion object {
        const val DEFAULT_LEAD_SECONDS = 60L

        fun authorizationHeader(token: OAuthTokenSet, prefix: String = "Bearer", headerName: String = "Authorization"): Pair<String, String> =
            headerName to if (prefix.isBlank()) token.accessToken else "$prefix ${token.accessToken}"
    }
}
