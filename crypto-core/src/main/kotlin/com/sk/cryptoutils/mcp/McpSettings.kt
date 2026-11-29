package com.sk.cryptoutils.mcp

data class McpSettings(
    val bindAddress: String = DEFAULT_BIND_ADDRESS,
    val port: Int = DEFAULT_PORT,
    val endpointPath: String = DEFAULT_ENDPOINT_PATH,
    val scheme: String = DEFAULT_SCHEME,
    val keepAliveSeconds: Long = DEFAULT_KEEP_ALIVE_SECONDS
) {

    val advertisedHost: String get() = advertisedHostFor(bindAddress)

    val endpointUrl: String get() = "$scheme://$advertisedHost:$port${normalisedPath()}"

    fun normalisedPath(): String {
        val trimmed = endpointPath.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val withLeadingSlash = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return withLeadingSlash.trimEnd('/')
    }

    private fun advertisedHostFor(address: String): String {
        val host = address.trim()
        return when (host) {
            "", ANY_IPV4, ANY_IPV6, ANY_IPV6_BRACKETED -> LOOPBACK_HOST
            else -> host
        }
    }

    companion object {
        const val DEFAULT_BIND_ADDRESS = "127.0.0.1"
        const val DEFAULT_PORT = 3900
        const val DEFAULT_ENDPOINT_PATH = "/mcp"
        const val DEFAULT_SCHEME = "http"
        const val DEFAULT_KEEP_ALIVE_SECONDS = 15L
        const val MIN_PORT = 1
        const val MAX_PORT = 65535
        private const val LOOPBACK_HOST = "localhost"
        private const val ANY_IPV4 = "0.0.0.0"
        private const val ANY_IPV6 = "::"
        private const val ANY_IPV6_BRACKETED = "[::]"
    }
}
