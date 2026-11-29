package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.security.PrivateKey
import java.security.PublicKey
import javax.crypto.KEM
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

class KeyEncapsulationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val providerName = CryptoProviderRegistry.providerName
    private val converter = JcaPEMKeyConverter().setProvider(providerName)

    override val category: OperationCategory = OperationCategory.KEY_ENCAPSULATION

    override fun algorithms(): List<AlgorithmDescriptor> = KeyEncapsulationAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = KeyEncapsulationAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown key encapsulation algorithm '${request.algorithmId}'")
            )
            return findings
        }
        if (request.direction == OperationDirection.FORWARD) {
            if (publicKeyOf(request.keyMaterial) == null) {
                findings.add(
                    ValidationFinding(
                        "keyMaterial",
                        "A public key is required to encapsulate with ${algorithm.displayName}"
                    )
                )
            }
        } else {
            if (privateKeyOf(request.keyMaterial) == null) {
                findings.add(
                    ValidationFinding(
                        "keyMaterial",
                        "A private key is required to decapsulate with ${algorithm.displayName}"
                    )
                )
            }
            if (request.input.isEmpty()) {
                findings.add(
                    ValidationFinding("input", "The encapsulation is required to decapsulate")
                )
            }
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
        val algorithm = KeyEncapsulationAlgorithms.find(request.algorithmId)!!
        if (request.cancellation.cancelled) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        return try {
            val result = if (request.direction == OperationDirection.FORWARD) {
                encapsulate(algorithm, request)
            } else {
                decapsulate(algorithm, request)
            }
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

    private fun encapsulate(
        algorithm: KeyEncapsulationAlgorithm,
        request: OperationRequest
    ): OperationResult {
        val publicKey = publicKeyOf(request.keyMaterial)!!
        val kem = KEM.getInstance(algorithm.jcaName, providerName)
        val encapsulated = kem.newEncapsulator(publicKey).encapsulate()
        val ciphertext = encapsulated.encapsulation()
        val sharedSecret = encapsulated.key().encoded
        return OperationResult(
            ciphertext,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "encapsulation" to hex(ciphertext),
                "encapsulationBytes" to ciphertext.size.toString(),
                "sharedSecret" to hex(sharedSecret),
                "sharedSecretBytes" to sharedSecret.size.toString()
            )
        )
    }

    private fun decapsulate(
        algorithm: KeyEncapsulationAlgorithm,
        request: OperationRequest
    ): OperationResult {
        val privateKey = privateKeyOf(request.keyMaterial)!!
        val kem = KEM.getInstance(algorithm.jcaName, providerName)
        val sharedSecret = kem.newDecapsulator(privateKey).decapsulate(request.input).encoded
        return OperationResult(
            sharedSecret,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "sharedSecret" to hex(sharedSecret),
                "sharedSecretBytes" to sharedSecret.size.toString()
            )
        )
    }

    private fun publicKeyOf(material: KeyMaterial?): PublicKey? = when (material) {
        is KeyMaterial.PublicOnly -> decodePublic(material.publicKey.encoded)
        is KeyMaterial.Pair -> decodePublic(material.publicKey.encoded)
        else -> null
    }

    private fun privateKeyOf(material: KeyMaterial?): PrivateKey? = when (material) {
        is KeyMaterial.PrivateOnly -> decodePrivate(material.privateKey.bytes)
        is KeyMaterial.Pair -> decodePrivate(material.privateKey.bytes)
        else -> null
    }

    private fun decodePublic(encoded: ByteArray): PublicKey? =
        runCatching {
            converter.getPublicKey(SubjectPublicKeyInfo.getInstance(ASN1Primitive.fromByteArray(encoded)))
        }.getOrNull()

    private fun decodePrivate(encoded: ByteArray): PrivateKey? =
        runCatching {
            converter.getPrivateKey(PrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(encoded)))
        }.getOrNull()

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}
