package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.io.ByteArrayInputStream
import java.security.PrivateKey
import java.security.PublicKey
import java.security.cert.CertificateFactory
import javax.crypto.KeyAgreement
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA384Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

class KeyAgreementProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val providerName = CryptoProviderRegistry.providerName
    private val converter = JcaPEMKeyConverter().setProvider(providerName)
    private val certificateFactory = CertificateFactory.getInstance("X.509")

    override val category: OperationCategory = OperationCategory.KEY_AGREEMENT

    override fun algorithms(): List<AlgorithmDescriptor> = KeyAgreementAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = KeyAgreementAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown key agreement algorithm '${request.algorithmId}'")
            )
            return findings
        }
        val privateKey = privateKeyOf(request.keyMaterial)
        if (privateKey == null) {
            findings.add(
                ValidationFinding(
                    "keyMaterial",
                    "A private key is required for ${algorithm.displayName} agreement"
                )
            )
        } else if (!keyMatchesScheme(algorithm, privateKey.algorithm)) {
            findings.add(keyKindFinding(algorithm, privateKey.algorithm))
        }
        val peer = request.parameters.bytesValue(KeyAgreementAlgorithms.PARAM_PEER_PUBLIC_KEY)?.value
        if (peer == null || peer.isEmpty()) {
            findings.add(
                ValidationFinding(
                    KeyAgreementAlgorithms.PARAM_PEER_PUBLIC_KEY,
                    "The peer public key is required for ${algorithm.displayName} agreement"
                )
            )
        } else if (decodePublic(peer) == null) {
            findings.add(
                ValidationFinding(
                    KeyAgreementAlgorithms.PARAM_PEER_PUBLIC_KEY,
                    "The peer public key could not be decoded as a public key"
                )
            )
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val findings = validate(request)
        if (findings.isNotEmpty()) {
            return OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = findings.associate { it.field to it.reason }
            )
        }
        val algorithm = KeyAgreementAlgorithms.find(request.algorithmId)!!
        if (request.cancellation.cancelled) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        return try {
            val privateKey = privateKeyOf(request.keyMaterial)!!
            val peerKey = decodePublic(
                request.parameters.bytesValue(KeyAgreementAlgorithms.PARAM_PEER_PUBLIC_KEY)!!.value
            )!!
            val sharedSecret = agree(algorithm, privateKey, peerKey)
            val result = buildResult(algorithm, sharedSecret, request.parameters)
            request.progress.report(100)
            result
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun agree(
        algorithm: KeyAgreementAlgorithm,
        privateKey: PrivateKey,
        peerKey: PublicKey
    ): ByteArray {
        val agreement = KeyAgreement.getInstance(algorithm.jcaName, providerName)
        agreement.init(privateKey)
        agreement.doPhase(peerKey, true)
        return agreement.generateSecret()
    }

    private fun buildResult(
        algorithm: KeyAgreementAlgorithm,
        sharedSecret: ByteArray,
        parameters: ParameterValues
    ): OperationResult {
        val deriveKey = parameters.boolValue(KeyAgreementAlgorithms.PARAM_DERIVE_KEY) ?: false
        val details = linkedMapOf(
            "algorithm" to algorithm.id,
            "sharedSecret" to hex(sharedSecret),
            "sharedSecretBytes" to sharedSecret.size.toString()
        )
        if (!deriveKey) {
            return OperationResult(sharedSecret, Outcome.SUCCEEDED, details = details)
        }
        val derived = deriveWithHkdf(sharedSecret, parameters)
        details["derivedKey"] = hex(derived)
        details["derivedKeyBytes"] = derived.size.toString()
        return OperationResult(derived, Outcome.SUCCEEDED, details = details)
    }

    private fun deriveWithHkdf(sharedSecret: ByteArray, parameters: ParameterValues): ByteArray {
        val hash = parameters.choiceValue(KeyAgreementAlgorithms.PARAM_HKDF_HASH) ?: "SHA-256"
        val salt = parameters.bytesValue(KeyAgreementAlgorithms.PARAM_HKDF_SALT)?.value
        val info = parameters.bytesValue(KeyAgreementAlgorithms.PARAM_HKDF_INFO)?.value ?: ByteArray(0)
        val length = parameters.integerValue(KeyAgreementAlgorithms.PARAM_HKDF_LENGTH)?.toInt() ?: 32
        val generator = HKDFBytesGenerator(digestFor(hash))
        generator.init(HKDFParameters(sharedSecret, salt, info))
        val output = ByteArray(length)
        generator.generateBytes(output, 0, length)
        return output
    }

    private fun digestFor(hash: String): Digest = when (hash) {
        "SHA-256" -> SHA256Digest()
        "SHA-384" -> SHA384Digest()
        "SHA-512" -> SHA512Digest()
        else -> throw IllegalArgumentException("Unsupported HKDF hash $hash")
    }

    private fun keyMatchesScheme(algorithm: KeyAgreementAlgorithm, keyAlgorithm: String): Boolean {
        val upper = keyAlgorithm.uppercase()
        return when (algorithm.scheme) {
            AgreementScheme.ECDH -> upper.contains("EC")
            AgreementScheme.XDH -> when {
                upper.contains("X25519") || upper.contains("X448") -> upper.contains(algorithm.jcaName.uppercase())
                else -> upper.contains("XDH")
            }
        }
    }

    private fun keyKindFinding(
        algorithm: KeyAgreementAlgorithm,
        keyAlgorithm: String
    ): ValidationFinding {
        val expected = if (algorithm.scheme == AgreementScheme.ECDH) "EC" else algorithm.jcaName
        return ValidationFinding(
            "keyMaterial",
            "${algorithm.displayName} expects an $expected key but found $keyAlgorithm"
        )
    }

    private fun privateKeyOf(material: KeyMaterial?): PrivateKey? = when (material) {
        is KeyMaterial.PrivateOnly -> decodePrivate(material.privateKey.bytes)
        is KeyMaterial.Pair -> decodePrivate(material.privateKey.bytes)
        is KeyMaterial.Certificate -> material.privateKey?.let { decodePrivate(it.bytes) }
        else -> null
    }

    private fun decodePublic(encoded: ByteArray): PublicKey? =
        runCatching {
            converter.getPublicKey(SubjectPublicKeyInfo.getInstance(ASN1Primitive.fromByteArray(encoded)))
        }.getOrNull() ?: certificatePublic(encoded)

    private fun decodePrivate(encoded: ByteArray): PrivateKey? =
        runCatching {
            converter.getPrivateKey(PrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(encoded)))
        }.getOrNull()

    private fun certificatePublic(der: ByteArray): PublicKey? =
        runCatching {
            certificateFactory.generateCertificate(ByteArrayInputStream(der)).publicKey
        }.getOrNull()

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}
