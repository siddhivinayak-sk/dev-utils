package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.PublicKeyData
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jcajce.spec.MLDSAParameterSpec
import org.bouncycastle.jcajce.spec.MLKEMParameterSpec
import org.bouncycastle.jcajce.spec.SLHDSAParameterSpec
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder

class KeyGenerator(private val secureRandom: SecureRandom = SecureRandomFactory.shared()) {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    fun generate(spec: KeyGenerationSpec): GeneratedKey = when (spec) {
        is SymmetricKeySpec -> generateSymmetric(spec)
        is RsaKeySpec -> generateRsa(spec)
        is DsaKeySpec -> generateDsa(spec)
        is EcKeySpec -> generateEc(spec)
        is EdwardsKeySpec -> generateEdwards(spec)
        is PostQuantumKeySpec -> generatePostQuantum(spec)
    }

    fun selfSignedCertificate(
        key: GeneratedKey,
        subject: X500Name,
        validity: ValidityPeriod
    ): X509CertificateHolder {
        val keyPair = key.keyPair
            ?: throw IllegalArgumentException("Certificate generation requires an asymmetric key pair")
        require(!validity.notAfter.isBefore(validity.notBefore)) {
            "Certificate validity end must not precede its start"
        }
        val signatureAlgorithm = certificateSignatureAlgorithm(key)
        val serial = BigInteger(128, secureRandom).max(BigInteger.ONE)
        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            Date.from(validity.notBefore),
            Date.from(validity.notAfter),
            subject,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder(signatureAlgorithm)
            .setProvider(CryptoProviderRegistry.providerName)
            .build(keyPair.private)
        return builder.build(signer)
    }

    fun certificationRequest(key: GeneratedKey, subject: X500Name): PKCS10CertificationRequest {
        val pair = key.keyPair
            ?: throw IllegalArgumentException("Certificate request generation requires an asymmetric key pair")
        val signer = JcaContentSignerBuilder(certificateSignatureAlgorithm(key))
            .setProvider(CryptoProviderRegistry.providerName)
            .build(pair.private)
        return JcaPKCS10CertificationRequestBuilder(subject, pair.public).build(signer)
    }

    private fun generateSymmetric(spec: SymmetricKeySpec): GeneratedKey {
        validateSymmetricBitLength(spec.algorithm, spec.bitLength)
        val keyBytes = ByteArray(spec.bitLength / 8)
        secureRandom.nextBytes(keyBytes)
        val jceName = symmetricJceName(spec.algorithm)
        val secretKey = SecretKeySpec(keyBytes, jceName)
        val material = KeyMaterial.Symmetric(SecretMaterial(keyBytes, KeyFormat.RAW_BASE64), spec.bitLength)
        return GeneratedKey(material, KeyKind.SYMMETRIC, jceName, spec.bitLength, null, null, null, secretKey)
    }

    private fun generateRsa(spec: RsaKeySpec): GeneratedKey {
        require(spec.bitLength in rsaBitLengths) {
            "RSA key length must be one of 2048, 3072, 4096, or 8192 bits"
        }
        val generator = KeyPairGenerator.getInstance("RSA", CryptoProviderRegistry.providerName)
        generator.initialize(spec.bitLength, secureRandom)
        return keyPairResult(generator.generateKeyPair(), KeyKind.RSA, "RSA", spec.bitLength, null)
    }

    private fun generateEc(spec: EcKeySpec): GeneratedKey {
        val jcaCurve = ecCurveJcaNames[spec.curve]
            ?: throw IllegalArgumentException("Unsupported EC curve: ${spec.curve}")
        val generator = KeyPairGenerator.getInstance("EC", CryptoProviderRegistry.providerName)
        generator.initialize(ECGenParameterSpec(jcaCurve), secureRandom)
        return keyPairResult(generator.generateKeyPair(), KeyKind.EC, "EC", null, spec.curve)
    }

    private fun generateDsa(spec: DsaKeySpec): GeneratedKey {
        require(spec.bitLength == 2048) { "DSA key length must be 2048 bits" }
        val generator = KeyPairGenerator.getInstance("DSA")
        generator.initialize(spec.bitLength, secureRandom)
        return keyPairResult(generator.generateKeyPair(), KeyKind.DSA, "DSA", spec.bitLength, null)
    }

    private fun generateEdwards(spec: EdwardsKeySpec): GeneratedKey {
        val algorithmName = edwardsAlgorithmName(spec.algorithm)
        val strength = edwardsStrength(spec.algorithm)
        val keyKind = when (spec.algorithm) {
            EdwardsAlgorithm.ED25519, EdwardsAlgorithm.ED448 -> KeyKind.EDWARDS
            EdwardsAlgorithm.X25519, EdwardsAlgorithm.X448 -> KeyKind.MONTGOMERY
        }
        val generator = KeyPairGenerator.getInstance(algorithmName, CryptoProviderRegistry.providerName)
        generator.initialize(strength, secureRandom)
        return keyPairResult(generator.generateKeyPair(), keyKind, algorithmName, null, null)
    }

    private fun generatePostQuantum(spec: PostQuantumKeySpec): GeneratedKey {
        val algorithmName = postQuantumAlgorithmName(spec.family)
        val parameterSpec = when (spec.family) {
            PostQuantumFamily.ML_KEM -> MLKEMParameterSpec.fromName(spec.parameterSet)
            PostQuantumFamily.ML_DSA -> MLDSAParameterSpec.fromName(spec.parameterSet)
            PostQuantumFamily.SLH_DSA -> SLHDSAParameterSpec.fromName(spec.parameterSet)
        }
        val keyKind = when (spec.family) {
            PostQuantumFamily.ML_KEM -> KeyKind.ML_KEM
            PostQuantumFamily.ML_DSA -> KeyKind.ML_DSA
            PostQuantumFamily.SLH_DSA -> KeyKind.SLH_DSA
        }
        val generator = KeyPairGenerator.getInstance(algorithmName, CryptoProviderRegistry.providerName)
        generator.initialize(parameterSpec, secureRandom)
        return keyPairResult(generator.generateKeyPair(), keyKind, spec.parameterSet, null, null)
    }

