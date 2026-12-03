package com.sk.devutils.util.http

import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class StoredCookie(
    val domain: String,
    val name: String,
    val value: String,
    val path: String = "/",
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    val hostOnly: Boolean = true,
    val expires: Instant? = null,
    val sameSite: String? = null
) {
    override fun toString(): String = "StoredCookie(domain=$domain, name=$name, path=$path)"
}

class CookieJar(private val clock: Clock = Clock.systemUTC()) {
    private val cookies = mutableListOf<StoredCookie>()

    @Synchronized
    fun domains(): List<String> {
        purgeExpired()
        return cookies.map { it.domain }.distinct().sorted()
    }

    @Synchronized
    fun list(domain: String? = null): List<StoredCookie> {
        purgeExpired()
        val key = domain?.lowercase(Locale.ROOT)
        return cookies.filter { key == null || it.domain == key }
    }

    @Synchronized
    fun put(cookie: StoredCookie) {
        val normalized = cookie.copy(domain = cookie.domain.lowercase(Locale.ROOT))
        cookies.removeAll { sameIdentity(it, normalized) }
        cookies += normalized
    }

    @Synchronized
    fun edit(old: StoredCookie, updated: StoredCookie) {
        cookies.removeAll { sameIdentity(it, old) }
        put(updated)
    }

    @Synchronized
    fun delete(domain: String, path: String, name: String) {
        val key = domain.lowercase(Locale.ROOT)
        cookies.removeAll { it.domain == key && it.path == path && it.name == name }
    }

    @Synchronized
    fun clear(domain: String? = null) {
        val key = domain?.lowercase(Locale.ROOT)
        cookies.removeAll { key == null || it.domain == key }
    }

    @Synchronized
    fun store(uri: URI, setCookieValues: List<String>) {
        val host = uri.host?.lowercase(Locale.ROOT) ?: return
        for (raw in setCookieValues) {
            val parsed = parse(raw, host, uri) ?: continue
            cookies.removeAll { sameIdentity(it, parsed.first) }
            if (!parsed.second) cookies += parsed.first
        }
    }

    @Synchronized
    fun headerFor(uri: URI): String? {
        purgeExpired()
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val https = uri.scheme.equals("https", ignoreCase = true)
        val path = uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/"
        val matching = cookies.filter { cookie ->
            domainMatches(cookie, host) && pathMatches(cookie.path, path) && (!cookie.secure || https)
        }.sortedByDescending { it.path.length }
        if (matching.isEmpty()) return null
        return matching.joinToString("; ") { "${it.name}=${it.value}" }
    }

    private fun purgeExpired() {
        val now = clock.instant()
        cookies.removeAll { it.expires != null && !it.expires.isAfter(now) }
    }

    private fun sameIdentity(a: StoredCookie, b: StoredCookie): Boolean =
        a.domain == b.domain && a.path == b.path && a.name == b.name

    private fun domainMatches(cookie: StoredCookie, host: String): Boolean =
        host == cookie.domain || (!cookie.hostOnly && host.endsWith("." + cookie.domain))

    private fun pathMatches(cookiePath: String, requestPath: String): Boolean =
        requestPath == cookiePath ||
            requestPath.startsWith(cookiePath) && (cookiePath.endsWith("/") || requestPath[cookiePath.length] == '/')

    private fun parse(raw: String, host: String, uri: URI): Pair<StoredCookie, Boolean>? {
        val segments = raw.split(';')
        val pair = segments.first()
        val eq = pair.indexOf('=')
        if (eq <= 0) return null
        val name = pair.substring(0, eq).trim()
        val value = pair.substring(eq + 1).trim()
        var domain = host
        var hostOnly = true
        var path = defaultPath(uri)
        var secure = false
        var httpOnly = false
        var sameSite: String? = null
        var expires: Instant? = null
        var maxAge: Long? = null
        for (attribute in segments.drop(1)) {
            val index = attribute.indexOf('=')
            val key = (if (index < 0) attribute else attribute.substring(0, index)).trim().lowercase(Locale.ROOT)
            val text = if (index < 0) "" else attribute.substring(index + 1).trim()
            when (key) {
                "domain" -> {
                    val candidate = text.removePrefix(".").lowercase(Locale.ROOT)
                    if (candidate.isEmpty() || !(host == candidate || host.endsWith(".$candidate"))) return null
                    domain = candidate
                    hostOnly = false
                }
                "path" -> if (text.startsWith("/")) path = text
                "secure" -> secure = true
                "httponly" -> httpOnly = true
                "samesite" -> sameSite = text
                "max-age" -> maxAge = text.toLongOrNull()
                "expires" -> expires = parseDate(text)
            }
        }
        val now = clock.instant()
        val effectiveExpiry = maxAge?.let { now.plusSeconds(it) } ?: expires
        val expired = effectiveExpiry != null && !effectiveExpiry.isAfter(now)
        val cookie = StoredCookie(domain, name, value, path, secure, httpOnly, hostOnly, effectiveExpiry, sameSite)
        return cookie to expired
    }

    private fun defaultPath(uri: URI): String {
        val path = uri.rawPath
        if (path.isNullOrEmpty() || !path.startsWith("/")) return "/"
        val last = path.lastIndexOf('/')
        return if (last <= 0) "/" else path.substring(0, last)
    }

    private fun parseDate(text: String): Instant? {
        for (formatter in DATE_FORMATS) {
            try {
                return ZonedDateTime.parse(text, formatter).toInstant()
            } catch (_: java.time.format.DateTimeParseException) {
            }
        }
        return null
    }

    companion object {
        private val DATE_FORMATS = listOf(
            DateTimeFormatter.RFC_1123_DATE_TIME,
            DateTimeFormatter.ofPattern("EEE, dd-MMM-yyyy HH:mm:ss zzz", Locale.ENGLISH).withZone(ZoneOffset.UTC),
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH).withZone(ZoneOffset.UTC)
        )
    }
}
