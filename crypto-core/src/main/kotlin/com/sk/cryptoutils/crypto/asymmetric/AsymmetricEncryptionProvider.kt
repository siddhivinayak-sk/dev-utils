package com.sk.cryptoutils.crypto.asymmetric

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
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

class AsymmetricEncryptionProvider(
    private val secureRandom: SecureRandom = SecureRandomFactory.shared()
) : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val providerName = CryptoProviderRegistry.providerName
    private val converter = JcaPEMKeyConverter().setProvider(providerName)
    private val certificateFactory = CertificateFactory.getInstance("X.509")

    override val category: OperationCategory = OperationCategory.ASYMMETRIC_CIPHER

    override fun algorithms(): List<AlgorithmDescriptor> = AsymmetricEncryptionAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = AsymmetricEncryptionAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(
                ValidationFinding("algorithmId", "Unknown asymmetric algorithm '${request.algorithmId}'")
            )
            return findings
        }
        if (request.direction == OperationDirection.FORWARD) {
            validateEncryption(algorithm, request, findings)
        } else {
            validateDecryption(algorithm, request, findings)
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
        val algorithm = AsymmetricEncryptionAlgorithms.find(request.algorithmId)!!
        if (request.cancellation.cancelled) {
            return OperationResult(ByteArray(0), Outcome.CANCELLED)
        }
        return try {
            val result = if (request.direction == OperationDirection.FORWARD) {
                encrypt(algorithm, request)
            } else {
                decrypt(algorithm, request)
            }
            request.progress.report(100)
            result
        } catch (integrity: javax.crypto.AEADBadTagException) {
            integrityFailure(integrity)
        } catch (badBlock: javax.crypto.BadPaddingException) {
            integrityFailure(badBlock)
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun encrypt(
        algorithm: AsymmetricEncryptionAlgorithm,
        request: OperationRequest
    ): OperationResult {
        val publicKey = publicKeyOf(request.keyMaterial)!!
        val warnings = warningsFor(algorithm, publicKey)
        return when (algorithm.scheme) {
            AsymmetricScheme.RSA_OAEP ->
                succeeded(rsaOaepEncrypt(publicKey, request.input, request.parameters), algorithm, warnings)

            AsymmetricScheme.RSA_PKCS1 ->
                succeeded(rsaPkcs1Encrypt(publicKey, request.input), algorithm, warnings)

            AsymmetricScheme.ECIES ->
                succeeded(eciesEncrypt(publicKey, request.input), algorithm, warnings)

            AsymmetricScheme.RSA_OAEP_HYBRID ->
                succeeded(
                    hybridEncrypt(publicKey, request.input, request.additionalData, request.parameters),
                    algorithm,
                    warnings
                )
        }
    }

    private fun decrypt(
        algorithm: AsymmetricEncryptionAlgorithm,
        request: OperationRequest
    ): OperationResult {
        val privateKey = privateKeyOf(request.keyMaterial)!!
        val warnings = warningsFor(algorithm, privateKey)
        return when (algorithm.scheme) {
            AsymmetricScheme.RSA_OAEP ->
                succeeded(rsaOaepDecrypt(privateKey, request.input, request.parameters), algorithm, warnings)

            AsymmetricScheme.RSA_PKCS1 ->
                succeeded(rsaPkcs1Decrypt(privateKey, request.input), algorithm, warnings)

            AsymmetricScheme.ECIES ->
                succeeded(eciesDecrypt(privateKey, request.input), algorithm, warnings)

            AsymmetricScheme.RSA_OAEP_HYBRID ->
                succeeded(
                    hybridDecrypt(privateKey, request.input, request.additionalData, request.parameters),
                    algorithm,
                    warnings
                )
        }
    }

    private fun rsaOaepEncrypt(
        publicKey: PublicKey,
        input: ByteArray,
        parameters: ParameterValues
    ): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding", providerName)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepSpec(parameters))
        return cipher.doFinal(input)
    }

    private fun rsaOaepDecrypt(
        privateKey: PrivateKey,
        input: ByteArray,
        parameters: ParameterValues
    ): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding", providerName)
        cipher.init(Cipher.DECRYPT_MODE, privateKey, oaepSpec(parameters))
        return cipher.doFinal(input)
    }

    private fun rsaPkcs1Encrypt(publicKey: PublicKey, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding", providerName)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, secureRandom)
        return cipher.doFinal(input)
    }

    private fun rsaPkcs1Decrypt(privateKey: PrivateKey, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding", providerName)
        cipher.init(Cipher.DECRYPT_MODE, privateKey)
        return cipher.doFinal(input)
    }

    private fun eciesEncrypt(publicKey: PublicKey, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("ECIES", providerName)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, secureRandom)
        return cipher.doFinal(input)
    }

    private fun eciesDecrypt(privateKey: PrivateKey, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("ECIES", providerName)
        cipher.init(Cipher.DECRYPT_MODE, privateKey)
        return cipher.doFinal(input)
    }

    private fun hybridEncrypt(
        publicKey: PublicKey,
        input: ByteArray,
        additionalData: ByteArray?,
        parameters: ParameterValues
    ): ByteArray {
        val dataKey = ByteArray(32)
        secureRandom.nextBytes(dataKey)
        val nonce = ByteArray(12)
        secureRandom.nextBytes(nonce)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding", providerName)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(128, nonce))
            if (additionalData != null) {
                cipher.updateAAD(additionalData)
            }
            val ciphertext = cipher.doFinal(input)
            val encryptedKey = rsaOaepEncrypt(publicKey, dataKey, parameters)
            val buffer = ByteBuffer.allocate(4 + encryptedKey.size + nonce.size + ciphertext.size)
            buffer.putInt(encryptedKey.size)
            buffer.put(encryptedKey)
            buffer.put(nonce)
            buffer.put(ciphertext)
            return buffer.array()
        } finally {
            dataKey.fill(0)
        }
    }

    private fun hybridDecrypt(
        privateKey: PrivateKey,
        input: ByteArray,
        additionalData: ByteArray?,
        parameters: ParameterValues
    ): ByteArray {
        val buffer = ByteBuffer.wrap(input)
        val encryptedKeyLength = buffer.getInt()
        require(encryptedKeyLength in 1..input.size) { "Malformed hybrid payload" }
        val encryptedKey = ByteArray(encryptedKeyLength)
        buffer.get(encryptedKey)
        val nonce = ByteArray(12)
        buffer.get(nonce)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)
        val dataKey = rsaOaepDecrypt(privateKey, encryptedKey, parameters)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding", providerName)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(128, nonce))
            if (additionalData != null) {
                cipher.updateAAD(additionalData)
            }
            return cipher.doFinal(ciphertext)
        } finally {
            dataKey.fill(0)
        }
    }

    private fun oaepSpec(parameters: ParameterValues): OAEPParameterSpec {
        val hash = parameters.choiceValue(AsymmetricEncryptionAlgorithms.PARAM_HASH) ?: "SHA-256"
        val mgfHash = parameters.choiceValue(AsymmetricEncryptionAlgorithms.PARAM_MGF_HASH) ?: hash
        val label = parameters.bytesValue(AsymmetricEncryptionAlgorithms.PARAM_LABEL)?.value ?: ByteArray(0)
        val source = if (label.isEmpty()) PSource.PSpecified.DEFAULT else PSource.PSpecified(label)
        return OAEPParameterSpec(hash, "MGF1", MGF1ParameterSpec(mgfHash), source)
    }

    private fun validateEncryption(
        algorithm: AsymmetricEncryptionAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        val publicKey = publicKeyOf(request.keyMaterial)
        if (publicKey == null) {
            findings.add(
                ValidationFinding(
                    "keyMaterial",
                    "A public key is required to encrypt with ${algorithm.displayName}"
                )
            )
            return
        }
        if (!keyMatchesScheme(algorithm, publicKey.algorithm)) {
            findings.add(keyKindFinding(algorithm, publicKey.algorithm))
            return
        }
        validateParameters(algorithm, request.parameters, findings)
        validatePlaintextSize(algorithm, publicKey, request.parameters, request.input, findings)
    }

    private fun validateDecryption(
        algorithm: AsymmetricEncryptionAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        val privateKey = privateKeyOf(request.keyMaterial)
        if (privateKey == null) {
            findings.add(
                ValidationFinding(
                    "keyMaterial",
                    "A private key is required to decrypt with ${algorithm.displayName}"
                )
            )
            return
        }
        if (!keyMatchesScheme(algorithm, privateKey.algorithm)) {
            findings.add(keyKindFinding(algorithm, privateKey.algorithm))
            return
        }
        validateParameters(algorithm, request.parameters, findings)
    }

    private fun validatePlaintextSize(
        algorithm: AsymmetricEncryptionAlgorithm,
        publicKey: PublicKey,
        parameters: ParameterValues,
        input: ByteArray,
        findings: MutableList<ValidationFinding>
    ) {
        val maximum = when (algorithm.scheme) {
            AsymmetricScheme.RSA_OAEP -> rsaOaepMaxPlaintext(publicKey, configuredHash(parameters))
            AsymmetricScheme.RSA_PKCS1 -> rsaModulusBytes(publicKey) - 11
            else -> return
        }
        if (input.size > maximum) {
            findings.add(
                ValidationFinding(
                    "input",
                    "Input of ${input.size} bytes exceeds the ${algorithm.displayName} limit of " +
                        "$maximum bytes; use RSA-OAEP-HYBRID for larger inputs"
                )
            )
        }
    }

    private fun configuredHash(parameters: ParameterValues): String =
        parameters.choiceValue(AsymmetricEncryptionAlgorithms.PARAM_HASH) ?: "SHA-256"

    private fun rsaOaepMaxPlaintext(publicKey: PublicKey, hash: String): Int {
        val modulusBytes = rsaModulusBytes(publicKey)
        val hashLength = AsymmetricEncryptionAlgorithms.hashLengthBytes(hash)
        return modulusBytes - 2 * hashLength - 2
    }

    private fun rsaModulusBytes(publicKey: PublicKey): Int {
        val modulus = (publicKey as RSAKey).modulus
        return (modulus.bitLength() + 7) / 8
    }

    private fun validateParameters(
        algorithm: AsymmetricEncryptionAlgorithm,
        parameters: ParameterValues,
        findings: MutableList<ValidationFinding>
    ) {
        for (definition in algorithm.parameterSchema.definitions) {
            val value = parameters[definition.name] ?: continue
            if (definition.choices.isNotEmpty()) {
                val choice = parameters.choiceValue(definition.name)
                if (choice != null && choice !in definition.choices) {
                    findings.add(
                        ValidationFinding(
                            definition.name,
                            "${definition.displayName} must be one of the supported values",
                            definition.choices
                        )
                    )
                }
            }
        }
    }

    private fun keyMatchesScheme(algorithm: AsymmetricEncryptionAlgorithm, keyAlgorithm: String): Boolean {
        val upper = keyAlgorithm.uppercase()
        return when (algorithm.scheme) {
            AsymmetricScheme.ECIES -> upper.contains("EC")
            else -> upper.contains("RSA")
        }
    }

    private fun keyKindFinding(
        algorithm: AsymmetricEncryptionAlgorithm,
        keyAlgorithm: String
    ): ValidationFinding {
        val expected = if (algorithm.scheme == AsymmetricScheme.ECIES) "EC" else "RSA"
        return ValidationFinding(
            "keyMaterial",
            "${algorithm.displayName} expects an $expected key but found $keyAlgorithm"
        )
    }

    private fun warningsFor(
        algorithm: AsymmetricEncryptionAlgorithm,
        key: java.security.Key
    ): List<String> {
        val warnings = mutableListOf<String>()
        if (algorithm.securityStatus != SecurityStatus.SECURE) {
            warnings.add(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }
        if (key is RSAKey && key.modulus.bitLength() < 2048) {
            warnings.add("RSA keys shorter than 2048 bits are insecure")
        }
        return warnings
    }

    private fun succeeded(
        output: ByteArray,
        algorithm: AsymmetricEncryptionAlgorithm,
        warnings: List<String>
    ): OperationResult =
        OperationResult(
            output,
            Outcome.SUCCEEDED,
            details = mapOf(
                "algorithm" to algorithm.id,
                "outputBytes" to output.size.toString()
            ),
            warnings = warnings
        )

    private fun integrityFailure(error: Exception): OperationResult =
        OperationResult(
            ByteArray(0),
            Outcome.INTEGRITY_FAILURE,
            details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
        )

    private fun publicKeyOf(material: KeyMaterial?): PublicKey? = when (material) {
        is KeyMaterial.PublicOnly -> decodePublic(material.publicKey.encoded)
        is KeyMaterial.Pair -> decodePublic(material.publicKey.encoded)
        is KeyMaterial.Certificate -> certificatePublic(material.chain.first())
        else -> null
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
        }.getOrNull()

    private fun decodePrivate(encoded: ByteArray): PrivateKey? =
        runCatching {
            converter.getPrivateKey(PrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(encoded)))
        }.getOrNull()

    private fun certificatePublic(der: ByteArray): PublicKey? =
        runCatching {
            certificateFactory.generateCertificate(ByteArrayInputStream(der)).publicKey
        }.getOrNull()
}
