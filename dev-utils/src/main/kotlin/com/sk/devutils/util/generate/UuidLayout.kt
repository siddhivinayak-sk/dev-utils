package com.sk.devutils.util.generate

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID

object UuidLayout {
    const val VERSION_GREGORIAN = 1
    const val VERSION_MD5 = 3
    const val VERSION_RANDOM = 4
    const val VERSION_SHA1 = 5
    const val VERSION_REORDERED = 6
    const val VERSION_UNIX = 7
    const val GREGORIAN_OFFSET: Long = 0x01B21DD213814000L
    const val URN_PREFIX: String = "urn:uuid:"
    const val UUID_BYTES = 16
    const val CLOCK_SEQUENCE_MASK = 0x3FFF
    const val RAND_A_MASK = 0xFFF
    const val NODE_MASK: Long = 0xFFFFFFFFFFFFL
    const val UNIX_MILLIS_MASK: Long = 0xFFFFFFFFFFFFL
    const val TIMESTAMP_MASK: Long = 0x0FFFFFFFFFFFFFFFL
    val NAMESPACE_DNS: UUID = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
    val NAMESPACE_URL: UUID = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8")
    val NAMESPACE_OID: UUID = UUID.fromString("6ba7b812-9dad-11d1-80b4-00c04fd430c8")
    val NAMESPACE_X500: UUID = UUID.fromString("6ba7b814-9dad-11d1-80b4-00c04fd430c8")

    private const val VARIANT_BITS: Long = Long.MIN_VALUE
    private const val RAND_B_MASK: Long = 0x3FFFFFFFFFFFFFFFL
    private const val LOW_32_MASK: Long = 0xFFFFFFFFL
    private const val LOW_16_MASK: Long = 0xFFFFL
    private const val LOW_12_MASK: Long = 0xFFFL
    private const val TICKS_PER_SECOND = 10_000_000L
    private const val NANOS_PER_TICK = 100
    private const val VERSION_SHIFT = 12
    private const val HEX_RADIX = 16
    private const val HEX_HALF = 16
    private val TEXT_PATTERN = Regex(
        "[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}"
    )

    fun gregorianTimestamp(instant: Instant): Long {
        val ticks = instant.epochSecond * TICKS_PER_SECOND + instant.nano / NANOS_PER_TICK
        return (ticks + GREGORIAN_OFFSET) and TIMESTAMP_MASK
    }

    fun timeV1(timestamp: Long, clockSequence: Int, node: Long): UUID {
        val ticks = timestamp and TIMESTAMP_MASK
        val timeLow = ticks and LOW_32_MASK
        val timeMid = (ticks ushr 32) and LOW_16_MASK
        val timeHigh = ticks ushr 48
        val version = VERSION_GREGORIAN.toLong() shl VERSION_SHIFT
        return UUID((timeLow shl 32) or (timeMid shl 16) or version or timeHigh, sequenceAndNode(clockSequence, node))
    }

    fun timeV6(timestamp: Long, clockSequence: Int, node: Long): UUID {
        val ticks = timestamp and TIMESTAMP_MASK
        val version = VERSION_REORDERED.toLong() shl VERSION_SHIFT
        val high = ((ticks ushr VERSION_SHIFT) shl 16) or version or (ticks and LOW_12_MASK)
        return UUID(high, sequenceAndNode(clockSequence, node))
    }

    fun unixV7(unixMillis: Long, randA: Int, randB: Long): UUID {
        val version = VERSION_UNIX.toLong() shl VERSION_SHIFT
        val high = ((unixMillis and UNIX_MILLIS_MASK) shl 16) or version or (randA and RAND_A_MASK).toLong()
        return UUID(high, VARIANT_BITS or (randB and RAND_B_MASK))
    }

    fun randomV4(bytes: ByteArray): UUID {
        require(bytes.size == UUID_BYTES) { "A version 4 UUID needs $UUID_BYTES random bytes" }
        return stamp(bytes.copyOf(), VERSION_RANDOM)
    }

    fun nameBased(version: Int, namespace: UUID, name: ByteArray): UUID {
        val algorithm = when (version) {
            VERSION_MD5 -> "MD5"
            VERSION_SHA1 -> "SHA-1"
            else -> throw IllegalArgumentException("Version $version is not a name-based UUID version")
        }
        val digest = MessageDigest.getInstance(algorithm)
        digest.update(bytesOf(namespace))
        digest.update(name)
        return stamp(digest.digest().copyOf(UUID_BYTES), version)
    }

    fun nameBased(version: Int, namespace: UUID, name: String): UUID =
        nameBased(version, namespace, name.toByteArray(Charsets.UTF_8))

    fun format(uuid: UUID, uppercase: Boolean, hyphens: Boolean, urn: Boolean): String {
        val canonical = uuid.toString()
        val grouped = if (hyphens || urn) canonical else canonical.replace("-", "")
        val cased = if (uppercase) grouped.uppercase(Locale.ROOT) else grouped
        return if (urn) URN_PREFIX + cased else cased
    }

    fun parse(text: String): UUID? {
        var value = text.trim()
        if (value.startsWith(URN_PREFIX, ignoreCase = true)) value = value.substring(URN_PREFIX.length)
        if (value.length > 2 && value.first() == '{' && value.last() == '}') value = value.substring(1, value.length - 1)
        if (!TEXT_PATTERN.matches(value)) return null
        val hex = value.replace("-", "")
        val high = java.lang.Long.parseUnsignedLong(hex.substring(0, HEX_HALF), HEX_RADIX)
        val low = java.lang.Long.parseUnsignedLong(hex.substring(HEX_HALF), HEX_RADIX)
        return UUID(high, low)
    }

    fun bytesOf(uuid: UUID): ByteArray =
        ByteBuffer.allocate(UUID_BYTES).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()

    private fun sequenceAndNode(clockSequence: Int, node: Long): Long =
        VARIANT_BITS or ((clockSequence and CLOCK_SEQUENCE_MASK).toLong() shl 48) or (node and NODE_MASK)

    private fun stamp(bytes: ByteArray, version: Int): UUID {
        bytes[6] = ((bytes[6].toInt() and 0x0F) or (version shl 4)).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val buffer = ByteBuffer.wrap(bytes)
        return UUID(buffer.long, buffer.long)
    }
}
