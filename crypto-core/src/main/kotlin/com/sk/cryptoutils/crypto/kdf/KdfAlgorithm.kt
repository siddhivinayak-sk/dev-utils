package com.sk.cryptoutils.crypto.kdf

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA384Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

internal class KdfAlgorithm(
    val id: String,
    val displayName: String,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val maxOutputBytes: Int,
    val parameterSchema: ParameterSchema,
    val saltRequired: Boolean,
    val derive: (ByteArray, ParameterValues) -> ByteArray
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.KDF,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = parameterSchema,
            supportsDirection = false
        )
}

internal object KdfAlgorithms {

    const val PARAM_SALT = "salt"
    const val PARAM_INFO = "info"
    const val PARAM_OUTPUT_LENGTH = "outputLength"
    const val PARAM_ITERATIONS = "iterations"

    const val GENERATED_SALT_BYTES = 16
    private const val DEFAULT_OUTPUT_BYTES = 32
    private const val DEFAULT_ITERATIONS = 600000L
    private const val PBKDF2_MAX_OUTPUT_BYTES = 1024

    val all: List<KdfAlgorithm> = buildList {
        add(hkdf("HKDF-SHA256", "HKDF with SHA-256", SecurityStatus.SECURE) { SHA256Digest() })
        add(hkdf("HKDF-SHA384", "HKDF with SHA-384", SecurityStatus.SECURE) { SHA384Digest() })
        add(hkdf("HKDF-SHA512", "HKDF with SHA-512", SecurityStatus.SECURE) { SHA512Digest() })
        add(pbkdf2("PBKDF2-HMAC-SHA1", "PBKDF2 with HMAC-SHA1", SecurityStatus.LEGACY) { SHA1Digest() })
        add(pbkdf2("PBKDF2-HMAC-SHA256", "PBKDF2 with HMAC-SHA256", SecurityStatus.SECURE) { SHA256Digest() })
        add(pbkdf2("PBKDF2-HMAC-SHA512", "PBKDF2 with HMAC-SHA512", SecurityStatus.SECURE) { SHA512Digest() })
    }

    private val byId: Map<String, KdfAlgorithm> = all.associateBy { it.id }

    fun find(id: String): KdfAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    private fun outputLengthOrDefault(parameters: ParameterValues): Int =
        parameters.integerValue(PARAM_OUTPUT_LENGTH)?.toInt() ?: DEFAULT_OUTPUT_BYTES

    private fun saltBytes(parameters: ParameterValues): ByteArray? =
        parameters.bytesValue(PARAM_SALT)?.value

    private fun infoBytes(parameters: ParameterValues): ByteArray =
        parameters.bytesValue(PARAM_INFO)?.value ?: ByteArray(0)

    private fun hkdf(
        id: String,
        displayName: String,
        securityStatus: SecurityStatus,
        digestSupplier: () -> Digest
    ): KdfAlgorithm {
        val maxOutputBytes = 255 * digestSupplier().digestSize
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_SALT,
                    "Salt",
                    ParameterKind.BYTES,
                    false,
                    description = "Optional salt, a non-secret random value"
                ),
                ParameterDefinition(
                    PARAM_INFO,
                    "Info",
                    ParameterKind.BYTES,
                    false,
                    description = "Optional context and application specific information"
                ),
                ParameterDefinition(
                    PARAM_OUTPUT_LENGTH,
                    "Output length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(DEFAULT_OUTPUT_BYTES.toLong()),
                    minimum = 1,
                    maximum = maxOutputBytes.toLong(),
                    description = "Derived key length in bytes"
                )
            )
        )
        return KdfAlgorithm(
            id,
            displayName,
            "RFC 5869",
            securityStatus,
            maxOutputBytes,
            schema,
            false
        ) { ikm, parameters ->
            val length = outputLengthOrDefault(parameters)
            val generator = HKDFBytesGenerator(digestSupplier())
            generator.init(HKDFParameters(ikm, saltBytes(parameters), infoBytes(parameters)))
            val output = ByteArray(length)
            generator.generateBytes(output, 0, length)
            output
        }
    }

    private fun pbkdf2(
        id: String,
        displayName: String,
        securityStatus: SecurityStatus,
        digestSupplier: () -> Digest
    ): KdfAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_SALT,
                    "Salt",
                    ParameterKind.BYTES,
                    false,
                    description = "Salt, a non-secret random value generated when left empty"
                ),
                ParameterDefinition(
                    PARAM_ITERATIONS,
                    "Iterations",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(DEFAULT_ITERATIONS),
                    minimum = 1,
                    description = "Number of hashing iterations"
                ),
                ParameterDefinition(
                    PARAM_OUTPUT_LENGTH,
                    "Output length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(DEFAULT_OUTPUT_BYTES.toLong()),
                    minimum = 1,
                    maximum = PBKDF2_MAX_OUTPUT_BYTES.toLong(),
                    description = "Derived key length in bytes"
                )
            )
        )
        return KdfAlgorithm(
            id,
            displayName,
            "RFC 8018",
            securityStatus,
            PBKDF2_MAX_OUTPUT_BYTES,
            schema,
            true
        ) { password, parameters ->
            val salt = saltBytes(parameters) ?: ByteArray(0)
            val iterations = parameters.integerValue(PARAM_ITERATIONS)?.toInt() ?: DEFAULT_ITERATIONS.toInt()
            val length = outputLengthOrDefault(parameters)
            val generator = PKCS5S2ParametersGenerator(digestSupplier())
            generator.init(password, salt, iterations)
            (generator.generateDerivedParameters(length * 8) as KeyParameter).key
        }
    }
}
