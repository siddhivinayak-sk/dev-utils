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

internal enum class AgreementScheme { ECDH, XDH }

internal class KeyAgreementAlgorithm(
    val id: String,
    val displayName: String,
    val scheme: AgreementScheme,
    val jcaName: String,
    val keyKind: KeyKind,
    val standardReference: String,
    val keyRequirement: KeyRequirement,
    val parameterSchema: ParameterSchema
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.KEY_AGREEMENT,
            standardReference = standardReference,
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = keyRequirement,
            parameterSchema = parameterSchema,
            supportsDirection = false
        )
}

internal object KeyAgreementAlgorithms {

    const val PARAM_PEER_PUBLIC_KEY = "peerPublicKey"
    const val PARAM_DERIVE_KEY = "deriveKey"
    const val PARAM_HKDF_HASH = "hkdfHash"
    const val PARAM_HKDF_SALT = "hkdfSalt"
    const val PARAM_HKDF_INFO = "hkdfInfo"
    const val PARAM_HKDF_LENGTH = "hkdfLength"

    val hkdfHashes = listOf("SHA-256", "SHA-384", "SHA-512")
    val ecdhCurves = listOf("P-256", "P-384", "P-521", "secp256k1")

    private const val DEFAULT_DERIVED_BYTES = 32L
    private const val MAX_DERIVED_BYTES = 1024L

    private fun agreementSchema(): ParameterSchema =
        ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_PEER_PUBLIC_KEY,
                    "Peer public key",
                    ParameterKind.BYTES,
                    true,
                    description = "The other party public key in SubjectPublicKeyInfo form"
                ),
                ParameterDefinition(
                    PARAM_DERIVE_KEY,
                    "Derive key with HKDF",
                    ParameterKind.BOOLEAN,
                    false,
                    ParameterValue.Bool(false),
                    description = "Run HKDF over the shared secret to produce a key"
                ),
                ParameterDefinition(
                    PARAM_HKDF_HASH,
                    "HKDF hash",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("SHA-256"),
                    choices = hkdfHashes,
                    description = "Digest used by the HKDF derivation"
                ),
                ParameterDefinition(
                    PARAM_HKDF_SALT,
                    "HKDF salt",
                    ParameterKind.BYTES,
                    false,
                    description = "Optional salt for the HKDF derivation"
                ),
                ParameterDefinition(
                    PARAM_HKDF_INFO,
                    "HKDF info",
                    ParameterKind.BYTES,
                    false,
                    description = "Optional context for the HKDF derivation"
                ),
                ParameterDefinition(
                    PARAM_HKDF_LENGTH,
                    "Derived key length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(DEFAULT_DERIVED_BYTES),
                    minimum = 1,
                    maximum = MAX_DERIVED_BYTES,
                    description = "Length of the HKDF-derived key in bytes"
                )
            )
        )

    private fun ecdhKey(): KeyRequirement =
        KeyRequirement(KeyKind.EC, true, allowedCurves = ecdhCurves)

    private fun montgomeryKey(): KeyRequirement =
        KeyRequirement(KeyKind.MONTGOMERY, true)

    val all: List<KeyAgreementAlgorithm> = buildList {
        add(
            KeyAgreementAlgorithm(
                "ECDH",
                "ECDH",
                AgreementScheme.ECDH,
                "ECDH",
                KeyKind.EC,
                "NIST SP 800-56A, SEC 1",
                ecdhKey(),
                agreementSchema()
            )
        )
        add(
            KeyAgreementAlgorithm(
                "X25519",
                "X25519",
                AgreementScheme.XDH,
                "X25519",
                KeyKind.MONTGOMERY,
                "RFC 7748",
                montgomeryKey(),
                agreementSchema()
            )
        )
        add(
            KeyAgreementAlgorithm(
                "X448",
                "X448",
                AgreementScheme.XDH,
                "X448",
                KeyKind.MONTGOMERY,
                "RFC 7748",
                montgomeryKey(),
                agreementSchema()
            )
        )
    }

    private val byId: Map<String, KeyAgreementAlgorithm> = all.associateBy { it.id }

    fun find(id: String): KeyAgreementAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }
}
