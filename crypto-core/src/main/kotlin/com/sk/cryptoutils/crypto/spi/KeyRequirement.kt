package com.sk.cryptoutils.crypto.spi

enum class KeyKind {
    NONE,
    SYMMETRIC,
    PASSWORD,
    RSA,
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
    val minimumBitLength: Int? = null
) {
    companion object {
        val NONE = KeyRequirement(KeyKind.NONE, false)
    }
}
