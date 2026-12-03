package com.sk.cryptoutils.crypto.signature

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.ECKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence

class SignatureOperationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.SIGNATURE

    override fun algorithms(): List<AlgorithmDescriptor> = SignatureAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = SignatureAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown signature algorithm '${request.algorithmId}'")
            )
            return findings
        }
        validateKeyPresence(request, findings)
        if (findings.isEmpty()) validateKeyType(algorithm, request, findings)
        validateSaltLength(algorithm, request, findings)
        validateEncoding(algorithm, request, findings)
        if (request.direction == OperationDirection.REVERSE && request.expectedValue == null) {
            findings.add(ValidationFinding("expectedValue", "A signature is required to verify"))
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
        val algorithm = SignatureAlgorithms.find(request.algorithmId)!!
        return try {
            if (request.direction == OperationDirection.FORWARD) {
                sign(algorithm, request)
            } else {
                verify(algorithm, request)
            }
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun sign(algorithm: SignatureAlgorithm, request: OperationRequest): OperationResult {
        val privateKey = decodePrivateKey(algorithm, request.keyMaterial!!)
        val signature = createSignature(algorithm, request)
        signature.initSign(privateKey, SecureRandomFactory.shared())
        signature.update(request.input)
        var produced = signature.sign()
        if (algorithm.family == SignatureFamily.ECDSA && encodingIsP1363(request)) {
            produced = derToP1363(produced, fieldSize(privateKey))
        }
        return OperationResult(
            produced,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "signatureBytes" to produced.size.toString()
            ),
            warnings = warningsFor(algorithm)
        )
    }

    private fun verify(algorithm: SignatureAlgorithm, request: OperationRequest): OperationResult {
        val publicKey = decodePublicKey(algorithm, request.keyMaterial!!)
        val signature = createSignature(algorithm, request)
        signature.initVerify(publicKey)
        signature.update(request.input)
        var candidate = request.expectedValue ?: ByteArray(0)
        if (algorithm.family == SignatureFamily.ECDSA && encodingIsP1363(request)) {
            candidate = p1363ToDer(candidate, fieldSize(publicKey))
        }
        val valid = signature.verify(candidate)
        return OperationResult(
            ByteArray(0),
            if (valid) Outcome.SUCCEEDED else Outcome.INTEGRITY_FAILURE,
            details = mapOf(
                "algorithm" to algorithm.id,
                "result" to if (valid) "Valid" else "Invalid"
            ),
            warnings = warningsFor(algorithm)
        )
    }

    private fun createSignature(
        algorithm: SignatureAlgorithm,
        request: OperationRequest
    ): Signature {
        val signature = Signature.getInstance(algorithm.signatureName, CryptoProviderRegistry.providerName)
        if (algorithm.family == SignatureFamily.RSA_PSS) {
            val digest = algorithm.digestName!!
            val saltLength = request.parameters.integerValue(SignatureAlgorithms.PARAM_SALT_LENGTH)?.toInt()
                ?: defaultSaltLength(digest)
            signature.setParameter(
                PSSParameterSpec(digest, "MGF1", mgfSpecFor(digest), saltLength, 1)
            )
        }
        return signature
    }

    private fun decodePrivateKey(
        algorithm: SignatureAlgorithm,
        material: KeyMaterial
    ): PrivateKey {
        val encoded = when (material) {
            is KeyMaterial.PrivateOnly -> material.privateKey.bytes
            is KeyMaterial.Pair -> material.privateKey.bytes
            is KeyMaterial.Certificate -> material.privateKey?.bytes
                ?: throw IllegalArgumentException("Signing requires a private key")
            else -> throw IllegalArgumentException("Signing requires a private key")
        }
        val factory = KeyFactory.getInstance(algorithm.keyFactoryName, CryptoProviderRegistry.providerName)
        return factory.generatePrivate(PKCS8EncodedKeySpec(encoded))
    }

    private fun decodePublicKey(
        algorithm: SignatureAlgorithm,
        material: KeyMaterial
    ): PublicKey = when (material) {
        is KeyMaterial.PublicOnly -> publicFromX509(algorithm, material.publicKey.encoded)
        is KeyMaterial.Pair -> publicFromX509(algorithm, material.publicKey.encoded)
        is KeyMaterial.Certificate -> publicFromCertificate(material.chain.first())
        else -> throw IllegalArgumentException("Verification requires a public key")
    }

    private fun publicFromX509(algorithm: SignatureAlgorithm, encoded: ByteArray): PublicKey {
        val factory = KeyFactory.getInstance(algorithm.keyFactoryName, CryptoProviderRegistry.providerName)
        return factory.generatePublic(X509EncodedKeySpec(encoded))
    }

    private fun publicFromCertificate(encoded: ByteArray): PublicKey {
        val factory = CertificateFactory.getInstance("X.509", CryptoProviderRegistry.providerName)
        val certificate = factory.generateCertificate(ByteArrayInputStream(encoded))
        return certificate.publicKey
    }

    private fun validateKeyType(
        algorithm: SignatureAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        val material = request.keyMaterial ?: return
        val fits = runCatching {
            if (request.direction == OperationDirection.FORWARD) decodePrivateKey(algorithm, material) else decodePublicKey(algorithm, material)
        }.isSuccess
        if (fits) return
        val actual = actualKeyType(material) ?: return
        if (actual.equals(algorithm.keyFactoryName, ignoreCase = true)) return
        findings.add(
            ValidationFinding(
                "keyMaterial",
                "${algorithm.displayName} needs ${article(algorithm.keyFactoryName)} ${algorithm.keyFactoryName} key, but the key is " +
                    "${article(actual)} $actual key. Load a matching key or pick an algorithm for ${article(actual)} $actual key."
            )
        )
    }

    private fun actualKeyType(material: KeyMaterial): String? {
        val converter = org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter().setProvider(CryptoProviderRegistry.providerName)
        fun private(bytes: ByteArray) = runCatching {
            converter.getPrivateKey(org.bouncycastle.asn1.pkcs.PrivateKeyInfo.getInstance(bytes)).algorithm
        }.getOrNull()
        fun public(bytes: ByteArray) = runCatching {
            converter.getPublicKey(org.bouncycastle.asn1.x509.SubjectPublicKeyInfo.getInstance(bytes)).algorithm
        }.getOrNull()
        val name = when (material) {
            is KeyMaterial.PrivateOnly -> private(material.privateKey.bytes)
            is KeyMaterial.Pair -> private(material.privateKey.bytes) ?: public(material.publicKey.encoded)
            is KeyMaterial.PublicOnly -> public(material.publicKey.encoded)
            is KeyMaterial.Certificate -> runCatching { publicFromCertificate(material.chain.first()).algorithm }.getOrNull()
            else -> null
        } ?: return null
        return if (name == "ECDSA") "EC" else name
    }

    private fun article(word: String): String = if (word.firstOrNull()?.uppercaseChar() in VOWEL_SOUNDS) "an" else "a"

    private fun validateKeyPresence(
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        val material = request.keyMaterial
        if (material == null) {
            findings.add(ValidationFinding("keyMaterial", "A key is required for signatures"))
            return
        }
        if (request.direction == OperationDirection.FORWARD) {
            val hasPrivate = when (material) {
                is KeyMaterial.PrivateOnly -> true
                is KeyMaterial.Pair -> true
                is KeyMaterial.Certificate -> material.privateKey != null
                else -> false
            }
            if (!hasPrivate) {
                findings.add(ValidationFinding("keyMaterial", "Signing requires a private key"))
            }
        } else {
            val hasPublic = when (material) {
                is KeyMaterial.PublicOnly -> true
                is KeyMaterial.Pair -> true
                is KeyMaterial.Certificate -> material.chain.isNotEmpty()
                else -> false
            }
            if (!hasPublic) {
                findings.add(ValidationFinding("keyMaterial", "Verification requires a public key"))
            }
        }
    }

    private fun validateSaltLength(
        algorithm: SignatureAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (algorithm.family != SignatureFamily.RSA_PSS) {
            return
        }
        val salt = request.parameters.integerValue(SignatureAlgorithms.PARAM_SALT_LENGTH) ?: return
        if (salt < 0 || salt > 512) {
            findings.add(
                ValidationFinding(
                    SignatureAlgorithms.PARAM_SALT_LENGTH,
                    "Salt length must be between 0 and 512 bytes"
                )
            )
        }
    }

    private fun validateEncoding(
        algorithm: SignatureAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (algorithm.family != SignatureFamily.ECDSA) {
            return
        }
        val encoding = request.parameters.choiceValue(SignatureAlgorithms.PARAM_ENCODING) ?: return
        val allowed = listOf(SignatureAlgorithms.ENCODING_DER, SignatureAlgorithms.ENCODING_P1363)
        if (encoding !in allowed) {
            findings.add(
                ValidationFinding(
                    SignatureAlgorithms.PARAM_ENCODING,
                    "Encoding must be DER or P1363",
                    allowed
                )
            )
        }
    }

    private fun encodingIsP1363(request: OperationRequest): Boolean =
        request.parameters.choiceValue(SignatureAlgorithms.PARAM_ENCODING) ==
            SignatureAlgorithms.ENCODING_P1363

    private fun fieldSize(key: Any): Int {
        val ecKey = key as ECKey
        val bits = ecKey.params.order.bitLength()
        return (bits + 7) / 8
    }

    private fun derToP1363(der: ByteArray, fieldSize: Int): ByteArray {
        val sequence = ASN1Sequence.getInstance(der)
        val r = (sequence.getObjectAt(0) as ASN1Integer).value
        val s = (sequence.getObjectAt(1) as ASN1Integer).value
        val output = ByteArray(fieldSize * 2)
        toFixedWidth(r, fieldSize).copyInto(output, 0)
        toFixedWidth(s, fieldSize).copyInto(output, fieldSize)
        return output
    }

    private fun p1363ToDer(signature: ByteArray, fieldSize: Int): ByteArray {
        require(signature.size == fieldSize * 2) {
            "P1363 signature must be ${fieldSize * 2} bytes"
        }
        val r = BigInteger(1, signature.copyOfRange(0, fieldSize))
        val s = BigInteger(1, signature.copyOfRange(fieldSize, fieldSize * 2))
        val vector = ASN1EncodableVector()
        vector.add(ASN1Integer(r))
        vector.add(ASN1Integer(s))
        return DERSequence(vector).getEncoded("DER")
    }

    private fun toFixedWidth(value: BigInteger, width: Int): ByteArray {
        val raw = value.toByteArray()
        if (raw.size == width) {
            return raw
        }
        val result = ByteArray(width)
        if (raw.size > width) {
            raw.copyInto(result, 0, raw.size - width, raw.size)
        } else {
            raw.copyInto(result, width - raw.size, 0, raw.size)
        }
        return result
    }

    private fun defaultSaltLength(digest: String): Int = when (digest) {
        "SHA-256" -> 32
        "SHA-384" -> 48
        "SHA-512" -> 64
        else -> 32
    }

    private fun mgfSpecFor(digest: String): MGF1ParameterSpec = when (digest) {
        "SHA-256" -> MGF1ParameterSpec.SHA256
        "SHA-384" -> MGF1ParameterSpec.SHA384
        "SHA-512" -> MGF1ParameterSpec.SHA512
        else -> MGF1ParameterSpec.SHA256
    }

    private fun warningsFor(algorithm: SignatureAlgorithm): List<String> =
        if (algorithm.securityStatus == SecurityStatus.SECURE) {
            emptyList()
        } else {
            listOf(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }
}

private val VOWEL_SOUNDS = setOf('A', 'E', 'F', 'H', 'I', 'L', 'M', 'N', 'O', 'R', 'S', 'X')
