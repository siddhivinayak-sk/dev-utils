package com.sk.devutils.util.http

import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

class PrivateAddressGuard(
    private val resolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() }
) {

    fun isPrivate(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isAnyLocalAddress
        ) {
            return true
        }
        if (address is Inet6Address) {
            val first = address.address[0].toInt() and UNIQUE_LOCAL_MASK
            return first == UNIQUE_LOCAL_PREFIX
        }
        return false
    }

    fun isPrivateHost(host: String): Boolean {
        val bare = host.trim().removePrefix("[").removeSuffix("]").substringBefore('%').trimEnd('.')
        if (bare.isEmpty()) return false
        val addresses = if (isLiteral(bare)) {
            try {
                listOf(InetAddress.getByName(bare))
            } catch (_: UnknownHostException) {
                return false
            }
        } else {
            try {
                resolver(bare)
            } catch (_: UnknownHostException) {
                emptyList()
            }
        }
        return addresses.any { isPrivate(it) }
    }

    private fun isLiteral(host: String): Boolean =
        host.contains(':') || IPV4_LITERAL.matches(host)

    companion object {
        private const val UNIQUE_LOCAL_MASK = 0xFE
        private const val UNIQUE_LOCAL_PREFIX = 0xFC
        private val IPV4_LITERAL = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    }
}
