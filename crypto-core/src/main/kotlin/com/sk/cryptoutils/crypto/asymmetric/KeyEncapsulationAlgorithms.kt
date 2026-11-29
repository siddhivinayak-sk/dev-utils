package com.sk.cryptoutils.crypto.asymmetric

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.SecurityStatus

internal class KeyEncapsulationAlgorithm(
    val id: String,
    val displayName: String,
    val jcaName: String,
    val standardReference: String
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.KEY_ENCAPSULATION,
            standardReference = standardReference,
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement(KeyKind.ML_KEM, true),
            parameterSchema = ParameterSchema.EMPTY,
            supportsDirection = true
        )
}

internal object KeyEncapsulationAlgorithms {

    private const val KEM_NAME = "ML-KEM"
    private const val STANDARD = "FIPS 203"

    val all: List<KeyEncapsulationAlgorithm> = buildList {
        add(KeyEncapsulationAlgorithm("ML-KEM-512", "ML-KEM-512", KEM_NAME, STANDARD))
        add(KeyEncapsulationAlgorithm("ML-KEM-768", "ML-KEM-768", KEM_NAME, STANDARD))
        add(KeyEncapsulationAlgorithm("ML-KEM-1024", "ML-KEM-1024", KEM_NAME, STANDARD))
    }

    private val byId: Map<String, KeyEncapsulationAlgorithm> = all.associateBy { it.id }

    fun find(id: String): KeyEncapsulationAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }
}
