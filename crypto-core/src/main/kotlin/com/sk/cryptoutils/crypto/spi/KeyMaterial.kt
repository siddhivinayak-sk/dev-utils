package com.sk.cryptoutils.crypto.spi

sealed interface KeyMaterial {
    data class Symmetric(val secret: SecretMaterial, val bitLength: Int) : KeyMaterial
    data class PublicOnly(val publicKey: PublicKeyData) : KeyMaterial
    data class PrivateOnly(val privateKey: SecretMaterial) : KeyMaterial
    data class Pair(val publicKey: PublicKeyData, val privateKey: SecretMaterial) : KeyMaterial
    data class Certificate(val chain: List<ByteArray>, val privateKey: SecretMaterial?) : KeyMaterial
    data class Password(val secret: SecretMaterial) : KeyMaterial
}

data class SecretMaterial(val bytes: ByteArray, val representation: KeyFormat)

data class PublicKeyData(
    val encoded: ByteArray,
    val format: KeyFormat,
    val fingerprintSha256: String
)
