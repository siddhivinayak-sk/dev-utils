package com.sk.devutils.util.crypto

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.DsaKeySpec
import com.sk.cryptoutils.crypto.key.PostQuantumKeySpec
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.util.crypto.KeyGeneratorTool.KeyType
import java.util.Locale

object KeyTypeFilter {
    val ALL: List<KeyType> = KeyType.entries.toList()

    private val SYMMETRIC: List<KeyType> = KeyType.entries.filter { it.symmetric }
    private val RSA: List<KeyType> = KeyType.entries.filter { it.spec is RsaKeySpec }
    private val EC: List<KeyType> = KeyType.entries.filter { it.spec is EcKeySpec }
    private val EDWARDS: List<KeyType> = listOf(KeyType.ED25519, KeyType.ED448)
    private val MONTGOMERY: List<KeyType> = listOf(KeyType.X25519, KeyType.X448)
    private val JOSE_EC_CURVES = mapOf("ES256" to "P-256", "ES384" to "P-384", "ES512" to "P-521")
    private val JOSE_RSA = Regex("^(RS|PS)(256|384|512)$|^RSA-OAEP(-256|-384|-512)?$|^RSA1_5$")
    private val JOSE_HMAC = Regex("^HS(256|384|512)$")
    private val JOSE_AES = Regex("^A(128|192|256)(KW|GCM|GCMKW)$")

    fun forAlgorithm(algorithm: AlgorithmDescriptor?): List<KeyType> {
        if (algorithm == null) return ALL
        val requirement = algorithm.keyRequirement
        val matched = when (requirement.keyKind) {
            KeyKind.SYMMETRIC -> symmetric(algorithm)
            KeyKind.RSA -> RSA.filter { fits(requirement, (it.spec as RsaKeySpec).bitLength) }
            KeyKind.DSA -> KeyType.entries.filter { it.spec is DsaKeySpec && fits(requirement, it.spec.bitLength) }
            KeyKind.EC -> ec(algorithm)
            KeyKind.EDWARDS -> named(algorithm.id, EDWARDS)
            KeyKind.MONTGOMERY -> named(algorithm.id, MONTGOMERY)
            KeyKind.ML_KEM, KeyKind.ML_DSA -> parameterSet(algorithm.id)
            KeyKind.NONE -> forJoseAlgorithm(algorithm.id).orEmpty()
            KeyKind.PASSWORD, KeyKind.SLH_DSA, KeyKind.CERTIFICATE -> emptyList()
        }
        return matched.ifEmpty { ALL }
    }

    fun forJoseAlgorithm(name: String): List<KeyType>? {
        val id = name.trim()
        JOSE_HMAC.find(id)?.let { match ->
            val bits = match.groupValues[1].toInt()
            return hmacOrdered(SYMMETRIC.filter { isHmac(it) && symmetricBits(it) >= bits }, id)
        }
        if (JOSE_RSA.matches(id)) return RSA
        JOSE_EC_CURVES[id]?.let { curve -> return EC.filter { (it.spec as EcKeySpec).curve == curve } }
        if (id == "EdDSA") return EDWARDS
        if (id == "Ed25519") return listOf(KeyType.ED25519)
        if (id == "Ed448") return listOf(KeyType.ED448)
        if (id.startsWith("ECDH-ES")) return EC + MONTGOMERY
        JOSE_AES.find(id)?.let { match ->
            val bits = match.groupValues[1].toInt()
            return SYMMETRIC.filter { isAes(it) && symmetricBits(it) == bits }.ifEmpty { null }
        }
        if (id == "dir") return SYMMETRIC.filter(::isAes)
        return null
    }

    private fun symmetric(algorithm: AlgorithmDescriptor): List<KeyType> {
        val candidates = SYMMETRIC.filter { fits(algorithm.keyRequirement, symmetricBits(it)) }
        val id = algorithm.id.uppercase(Locale.ROOT)
        val family = when {
            "CHACHA" in id -> candidates.filter { familyOf(it) == SymmetricAlgorithm.CHACHA20 }
            id.startsWith("HMAC") || algorithm.category == OperationCategory.JWS -> hmacOrdered(candidates.filter(::isHmac), id)
            "AES" in id -> candidates.filter(::isAes)
            algorithm.category == OperationCategory.MAC -> candidates
            else -> candidates.filterNot(::isHmac)
        }
        return family.ifEmpty { candidates }
    }

    private fun ec(algorithm: AlgorithmDescriptor): List<KeyType> {
        val curves = algorithm.keyRequirement.allowedCurves
        val allowed = if (curves.isEmpty()) EC else EC.filter { (it.spec as EcKeySpec).curve in curves }
        val joseCurve = JOSE_EC_CURVES[algorithm.id] ?: return allowed
        return allowed.filter { (it.spec as EcKeySpec).curve == joseCurve }
    }

    private fun named(id: String, types: List<KeyType>): List<KeyType> =
        types.filter { type -> id.contains(type.name.filter(Char::isDigit)) }.ifEmpty { types }

    private fun parameterSet(id: String): List<KeyType> =
        KeyType.entries.filter { (it.spec as? PostQuantumKeySpec)?.parameterSet.equals(id, ignoreCase = true) }

    private fun hmacOrdered(types: List<KeyType>, id: String): List<KeyType> =
        types.sortedByDescending { id.contains(it.name.substringAfterLast("SHA")) }

    private fun fits(requirement: KeyRequirement, bits: Int): Boolean {
        val allowed = requirement.allowedBitLengths
        return (allowed.isEmpty() || bits in allowed) && bits >= (requirement.minimumBitLength ?: 0)
    }

    private fun familyOf(type: KeyType): SymmetricAlgorithm? = (type.spec as? SymmetricKeySpec)?.algorithm

    private fun symmetricBits(type: KeyType): Int = (type.spec as SymmetricKeySpec).bitLength

    private fun isHmac(type: KeyType): Boolean = familyOf(type) == SymmetricAlgorithm.HMAC

    private fun isAes(type: KeyType): Boolean = familyOf(type) == SymmetricAlgorithm.AES
}
