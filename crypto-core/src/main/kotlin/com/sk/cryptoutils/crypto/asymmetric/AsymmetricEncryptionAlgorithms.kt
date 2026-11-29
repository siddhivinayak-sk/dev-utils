package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus

internal enum class AsymmetricScheme { RSA_OAEP, RSA_PKCS1, ECIES, RSA_OAEP_HYBRID }

internal class AsymmetricEncryptionAlgorithm(
    val id: String,
    val displayName: String,
    val scheme: AsymmetricScheme,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val keyRequirement: KeyRequirement,
    val parameterSchema: ParameterSchema
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.ASYMMETRIC_CIPHER,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = keyRequirement,
            parameterSchema = parameterSchema,
            supportsDirection = true
        )
}

internal object AsymmetricEncryptionAlgorithms {

    const val PARAM_HASH = "hash"
    const val PARAM_MGF_HASH = "mgfHash"
    const val PARAM_LABEL = "label"

    val supportedHashes = listOf("SHA-1", "SHA-256", "SHA-384", "SHA-512")
    val eciesCurves = listOf("P-256", "P-384", "secp256k1", "P-521")

    private const val RSA_MINIMUM_BITS = 2048

    private fun rsaKey(): KeyRequirement =
        KeyRequirement(KeyKind.RSA, true, minimumBitLength = RSA_MINIMUM_BITS)

    private fun ecKey(): KeyRequirement =
        KeyRequirement(KeyKind.EC, true, allowedCurves = eciesCurves)

    private fun oaepSchema(): ParameterSchema =
        ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_HASH,
                    "OAEP hash",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("SHA-256"),
                    choices = supportedHashes,
                    description = "Digest used by OAEP"
                ),
                ParameterDefinition(
                    PARAM_MGF_HASH,
                    "MGF1 hash",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("SHA-256"),
                    choices = supportedHashes,
                    description = "Digest used by the mask generation function"
                ),
                ParameterDefinition(
                    PARAM_LABEL,
                    "OAEP label",
                    ParameterKind.BYTES,
                    false,
                    description = "Optional OAEP label applied to both parties"
                )
            )
        )

    val all: List<AsymmetricEncryptionAlgorithm> = buildList {
        add(
            AsymmetricEncryptionAlgorithm(
                "RSA-OAEP",
                "RSA-OAEP",
                AsymmetricScheme.RSA_OAEP,
                "RFC 8017",
                SecurityStatus.SECURE,
                rsaKey(),
                oaepSchema()
            )
        )
        add(
            AsymmetricEncryptionAlgorithm(
                "RSA-OAEP-HYBRID",
                "Hybrid AES-256-GCM under RSA-OAEP",
                AsymmetricScheme.RSA_OAEP_HYBRID,
                "RFC 8017, NIST SP 800-38D",
                SecurityStatus.SECURE,
                rsaKey(),
                oaepSchema()
            )
        )
        add(
            AsymmetricEncryptionAlgorithm(
                "ECIES",
                "ECIES",
                AsymmetricScheme.ECIES,
                "SEC 1, IEEE 1363a",
                SecurityStatus.SECURE,
                ecKey(),
                ParameterSchema.EMPTY
            )
        )
        add(
            AsymmetricEncryptionAlgorithm(
                "RSA-PKCS1",
                "RSA PKCS#1 v1.5",
                AsymmetricScheme.RSA_PKCS1,
                "RFC 8017",
                SecurityStatus.INSECURE,
                rsaKey(),
                ParameterSchema.EMPTY
            )
        )
    }

    private val byId: Map<String, AsymmetricEncryptionAlgorithm> = all.associateBy { it.id }

    fun find(id: String): AsymmetricEncryptionAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    fun hashLengthBytes(hash: String): Int = when (hash) {
        "SHA-1" -> 20
        "SHA-256" -> 32
        "SHA-384" -> 48
        "SHA-512" -> 64
        else -> throw IllegalArgumentException("Unsupported OAEP hash $hash")
    }
}
