package com.sk.devutils.mcp

import com.sk.devutils.util.http.PrivateAddressGuard
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

sealed interface HostAccess {
    data class Allowed(val host: String) : HostAccess
    data class Refused(val reason: String) : HostAccess
}

class HostAllowList(
    patterns: List<String>,
    private val allowPrivateAddresses: Boolean = false,
    private val guard: PrivateAddressGuard = PrivateAddressGuard()
) {

    private val exact: Set<String>
    private val suffixes: List<String>

    init {
        val cleaned = patterns.map { normalize(it) }.filter { it.isNotEmpty() && it != "*" && it != "*." }
        exact = cleaned.filter { !it.startsWith("*.") }.toSet()
        suffixes = cleaned.filter { it.startsWith("*.") }.map { it.substring(1) }
    }

    val isEmpty: Boolean
        get() = exact.isEmpty() && suffixes.isEmpty()

    fun check(url: String): HostAccess {
        val uri = try {
            URI(url.trim())
        } catch (_: URISyntaxException) {
            return HostAccess.Refused(INVALID_URL)
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return HostAccess.Refused(INVALID_URL)
        val host = uri.host?.let { normalize(it) }
        if (host.isNullOrEmpty()) return HostAccess.Refused(INVALID_URL)
        return checkHost(host)
    }

    fun checkHost(rawHost: String): HostAccess {
        val host = normalize(rawHost)
        if (isEmpty) return HostAccess.Refused(EMPTY)
        val listed = host in exact || suffixes.any { host.length > it.length && host.endsWith(it) }
        if (!listed) return HostAccess.Refused(NOT_LISTED)
        if (!allowPrivateAddresses && guard.isPrivateHost(host)) return HostAccess.Refused(PRIVATE)
        return HostAccess.Allowed(host)
    }

    companion object {
        const val EMPTY = "no host is in the host allow-list"
        const val NOT_LISTED = "host is not in the host allow-list"
        const val PRIVATE = "host resolves to a private address and private addresses are not enabled"
        const val INVALID_URL = "must be an absolute http or https URL"

        private fun normalize(value: String): String =
            value.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
    }
}
