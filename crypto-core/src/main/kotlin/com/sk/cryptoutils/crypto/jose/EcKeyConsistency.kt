package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1TaggedObject
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo

internal object EcKeyConsistency {
    private const val MAX_ENCODED = 16384
    private val curves = mapOf(
        X9ObjectIdentifiers.prime256v1 to "P-256",
        SECObjectIdentifiers.secp384r1 to "P-384",
        SECObjectIdentifiers.secp521r1 to "P-521",
        SECObjectIdentifiers.secp256k1 to "secp256k1"
    )

    data class Result(val curve: String, val bits: Int, val publicChecked: Boolean)

    fun check(material: KeyMaterial, cancellation: CancellationToken): Result {
        cancelled(cancellation)
        val secret = when (material) {
            is KeyMaterial.Pair -> material.privateKey
            is KeyMaterial.PrivateOnly -> material.privateKey
            else -> throw IllegalArgumentException("An EC private key is required")
        }
        require(secret.bytes.size in 1..MAX_ENCODED) { "EC private-key encoding exceeds the supported size" }
        try {
            val info = PrivateKeyInfo.getInstance(secret.bytes)
            require(info.privateKeyAlgorithm.algorithm == X9ObjectIdentifiers.id_ecPublicKey) { "An EC private key is required" }
            val oid = info.privateKeyAlgorithm.parameters as? ASN1ObjectIdentifier
                ?: throw IllegalArgumentException("A supported named EC curve is required")
            val name = curves[oid] ?: throw IllegalArgumentException("The named EC curve is not supported")
            val parameters = ECNamedCurveTable.getByOID(oid) ?: throw IllegalArgumentException("The named EC curve is unavailable")
            val sequence = ASN1Sequence.getInstance(info.parsePrivateKey())
            require(sequence.size() in 2..4 && ASN1Integer.getInstance(sequence.getObjectAt(0)).value == BigInteger.ONE) {
                "Invalid EC private-key structure"
            }
            var lastTag = -1
            for (index in 2 until sequence.size()) {
                val tag = ASN1TaggedObject.getInstance(sequence.getObjectAt(index))
                require(tag.isExplicit && tag.tagNo in 0..1 && tag.tagNo > lastTag && tag.hasContextTag(tag.tagNo)) {
                    "Invalid EC private-key structure"
                }
                lastTag = tag.tagNo
            }
            val key = ECPrivateKey.getInstance(sequence)
            require(key.parametersObject == null || key.parametersObject == oid) { "EC curve parameters do not match" }
            require(key.privateKey.octets.size == (parameters.n.bitLength() + 7) / 8 &&
                key.key.signum() > 0 && key.key < parameters.n) { "EC private scalar is out of range" }
            cancelled(cancellation)
            val expected = parameters.g.multiply(key.key).normalize()
            require(!expected.isInfinity && expected.isValid) { "EC derived public point is invalid" }
            var checked = false
            fun match(bytes: ByteArray) {
                val point = parameters.curve.decodePoint(bytes).normalize()
                require(!point.isInfinity && point.isValid && point == expected) { "EC public and private keys do not match" }
                checked = true
            }
            key.publicKey?.let { match(it.octets) }
            if (info.hasPublicKey()) match(info.publicKeyData.octets)
            if (material is KeyMaterial.Pair) {
                require(material.publicKey.encoded.size in 1..MAX_ENCODED) { "EC public-key encoding exceeds the supported size" }
                val publicInfo = SubjectPublicKeyInfo.getInstance(material.publicKey.encoded)
                require(publicInfo.algorithm.algorithm == X9ObjectIdentifiers.id_ecPublicKey &&
                    publicInfo.algorithm.parameters == oid) { "EC public and private curves do not match" }
                match(publicInfo.publicKeyData.octets)
            }
            cancelled(cancellation)
            return Result(name, parameters.n.bitLength(), checked)
        } catch (failure: IOException) {
            throw IllegalArgumentException("Invalid EC private-key encoding", failure)
        }
    }

    private fun cancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("EC key check cancelled")
    }
}
