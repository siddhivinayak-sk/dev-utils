package com.sk.devutils.util.crypto

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType

enum class KeyHalf { PRIVATE, PUBLIC }

data class KeyFieldContext(
    val keyTypes: List<KeyType>,
    val half: KeyHalf,
    val algorithmName: String? = null
) {
    init {
        require(keyTypes.isNotEmpty()) { "A key field needs at least one key type" }
    }

    companion object {
        val ANY = KeyFieldContext(KeyTypeFilter.ALL, KeyHalf.PRIVATE)

        private val PUBLIC_WHEN_FORWARD = setOf(
            OperationCategory.ASYMMETRIC_CIPHER,
            OperationCategory.JWE,
            OperationCategory.KEY_ENCAPSULATION
        )
        private val PUBLIC_WHEN_REVERSE = setOf(OperationCategory.SIGNATURE, OperationCategory.JWS)

        fun forAlgorithm(algorithm: AlgorithmDescriptor?, direction: OperationDirection): KeyFieldContext {
            if (algorithm == null) return ANY
            val effective = if (algorithm.supportsDirection) direction else OperationDirection.FORWARD
            return KeyFieldContext(KeyTypeFilter.forAlgorithm(algorithm), halfFor(algorithm.category, effective), algorithm.id)
        }

        fun halfFor(category: OperationCategory, direction: OperationDirection): KeyHalf = when {
            category in PUBLIC_WHEN_FORWARD && direction == OperationDirection.FORWARD -> KeyHalf.PUBLIC
            category in PUBLIC_WHEN_REVERSE && direction == OperationDirection.REVERSE -> KeyHalf.PUBLIC
            else -> KeyHalf.PRIVATE
        }
    }
}

interface KeyFieldSource {
    fun keyFieldContext(optionKey: String, values: Map<String, String>): KeyFieldContext
}
