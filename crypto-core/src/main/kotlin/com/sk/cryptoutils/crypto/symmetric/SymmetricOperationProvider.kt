package com.sk.cryptoutils.crypto.symmetric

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
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.paddings.BlockCipherPadding
import org.bouncycastle.crypto.paddings.ISO10126d2Padding
import org.bouncycastle.crypto.paddings.ISO7816d4Padding
import org.bouncycastle.crypto.paddings.PKCS7Padding
import org.bouncycastle.crypto.paddings.ZeroBytePadding

class SymmetricOperationProvider : OperationProvider {

    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    override val category: OperationCategory = OperationCategory.SYMMETRIC_CIPHER

    override fun algorithms(): List<AlgorithmDescriptor> = SymmetricAlgorithms.descriptors()

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()
        val algorithm = SymmetricAlgorithms.find(request.algorithmId)
        if (algorithm == null) {
            findings.add(ValidationFinding("algorithmId", "Unknown cipher '${request.algorithmId}'"))
            return findings
        }
        validateKey(algorithm, request, findings)
        validateTag(algorithm, request, findings)
        validateIv(algorithm, request, findings)
        validatePbe(algorithm, request, findings)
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
        val algorithm = SymmetricAlgorithms.find(request.algorithmId)!!
        return try {
            if (request.direction == OperationDirection.FORWARD) {
                encrypt(algorithm, request)
            } else {
                decrypt(algorithm, request)
            }
        } catch (error: InvalidCipherTextException) {
            integrityOrFailure(algorithm, error)
        } catch (error: Exception) {
            OperationResult(
                ByteArray(0),
                Outcome.FAILED,
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    private fun encrypt(algorithm: SymmetricAlgorithm, request: OperationRequest): OperationResult {
        val random = SecureRandomFactory.shared()
        val layout = layout(request)
        val passwordBased = request.keyMaterial is KeyMaterial.Password
        val generated = mutableListOf<String>()
        val salt = if (passwordBased) {
            request.parameters.bytesValue(SymmetricParameters.PBE_SALT)?.value
                ?: ByteArray(SymmetricParameters.PBE_SALT_BYTES).also {
                    random.nextBytes(it)
                    generated.add(DETAIL_SALT)
                }
        } else {
            null
        }
        val key = resolveKey(algorithm, request, salt)
        val iv = if (algorithm.ivRequired) {
            suppliedIv(request) ?: ByteArray(algorithm.ivLengthBytes).also {
                random.nextBytes(it)
                generated.add(DETAIL_IV)
            }
        } else {
            ByteArray(0)
        }
        val unit = SymmetricCipherFactory.create(algorithm.cipherTag, algorithm.modeTag, padding(algorithm, request))
        val tagBits = tagBits(algorithm, request)
        val body = SymmetricCipherRunner.process(unit, true, key, iv, tagBits, aad(request), request.input)
        val details = linkedMapOf<String, String>("algorithm" to algorithm.id)
        val output = ArrayList<Byte>()
        if (layout == SymmetricParameters.LAYOUT_PREPEND) {
            if (salt != null) output.addBytes(salt)
            if (algorithm.ivRequired) output.addBytes(iv)
        }
        output.addBytes(body)
        if (salt != null) details[DETAIL_SALT] = toHex(salt)
        if (algorithm.ivRequired) details[DETAIL_IV] = toHex(iv)
        if (generated.isNotEmpty()) details[DETAIL_GENERATED] = generated.joinToString(", ")
        details[DETAIL_LAYOUT] = layoutNote(algorithm, layout, salt != null)
        details["keyBits"] = (key.size * 8).toString()
        if (algorithm.authenticated) details["tagBits"] = tagBits.toString()
        return OperationResult(output.toByteArray(), Outcome.SUCCEEDED, details, warnings(algorithm, request))
    }

    private fun layoutNote(algorithm: SymmetricAlgorithm, layout: String, salted: Boolean): String {
        val body = if (algorithm.authenticated) "ciphertext || tag" else "ciphertext"
        val carried = listOfNotNull(if (salted) "salt" else null, if (algorithm.ivRequired) "IV" else null)
        if (carried.isEmpty()) return body
        return if (layout == SymmetricParameters.LAYOUT_PREPEND) {
            (carried + body).joinToString(" || ")
        } else {
            val verb = if (carried.size == 1) "is" else "are"
            "$body; the ${carried.joinToString(" and ")} $verb shown in Details and not included in the output"
        }
    }

    private fun decrypt(algorithm: SymmetricAlgorithm, request: OperationRequest): OperationResult {
        val layout = layout(request)
        val passwordBased = request.keyMaterial is KeyMaterial.Password
        val input = request.input
        var offset = 0
        val salt = if (passwordBased) {
            if (layout == SymmetricParameters.LAYOUT_PREPEND) {
                val value = input.copyOfRange(0, SymmetricParameters.PBE_SALT_BYTES)
                offset = SymmetricParameters.PBE_SALT_BYTES
                value
            } else {
                request.parameters.bytesValue(SymmetricParameters.PBE_SALT)!!.value
            }
        } else {
            null
        }
        val key = resolveKey(algorithm, request, salt)
        val iv = if (algorithm.ivRequired) {
            if (layout == SymmetricParameters.LAYOUT_PREPEND) {
                val value = input.copyOfRange(offset, offset + algorithm.ivLengthBytes)
                offset += algorithm.ivLengthBytes
                value
            } else {
                request.parameters.bytesValue(SymmetricParameters.IV)!!.value
            }
        } else {
            ByteArray(0)
        }
        val body = input.copyOfRange(offset, input.size)
        val unit = SymmetricCipherFactory.create(algorithm.cipherTag, algorithm.modeTag, padding(algorithm, request))
        val tagBits = tagBits(algorithm, request)
        val plain = SymmetricCipherRunner.process(unit, false, key, iv, tagBits, aad(request), body)
        val details = linkedMapOf<String, String>("algorithm" to algorithm.id, "keyBits" to (key.size * 8).toString())
        return OperationResult(plain, Outcome.SUCCEEDED, details, warnings(algorithm, request))
    }

    private fun resolveKey(
        algorithm: SymmetricAlgorithm,
        request: OperationRequest,
        salt: ByteArray?
    ): ByteArray =
        when (val material = request.keyMaterial) {
            is KeyMaterial.Password -> {
                val keyBits = keyBits(algorithm, request)
                val iterations = SymmetricParameters.iterationsOrDefault(
                    request.parameters.integerValue(SymmetricParameters.PBE_ITERATIONS)
                )
                val kdf = request.parameters.choiceValue(SymmetricParameters.PBE_KDF)
                    ?: SymmetricParameters.KDF_PBKDF2
                SymmetricParameters.deriveKey(kdf, material.secret.bytes, salt!!, iterations, keyBits / 8)
            }
            is KeyMaterial.Symmetric -> material.secret.bytes
            else -> throw IllegalArgumentException("A symmetric key or password is required")
        }

    private fun keyBits(algorithm: SymmetricAlgorithm, request: OperationRequest): Int =
        request.parameters.integerValue(SymmetricParameters.KEY_BITS)?.toInt() ?: algorithm.defaultKeyBits

    private fun tagBits(algorithm: SymmetricAlgorithm, request: OperationRequest): Int {
        if (!algorithm.authenticated) return 0
        return request.parameters.choiceValue(SymmetricParameters.TAG_BITS)?.toIntOrNull()
            ?: algorithm.defaultTagBits
    }

    private fun aad(request: OperationRequest): ByteArray? =
        request.additionalData ?: request.parameters.bytesValue(SymmetricParameters.AAD)?.value

    private fun layout(request: OperationRequest): String =
        request.parameters.choiceValue(SymmetricParameters.OUTPUT_LAYOUT)
            ?: SymmetricParameters.LAYOUT_PREPEND

    private fun suppliedIv(request: OperationRequest): ByteArray? =
        request.parameters.bytesValue(SymmetricParameters.IV)?.value

    private fun padding(algorithm: SymmetricAlgorithm, request: OperationRequest): BlockCipherPadding? {
        if (!algorithm.supportsPadding) return null
        return when (request.parameters.choiceValue(SymmetricParameters.PADDING)) {
            SymmetricParameters.PADDING_ISO10126 -> ISO10126d2Padding()
            SymmetricParameters.PADDING_ISO7816 -> ISO7816d4Padding()
            SymmetricParameters.PADDING_ZERO -> ZeroBytePadding()
            SymmetricParameters.PADDING_NONE -> null
            else -> PKCS7Padding()
        }
    }

    private fun warnings(algorithm: SymmetricAlgorithm, request: OperationRequest): List<String> {
        val warnings = mutableListOf<String>()
        if (algorithm.securityStatus != SecurityStatus.SECURE) {
            warnings.add(
                "${algorithm.displayName} is ${algorithm.securityStatus.name.lowercase()} " +
                    "and should be avoided for new systems"
            )
        }
        if (algorithm.nonceReuseSensitive &&
            request.direction == OperationDirection.FORWARD &&
            suppliedIv(request) != null
        ) {
            warnings.add(
                "A fixed IV or nonce with ${algorithm.displayName} risks nonce reuse " +
                    "and can destroy confidentiality and integrity"
            )
        }
        return warnings
    }

    private fun integrityOrFailure(
        algorithm: SymmetricAlgorithm,
        error: InvalidCipherTextException
    ): OperationResult {
        val integrity = algorithm.authenticated || algorithm.kind == CipherKind.WRAP
        val outcome = if (integrity) Outcome.INTEGRITY_FAILURE else Outcome.FAILED
        return OperationResult(
            ByteArray(0),
            outcome,
            details = mapOf("error" to (error.message ?: "Cipher text is not valid"))
        )
    }

    private fun validateKey(
        algorithm: SymmetricAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        when (val material = request.keyMaterial) {
            null -> findings.add(ValidationFinding("keyMaterial", "A key is required for ${algorithm.displayName}"))
            is KeyMaterial.Password -> {
                val keyBits = keyBits(algorithm, request)
                if (!algorithm.supportsKeyBits(keyBits)) {
                    findings.add(keyLengthFinding(algorithm, keyBits))
                }
            }
            is KeyMaterial.Symmetric -> {
                val keyBits = material.secret.bytes.size * 8
                if (!algorithm.supportsKeyBits(keyBits)) {
                    findings.add(keyLengthFinding(algorithm, keyBits))
                }
            }
            else -> findings.add(
                ValidationFinding("keyMaterial", "${algorithm.displayName} requires a symmetric key or password")
            )
        }
    }

    private fun keyLengthFinding(algorithm: SymmetricAlgorithm, keyBits: Int): ValidationFinding {
        val allowed =
            if (algorithm.keyBitLengths.isNotEmpty()) {
                algorithm.keyBitLengths.map { "$it bits" }
            } else {
                listOf("${algorithm.minimumKeyBits} to ${algorithm.maximumKeyBits} bits")
            }
        return ValidationFinding(
            "keyMaterial",
            "Key length $keyBits bits is not valid for ${algorithm.displayName}",
            allowed
        )
    }

    private fun validateTag(
        algorithm: SymmetricAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (!algorithm.authenticated) return
        val tagBits = tagBits(algorithm, request)
        if (tagBits !in algorithm.allowedTagBits) {
            findings.add(
                ValidationFinding(
                    SymmetricParameters.TAG_BITS,
                    "Tag length $tagBits bits is not valid for ${algorithm.displayName}",
                    algorithm.allowedTagBits.map { "$it bits" }
                )
            )
        }
    }

    private fun validateIv(
        algorithm: SymmetricAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (!algorithm.ivRequired) return
        val separate = layout(request) == SymmetricParameters.LAYOUT_SEPARATE
        val ivValue = request.parameters.bytesValue(SymmetricParameters.IV)?.value
        if (request.direction == OperationDirection.REVERSE && separate && ivValue == null) {
            findings.add(ValidationFinding(SymmetricParameters.IV, "An IV or nonce is required to decrypt"))
        }
        if (ivValue != null && ivValue.size != algorithm.ivLengthBytes) {
            findings.add(
                ValidationFinding(
                    SymmetricParameters.IV,
                    "IV or nonce must be ${algorithm.ivLengthBytes} bytes"
                )
            )
        }
    }

    private fun validatePbe(
        algorithm: SymmetricAlgorithm,
        request: OperationRequest,
        findings: MutableList<ValidationFinding>
    ) {
        if (request.keyMaterial !is KeyMaterial.Password) return
        if (request.direction == OperationDirection.REVERSE &&
            layout(request) == SymmetricParameters.LAYOUT_SEPARATE &&
            request.parameters.bytesValue(SymmetricParameters.PBE_SALT) == null
        ) {
            findings.add(ValidationFinding(SymmetricParameters.PBE_SALT, "A salt is required to derive the key"))
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (value in bytes) {
            builder.append(HEX[(value.toInt() ushr 4) and 0x0F])
            builder.append(HEX[value.toInt() and 0x0F])
        }
        return builder.toString()
    }

    private fun MutableList<Byte>.addBytes(source: ByteArray) {
        for (value in source) add(value)
    }

    companion object {
        const val DETAIL_IV = "iv"
        const val DETAIL_SALT = "salt"
        const val DETAIL_GENERATED = "generated"
        const val DETAIL_LAYOUT = "layout"
        private val HEX = "0123456789abcdef".toCharArray()
    }
}
