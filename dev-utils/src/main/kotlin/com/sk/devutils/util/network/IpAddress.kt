package com.sk.devutils.util.network

import java.math.BigInteger

internal data class IpAddress(val bits: Int, val value: BigInteger) {
    init {
        require(bits == 32 || bits == 128)
        require(value.signum() >= 0 && value.bitLength() <= bits)
    }

    fun format(): String {
        if (bits == 32) return ipv4(value)
        if (value.shiftRight(32) == MAPPED_PREFIX) return "::ffff:${ipv4(value.and(IPV4_MAX))}"
        val groups = (0 until 8).map { value.shiftRight((7 - it) * 16).and(WORD_MASK).toInt() }
        var bestStart = -1
        var bestSize = 1
        var index = 0
        while (index < groups.size) {
            if (groups[index] != 0) {
                index++
                continue
            }
            val start = index
            while (index < groups.size && groups[index] == 0) index++
            if (index - start > bestSize) {
                bestStart = start
                bestSize = index - start
            }
        }
        if (bestStart < 0) return groups.joinToString(":") { it.toString(16) }
        val before = groups.take(bestStart).joinToString(":") { it.toString(16) }
        val after = groups.drop(bestStart + bestSize).joinToString(":") { it.toString(16) }
        return "$before::$after"
    }

    companion object {
        private val WORD_MASK = BigInteger.valueOf(0xffff)
        private val IPV4_MAX = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE)
        private val MAPPED_PREFIX = BigInteger.valueOf(0xffff)

        fun parse(text: String): IpAddress {
            require(text.isNotEmpty() && text.none { it.isWhitespace() || it == '%' })
            if (!text.contains(':')) return IpAddress(32, parseIpv4(text))
            val double = text.indexOf("::")
            require(double < 0 || text.indexOf("::", double + 2) < 0)
            val compressed = double >= 0
            val left = if (compressed) text.substring(0, double) else text
            val right = if (compressed) text.substring(double + 2) else ""
            val leftParts = parts(left)
            val rightParts = parts(right)
            val combined = leftParts + rightParts
            val dotted = combined.indexOfFirst { it.contains('.') }
            require(dotted < 0 || dotted == combined.lastIndex)
            require(dotted < 0 || !compressed || rightParts.isNotEmpty())
            val words = combined.flatMap { part ->
                if (part.contains('.')) {
                    val v = parseIpv4(part)
                    listOf(v.shiftRight(16).toInt(), v.and(WORD_MASK).toInt())
                } else {
                    require(part.length in 1..4 && part.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                    listOf(part.toInt(16))
                }
            }
            val leftWordCount = leftParts.sumOf { if (it.contains('.')) 2 else 1 }
            val missing = 8 - words.size
            require(if (compressed) missing >= 1 else missing == 0)
            val all = words.take(leftWordCount) + List(missing) { 0 } + words.drop(leftWordCount)
            val value = all.fold(BigInteger.ZERO) { acc, word -> acc.shiftLeft(16).or(BigInteger.valueOf(word.toLong())) }
            return IpAddress(128, value)
        }

        fun numeric(text: String, bits: Int): IpAddress {
            val (digits, radix) = when {
                text.startsWith("0x", true) -> text.substring(2) to 16
                text.startsWith("0b", true) -> text.substring(2) to 2
                else -> text to 10
            }
            require(digits.isNotEmpty() && digits.all { Character.digit(it, radix) >= 0 && it.code < 128 })
            val significant = digits.trimStart('0').ifEmpty { "0" }
            require(significant.length <= bits)
            return IpAddress(bits, BigInteger(significant, radix))
        }

        private fun parts(text: String): List<String> {
            if (text.isEmpty()) return emptyList()
            return text.split(':').also { require(it.none(String::isEmpty)) }
        }

        private fun parseIpv4(text: String): BigInteger {
            val octets = text.split('.')
            require(octets.size == 4)
            return octets.fold(BigInteger.ZERO) { acc, octet ->
                require(octet.isNotEmpty() && octet.length <= 3 && octet.all { it in '0'..'9' })
                require(octet.length == 1 || octet[0] != '0')
                val value = octet.toInt()
                require(value <= 255)
                acc.shiftLeft(8).or(BigInteger.valueOf(value.toLong()))
            }
        }

        private fun ipv4(value: BigInteger): String =
            (3 downTo 0).joinToString(".") { value.shiftRight(it * 8).and(BigInteger.valueOf(255)).toString() }
    }
}

internal data class IpSubnet(val address: IpAddress, val prefix: Int) {
    init {
        require(prefix in 0..address.bits)
    }

    val count: BigInteger = BigInteger.ONE.shiftLeft(address.bits - prefix)
    val first: IpAddress = IpAddress(address.bits, address.value.shiftRight(address.bits - prefix).shiftLeft(address.bits - prefix))
    val last: IpAddress = IpAddress(address.bits, first.value.add(count).subtract(BigInteger.ONE))
    val mask: IpAddress = IpAddress(address.bits, BigInteger.ONE.shiftLeft(address.bits).subtract(count))

    companion object {
        fun parse(text: String): IpSubnet {
            val parts = text.split('/')
            require(parts.size in 1..2)
            val address = IpAddress.parse(parts[0])
            val prefix = if (parts.size == 1) address.bits else {
                require(parts[1].isNotEmpty() && parts[1].length <= 3 && parts[1].all { it in '0'..'9' })
                parts[1].toInt()
            }
            return IpSubnet(address, prefix)
        }
    }
}