    private fun keyPairResult(
        pair: KeyPair,
        keyKind: KeyKind,
        algorithmName: String,
        bitLength: Int?,
        curve: String?
    ): GeneratedKey {
        val publicData = PublicKeyData(pair.public.encoded, KeyFormat.DER, fingerprint(pair.public))
        val privateMaterial = SecretMaterial(pair.private.encoded, KeyFormat.DER)
        val material = KeyMaterial.Pair(publicData, privateMaterial)
        return GeneratedKey(
            material,
            keyKind,
            algorithmName,
            bitLength,
            curve,
            publicData.fingerprintSha256,
            pair,
            null
        )
    }

    private fun fingerprint(publicKey: PublicKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
        return digest.joinToString(":") { String.format("%02X", it.toInt() and 0xFF) }
    }

    private fun certificateSignatureAlgorithm(key: GeneratedKey): String = when (key.keyKind) {
        KeyKind.RSA -> "SHA256withRSA"
        KeyKind.DSA -> "SHA256withDSA"
        KeyKind.EC -> "SHA256withECDSA"
        KeyKind.EDWARDS -> when (key.algorithmName) {
            "Ed25519" -> "Ed25519"
            "Ed448" -> "Ed448"
            else -> throw IllegalArgumentException("Self-signed certificate not supported for ${key.algorithmName}")
        }
        else -> throw IllegalArgumentException("Self-signed certificate not supported for ${key.algorithmName}")
    }

    private fun validateSymmetricBitLength(algorithm: SymmetricAlgorithm, bitLength: Int) {
        when (algorithm) {
            SymmetricAlgorithm.AES -> require(bitLength == 128 || bitLength == 192 || bitLength == 256) {
                "AES key length must be 128, 192, or 256 bits"
            }
            SymmetricAlgorithm.CHACHA20, SymmetricAlgorithm.XCHACHA20 -> require(bitLength == 256) {
                "${symmetricJceName(algorithm)} key length must be 256 bits"
            }
            SymmetricAlgorithm.HMAC -> require(bitLength in 128..1024 && bitLength % 8 == 0) {
                "HMAC key length must be between 128 and 1024 bits in multiples of 8"
            }
        }
    }

    private fun symmetricJceName(algorithm: SymmetricAlgorithm): String = when (algorithm) {
        SymmetricAlgorithm.AES -> "AES"
        SymmetricAlgorithm.CHACHA20 -> "ChaCha20"
        SymmetricAlgorithm.XCHACHA20 -> "XChaCha20"
        SymmetricAlgorithm.HMAC -> "HMAC"
    }

    private fun edwardsAlgorithmName(algorithm: EdwardsAlgorithm): String = when (algorithm) {
        EdwardsAlgorithm.ED25519 -> "Ed25519"
        EdwardsAlgorithm.ED448 -> "Ed448"
        EdwardsAlgorithm.X25519 -> "X25519"
        EdwardsAlgorithm.X448 -> "X448"
    }

    private fun edwardsStrength(algorithm: EdwardsAlgorithm): Int = when (algorithm) {
        EdwardsAlgorithm.ED25519 -> 255
        EdwardsAlgorithm.X25519 -> 256
        EdwardsAlgorithm.ED448, EdwardsAlgorithm.X448 -> 448
    }

    private fun postQuantumAlgorithmName(family: PostQuantumFamily): String = when (family) {
        PostQuantumFamily.ML_KEM -> "ML-KEM"
        PostQuantumFamily.ML_DSA -> "ML-DSA"
        PostQuantumFamily.SLH_DSA -> "SLH-DSA"
    }

    companion object {
        val rsaBitLengths = listOf(2048, 3072, 4096, 8192)
        val aesBitLengths = listOf(128, 192, 256)
        val hmacBitLengthRange = 128..1024
        val ecCurves = listOf(
            "P-256",
            "P-384",
            "P-521",
            "secp256k1",
            "brainpoolP256r1",
            "brainpoolP384r1",
            "brainpoolP512r1"
        )
        val mlKemParameterSets = listOf("ML-KEM-512", "ML-KEM-768", "ML-KEM-1024")
        val mlDsaParameterSets = listOf("ML-DSA-44", "ML-DSA-65", "ML-DSA-87")
        val slhDsaParameterSets = listOf(
            "SLH-DSA-SHA2-128S",
            "SLH-DSA-SHA2-128F",
            "SLH-DSA-SHA2-192S",
            "SLH-DSA-SHA2-192F",
            "SLH-DSA-SHA2-256S",
            "SLH-DSA-SHA2-256F",
            "SLH-DSA-SHAKE-128S",
            "SLH-DSA-SHAKE-128F",
            "SLH-DSA-SHAKE-192S",
            "SLH-DSA-SHAKE-192F",
            "SLH-DSA-SHAKE-256S",
            "SLH-DSA-SHAKE-256F"
        )

        private val ecCurveJcaNames = mapOf(
            "P-256" to "secp256r1",
            "P-384" to "secp384r1",
            "P-521" to "secp521r1",
            "secp256k1" to "secp256k1",
            "brainpoolP256r1" to "brainpoolP256r1",
            "brainpoolP384r1" to "brainpoolP384r1",
            "brainpoolP512r1" to "brainpoolP512r1"
        )
    }
}
