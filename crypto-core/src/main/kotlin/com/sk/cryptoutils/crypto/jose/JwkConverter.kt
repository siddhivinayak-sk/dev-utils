package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.JwkParameters
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyExportResult
import com.sk.cryptoutils.crypto.key.KeyEncryption
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.key.PemBlockType
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.OctetSequenceKey
import com.nimbusds.jose.jwk.RSAKey
import java.security.MessageDigest
import java.util.Base64

data class JwkSummary(
    val keyId: String?,
    val keyType: String,
    val algorithm: String?,
    val sizeOrCurve: String,
    val thumbprint: String
)

class JwkConverter(
    private val keyLoader: KeyLoader = KeyLoader(),
    private val keyWriter: KeyWriter = KeyWriter()
) {

    fun toJwk(material: KeyMaterial, params: JwkParameters = JwkParameters()): JWK {
        val exported = keyWriter.export(material, KeyExportRequest(KeyFormat.JWK, jwk = params))
        return JWK.parse(exported.asText())
    }

    fun toJwkSet(material: KeyMaterial, params: JwkParameters = JwkParameters()): JWKSet =
        JWKSet(listOf(toJwk(material, params)))

    fun fromJwk(jwk: JWK, hints: KeyLoadHints = KeyLoadHints()): KeyMaterial {
        val result = keyLoader.load(KeySource.Text(jwk.toJSONString()), hints)
        return result.material ?: throw IllegalArgumentException("JWK does not contain usable key material")
    }

    fun export(
        material: KeyMaterial,
        target: KeyFormat,
        params: JwkParameters = JwkParameters(),
        publicOnly: Boolean = false,
        encryption: KeyEncryption? = null,
        pemBlock: PemBlockType = PemBlockType.AUTO
    ): KeyExportResult {
        require(pemBlock == PemBlockType.AUTO ||
            (pemBlock in setOf(PemBlockType.PKCS1, PemBlockType.SEC1, PemBlockType.DSA_TRADITIONAL) && target == KeyFormat.PEM &&
                !publicOnly && encryption == null)) {
            "Traditional private-key export requires unencrypted PEM without public-only mode"
        }
        val scope = when {
            encryption != null -> {
                require(!publicOnly && target in setOf(KeyFormat.PEM, KeyFormat.DER)) {
                    "Private key encryption requires PEM or DER output without public-only mode"
                }
                KeyScope.PRIVATE
            }
            publicOnly && (target == KeyFormat.PEM || target == KeyFormat.DER) -> KeyScope.PUBLIC
            else -> KeyScope.AUTO
        }
        val jwkParams = if (target == KeyFormat.JWK || target == KeyFormat.JWK_SET) {
            params.copy(publicOnly = publicOnly || params.publicOnly)
        } else {
            params
        }
        return keyWriter.export(material, KeyExportRequest(target, scope = scope, pemBlock = pemBlock, encryption = encryption, jwk = jwkParams))
    }

    fun convert(
        source: KeySource,
        target: KeyFormat,
        params: JwkParameters = JwkParameters(),
        publicOnly: Boolean = false,
        hints: KeyLoadHints = KeyLoadHints()
    ): KeyExportResult {
        val loaded = keyLoader.load(source, hints)
        val material = loaded.material
            ?: throw IllegalArgumentException("Source does not contain usable key material")
        return export(material, target, params, publicOnly)
    }

    fun publicOnlyJwk(jwk: JWK): JWK =
        jwk.toPublicJWK()
            ?: throw IllegalArgumentException("Public-only JWK is not available for ${jwk.keyType.value}")

    fun thumbprint(material: KeyMaterial, hash: JwkThumbprintHash = JwkThumbprintHash.SHA_256): String =
        JwkThumbprint.compute(toJwk(material), hash)

    fun parseJwk(text: String): JWK = JWK.parse(text)

    fun parseJwkSet(text: String): JWKSet = JWKSet.parse(text)

    fun listJwkSet(set: JWKSet, hash: JwkThumbprintHash = JwkThumbprintHash.SHA_256): List<JwkSummary> =
        set.keys.map { summarize(it, hash) }

    fun summarize(jwk: JWK, hash: JwkThumbprintHash = JwkThumbprintHash.SHA_256): JwkSummary =
        JwkSummary(
            keyId = jwk.keyID,
            keyType = jwk.keyType.value,
            algorithm = jwk.algorithm?.name,
            sizeOrCurve = sizeOrCurve(jwk),
            thumbprint = JwkThumbprint.compute(jwk, hash)
        )

    fun opensshFingerprint(openSshKey: String): String {
        val tokens = openSshKey.trim().split(Regex("\\s+"))
        val blobText = if (tokens.size >= 2) tokens[1] else tokens.first()
        val blob = Base64.getDecoder().decode(blobText)
        val digest = MessageDigest.getInstance("SHA-256").digest(blob)
        val encoded = Base64.getEncoder().withoutPadding().encodeToString(digest)
        return "SHA256:$encoded"
    }

    private fun sizeOrCurve(jwk: JWK): String = when (jwk) {
        is RSAKey -> "${jwk.size()} bits"
        is ECKey -> jwk.curve.name
        is OctetKeyPair -> jwk.curve.name
        is OctetSequenceKey -> "${jwk.size()} bits"
        else -> ""
    }
}
