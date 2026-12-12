package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.pkcs.RSAPrivateKey
import org.bouncycastle.asn1.pkcs.RSAPublicKey
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo

internal object RsaKeyConsistency {
    private const val MAX_ENCODED = 16384
    private const val MAX_BITS = 8192
    private const val PRIME_CERTAINTY = 128
    private val two = BigInteger.TWO

    fun check(material: KeyMaterial, cancellation: CancellationToken): Int {
        cancelled(cancellation)
        val secret = when (material) {
            is KeyMaterial.Pair -> material.privateKey
            is KeyMaterial.PrivateOnly -> material.privateKey
            else -> throw IllegalArgumentException("A two-prime RSA private key is required")
        }
        require(secret.bytes.size in 1..MAX_ENCODED) { "RSA private-key encoding exceeds the supported size" }
        val info: PrivateKeyInfo
        val key: RSAPrivateKey
        try {
            info = PrivateKeyInfo.getInstance(secret.bytes)
            require(info.privateKeyAlgorithm.algorithm == PKCSObjectIdentifiers.rsaEncryption) {
                "Only RSA private keys using the rsaEncryption identifier are supported"
            }
            val sequence = ASN1Sequence.getInstance(info.parsePrivateKey())
            require(sequence.size() == 9) { "Only two-prime RSA private keys are supported" }
            key = RSAPrivateKey.getInstance(sequence)
        } catch (failure: IOException) {
            throw IllegalArgumentException("Invalid RSA private-key encoding", failure)
        }
        require(key.version == BigInteger.ZERO) { "Only two-prime RSA private keys are supported" }
        val n = key.modulus
        val e = key.publicExponent
        val d = key.privateExponent
        val p = key.prime1
        val q = key.prime2
        val components = listOf(n, e, d, p, q, key.exponent1, key.exponent2, key.coefficient)
        require(components.all { it.signum() > 0 && it.bitLength() <= MAX_BITS }) { "Invalid or oversized RSA parameters" }
        require(n.testBit(0) && e > two && e.testBit(0) && e < n && d < n && p > two && q > two && p != q) {
            "RSA parameter ranges are inconsistent"
        }
        require(p.multiply(q) == n) { "RSA modulus does not match the prime factors" }
        cancelled(cancellation)
        require(p.isProbablePrime(PRIME_CERTAINTY)) { "The first RSA factor is not probably prime" }
        cancelled(cancellation)
        require(q.isProbablePrime(PRIME_CERTAINTY)) { "The second RSA factor is not probably prime" }
        cancelled(cancellation)
        val pMinusOne = p - BigInteger.ONE
        val qMinusOne = q - BigInteger.ONE
        val lambda = pMinusOne.divide(pMinusOne.gcd(qMinusOne)).multiply(qMinusOne)
        require(e.gcd(lambda) == BigInteger.ONE && e.multiply(d).mod(lambda) == BigInteger.ONE) {
            "RSA public and private exponents are inconsistent"
        }
        require(key.exponent1 == d.mod(pMinusOne) && key.exponent2 == d.mod(qMinusOne) &&
            key.coefficient == q.modInverse(p)) { "RSA CRT parameters are inconsistent" }
        try {
            if (info.hasPublicKey()) checkPublic(RSAPublicKey.getInstance(info.parsePublicKey()), n, e)
            if (material is KeyMaterial.Pair) {
                require(material.publicKey.encoded.size in 1..MAX_ENCODED) { "RSA public-key encoding exceeds the supported size" }
                val publicInfo = SubjectPublicKeyInfo.getInstance(material.publicKey.encoded)
                require(publicInfo.algorithm.algorithm == PKCSObjectIdentifiers.rsaEncryption) { "RSA public key is required" }
                checkPublic(RSAPublicKey.getInstance(publicInfo.parsePublicKey()), n, e)
            }
        } catch (failure: IOException) {
            throw IllegalArgumentException("Invalid RSA public-key encoding", failure)
        }
        cancelled(cancellation)
        return n.bitLength()
    }

    private fun checkPublic(key: RSAPublicKey, modulus: BigInteger, exponent: BigInteger) {
        require(key.modulus == modulus && key.publicExponent == exponent) { "RSA public and private keys do not match" }
    }

    private fun cancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("RSA key check cancelled")
    }
}
