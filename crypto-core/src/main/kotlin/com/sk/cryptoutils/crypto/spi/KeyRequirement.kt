package com.sk.cryptoutils.crypto.spi

enum class KeyKind {
    NONE,
    SYMMETRIC,
    PASSWORD,
    RSA,
    DSA,
    EC,
    EDWARDS,
    MONTGOMERY,
    ML_KEM,
    ML_DSA,
    SLH_DSA,
    CERTIFICATE
}

data class KeyRequirement(
    val keyKind: KeyKind,
    val keyRequired: Boolean,
    val allowedBitLengths: List<Int> = emptyList(),
    val allowedCurves: List<String> = emptyList(),
    val minimumBitLength: Int? = null,
    val optionalWhenReverse: Boolean = false
) {
    val alwaysRequired: Boolean
        get() = keyRequired && !optionalWhenReverse

    fun requiredFor(direction: OperationDirection): Boolean =
        keyRequired && !(optionalWhenReverse && direction == OperationDirection.REVERSE)

    companion object {
        val NONE = KeyRequirement(KeyKind.NONE, false)
    }
}
