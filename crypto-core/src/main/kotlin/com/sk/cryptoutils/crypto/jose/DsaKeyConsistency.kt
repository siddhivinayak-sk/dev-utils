package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.key.DsaDomainConsistency
import java.io.IOException
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers

internal object DsaKeyConsistency {
    private const val MAX_ENCODED = 16384

    data class Result(val bits: Int, val publicChecked: Boolean)

    fun check(material: KeyMaterial, cancellation: CancellationToken): Result {
        cancelled(cancellation)
        val secret = when (material) {
            is KeyMaterial.Pair -> material.privateKey
            is KeyMaterial.PrivateOnly -> material.privateKey
            else -> throw IllegalArgumentException("A DSA private key is required")
        }
        require(secret.bytes.size in 1..MAX_ENCODED) { "DSA private-key encoding exceeds the supported size" }
        try {
            val info = PrivateKeyInfo.getInstance(secret.bytes)
            require(info.privateKeyAlgorithm.algorithm == X9ObjectIdentifiers.id_dsa) { "A DSA private key is required" }
            val parameters = DSAParameter.getInstance(info.privateKeyAlgorithm.parameters)
                ?: throw IllegalArgumentException("DSA domain parameters are required")
            val p = parameters.p
            val q = parameters.q
            val g = parameters.g
            val x = ASN1Integer.getInstance(info.parsePrivateKey()).value
            require(x.signum() > 0 && x < q) { "Invalid or unsupported DSA parameters" }
            DsaDomainConsistency.check(p, q, g, cancellation)
            val expected = g.modPow(x, p)
            var checked = false
            fun match(value: ASN1Integer) {
                require(value.value == expected) { "DSA public and private keys do not match" }
                checked = true
            }
            if (info.hasPublicKey()) match(ASN1Integer.getInstance(info.parsePublicKey()))
            if (material is KeyMaterial.Pair) {
                require(material.publicKey.encoded.size in 1..MAX_ENCODED) { "DSA public-key encoding exceeds the supported size" }
                val publicInfo = SubjectPublicKeyInfo.getInstance(material.publicKey.encoded)
                require(publicInfo.algorithm.algorithm == X9ObjectIdentifiers.id_dsa) { "A DSA public key is required" }
                val publicParams = DSAParameter.getInstance(publicInfo.algorithm.parameters)
                    ?: throw IllegalArgumentException("DSA public-key parameters are required")
                require(publicParams.p == p && publicParams.q == q && publicParams.g == g) {
                    "DSA public and private parameters do not match"
                }
                match(ASN1Integer.getInstance(publicInfo.parsePublicKey()))
            }
            cancelled(cancellation)
            return Result(p.bitLength(), checked)
        } catch (failure: IOException) {
            throw IllegalArgumentException("Invalid DSA private-key encoding", failure)
        }
    }

    private fun cancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("DSA key check cancelled")
    }
}
