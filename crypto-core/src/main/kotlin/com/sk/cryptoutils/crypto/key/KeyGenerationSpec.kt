package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.security.KeyPair
import java.time.Instant
import javax.crypto.SecretKey

enum class SymmetricAlgorithm { AES, CHACHA20, XCHACHA20, HMAC }

enum class EdwardsAlgorithm { ED25519, ED448, X25519, X448 }

enum class PostQuantumFamily { ML_KEM, ML_DSA, SLH_DSA }

sealed interface KeyGenerationSpec

data class SymmetricKeySpec(val algorithm: SymmetricAlgorithm, val bitLength: Int) : KeyGenerationSpec

data class RsaKeySpec(val bitLength: Int) : KeyGenerationSpec

data class DsaKeySpec(val bitLength: Int) : KeyGenerationSpec

data class EcKeySpec(val curve: String) : KeyGenerationSpec

data class EdwardsKeySpec(val algorithm: EdwardsAlgorithm) : KeyGenerationSpec

data class PostQuantumKeySpec(val family: PostQuantumFamily, val parameterSet: String) : KeyGenerationSpec

data class ValidityPeriod(val notBefore: Instant, val notAfter: Instant)

data class GeneratedKey(
    val keyMaterial: KeyMaterial,
    val keyKind: KeyKind,
    val algorithmName: String,
    val bitLength: Int?,
    val curve: String?,
    val publicFingerprintSha256: String?,
    val keyPair: KeyPair?,
    val secretKey: SecretKey?
)
