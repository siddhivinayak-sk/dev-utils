package com.sk.cryptoutils.crypto.signature

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus

internal enum class SignatureFamily { RSA_PKCS1, RSA_PSS, ECDSA, EDDSA, ML_DSA, SLH_DSA }

internal class SignatureAlgorithm(
    val id: String,
    val displayName: String,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val keyRequirement: KeyRequirement,
    val parameterSchema: ParameterSchema,
    val family: SignatureFamily,
    val keyFactoryName: String,
    val signatureName: String,
    val digestName: String? = null
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.SIGNATURE,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = keyRequirement,
            parameterSchema = parameterSchema,
            supportsDirection = true
        )
}

internal object SignatureAlgorithms {

    const val PARAM_SALT_LENGTH = "saltLength"
    const val PARAM_ENCODING = "encoding"
    const val ENCODING_DER = "DER"
    const val ENCODING_P1363 = "P1363"

    private val ecCurves = listOf("P-256", "P-384", "P-521", "secp256k1")

    private val rsaKey = KeyRequirement(KeyKind.RSA, true)
    private val ecKey = KeyRequirement(KeyKind.EC, true, allowedCurves = ecCurves)
    private val edwardsKey = KeyRequirement(KeyKind.EDWARDS, true)
    private val mlDsaKey = KeyRequirement(KeyKind.ML_DSA, true)
    private val slhDsaKey = KeyRequirement(KeyKind.SLH_DSA, true)

    private val slhDsaParameterSets = listOf(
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

    val all: List<SignatureAlgorithm> = buildList {
        add(rsaPkcs1("SHA256withRSA", "RSA PKCS#1 v1.5 (SHA-256)", SecurityStatus.SECURE))
        add(rsaPkcs1("SHA384withRSA", "RSA PKCS#1 v1.5 (SHA-384)", SecurityStatus.SECURE))
        add(rsaPkcs1("SHA512withRSA", "RSA PKCS#1 v1.5 (SHA-512)", SecurityStatus.SECURE))
        add(rsaPkcs1("SHA1withRSA", "RSA PKCS#1 v1.5 (SHA-1)", SecurityStatus.LEGACY))
        add(rsaPss("RSASSA-PSS-SHA256", "RSASSA-PSS (SHA-256)", "SHA-256", 32))
        add(rsaPss("RSASSA-PSS-SHA384", "RSASSA-PSS (SHA-384)", "SHA-384", 48))
        add(rsaPss("RSASSA-PSS-SHA512", "RSASSA-PSS (SHA-512)", "SHA-512", 64))
        add(ecdsa("SHA256withECDSA", "ECDSA (SHA-256)", SecurityStatus.SECURE))
        add(ecdsa("SHA384withECDSA", "ECDSA (SHA-384)", SecurityStatus.SECURE))
        add(ecdsa("SHA512withECDSA", "ECDSA (SHA-512)", SecurityStatus.SECURE))
        add(ecdsa("SHA1withECDSA", "ECDSA (SHA-1)", SecurityStatus.LEGACY))
        add(eddsa("Ed25519", "Ed25519", "RFC 8032"))
        add(eddsa("Ed448", "Ed448", "RFC 8032"))
        add(mlDsa("ML-DSA-44"))
        add(mlDsa("ML-DSA-65"))
        add(mlDsa("ML-DSA-87"))
        for (set in slhDsaParameterSets) {
            add(slhDsa(set))
        }
    }

    private val byId: Map<String, SignatureAlgorithm> = all.associateBy { it.id }

    fun find(id: String): SignatureAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    private fun rsaPkcs1(
        id: String,
        displayName: String,
        securityStatus: SecurityStatus
    ): SignatureAlgorithm =
        SignatureAlgorithm(
            id,
            displayName,
            "RFC 8017",
            securityStatus,
            rsaKey,
            ParameterSchema.EMPTY,
            SignatureFamily.RSA_PKCS1,
            "RSA",
            id
        )

    private fun rsaPss(
        id: String,
        displayName: String,
        digestName: String,
        defaultSalt: Int
    ): SignatureAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_SALT_LENGTH,
                    "Salt length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(defaultSalt.toLong()),
                    minimum = 0,
                    maximum = 512,
                    description = "PSS salt length in bytes"
                )
            )
        )
        return SignatureAlgorithm(
            id,
            displayName,
            "RFC 8017",
            SecurityStatus.SECURE,
            rsaKey,
            schema,
            SignatureFamily.RSA_PSS,
            "RSA",
            "RSASSA-PSS",
            digestName
        )
    }

    private fun ecdsa(
        id: String,
        displayName: String,
        securityStatus: SecurityStatus
    ): SignatureAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_ENCODING,
                    "Signature encoding",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice(ENCODING_DER),
                    choices = listOf(ENCODING_DER, ENCODING_P1363),
                    description = "DER sequence or IEEE P1363 fixed-width R concatenated with S"
                )
            )
        )
        return SignatureAlgorithm(
            id,
            displayName,
            "FIPS 186-5",
            securityStatus,
            ecKey,
            schema,
            SignatureFamily.ECDSA,
            "EC",
            id
        )
    }

    private fun eddsa(id: String, displayName: String, reference: String): SignatureAlgorithm =
        SignatureAlgorithm(
            id,
            displayName,
            reference,
            SecurityStatus.SECURE,
            edwardsKey,
            ParameterSchema.EMPTY,
            SignatureFamily.EDDSA,
            id,
            id
        )

    private fun mlDsa(id: String): SignatureAlgorithm =
        SignatureAlgorithm(
            id,
            id,
            "FIPS 204",
            SecurityStatus.SECURE,
            mlDsaKey,
            ParameterSchema.EMPTY,
            SignatureFamily.ML_DSA,
            "ML-DSA",
            "ML-DSA"
        )

    private fun slhDsa(id: String): SignatureAlgorithm =
        SignatureAlgorithm(
            id,
            id,
            "FIPS 205",
            SecurityStatus.SECURE,
            slhDsaKey,
            ParameterSchema.EMPTY,
            SignatureFamily.SLH_DSA,
            "SLH-DSA",
            "SLH-DSA"
        )
}
