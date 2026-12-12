package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.math.BigInteger
import java.util.concurrent.CancellationException

object DsaDomainConsistency {
    private const val PRIME_CERTAINTY = 128
    private val allowedSizes = setOf(1024 to 160, 2048 to 224, 2048 to 256, 3072 to 256)

    fun supports(p: BigInteger, q: BigInteger): Boolean =
        p.signum() > 0 && q.signum() > 0 && (p.bitLength() to q.bitLength()) in allowedSizes

    fun check(p: BigInteger, q: BigInteger, g: BigInteger, cancellation: CancellationToken) {
        cancelled(cancellation)
        require(supports(p, q) && g > BigInteger.ONE && g < p) { "Invalid or unsupported DSA parameters" }
        require(p.subtract(BigInteger.ONE).mod(q) == BigInteger.ZERO) { "DSA subgroup order does not divide p - 1" }
        cancelled(cancellation)
        require(q.isProbablePrime(PRIME_CERTAINTY)) { "DSA subgroup order is not probably prime" }
        cancelled(cancellation)
        require(p.isProbablePrime(PRIME_CERTAINTY)) { "DSA modulus is not probably prime" }
        cancelled(cancellation)
        require(g.modPow(q, p) == BigInteger.ONE) { "DSA generator is outside the subgroup" }
        cancelled(cancellation)
    }

    private fun cancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("DSA parameter check cancelled")
    }
}
