package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.EdwardsAlgorithm
import com.sk.cryptoutils.crypto.key.EdwardsKeySpec
import com.sk.cryptoutils.crypto.key.JwkParameters
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JwkThumbprintTest {

    private val converter = JwkConverter()

    @ParameterizedTest(name = "{0}")
    @MethodSource("thumbprintCases")
    fun thumbprintStaysInvariant(case: JwkThumbprintCase) {
        val baseJwk = converter.toJwk(case.material)
        val baseThumbprint = JwkThumbprint.compute(baseJwk)

        if (case.keyPair) {
            val publicJwk = converter.publicOnlyJwk(baseJwk)
            assertEquals(baseThumbprint, JwkThumbprint.compute(publicJwk), case.label)
        }

        val decoratedParams = JwkParameters(
            kid = "kid-${case.label}",
            use = case.use,
            alg = case.alg
        )
        val decoratedJwk = converter.toJwk(case.material, decoratedParams)
        assertEquals(baseThumbprint, JwkThumbprint.compute(decoratedJwk), case.label)
    }

    data class JwkThumbprintCase(
        val label: String,
        val material: KeyMaterial,
        val keyPair: Boolean,
        val use: String,
        val alg: String
    ) {
        override fun toString(): String = label
    }

    companion object {

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial =
            generator.generate(spec).keyMaterial

        private fun pair(
            label: String,
            spec: KeyGenerationSpec,
            use: String,
            alg: String
        ): JwkThumbprintCase =
            JwkThumbprintCase(label, keyFrom(spec), true, use, alg)

        private fun secret(
            label: String,
            spec: KeyGenerationSpec,
            use: String,
            alg: String
        ): JwkThumbprintCase =
            JwkThumbprintCase(label, keyFrom(spec), false, use, alg)

        @JvmStatic
        fun thumbprintCases(): List<JwkThumbprintCase> = listOf(
            pair("RSA-2048", RsaKeySpec(2048), "sig", "RS256"),
            pair("EC-P256", EcKeySpec("P-256"), "sig", "ES256"),
            pair("EC-P384", EcKeySpec("P-384"), "sig", "ES384"),
            pair("OKP-Ed25519", EdwardsKeySpec(EdwardsAlgorithm.ED25519), "sig", "EdDSA"),
            pair("OKP-X25519", EdwardsKeySpec(EdwardsAlgorithm.X25519), "enc", "ECDH-ES"),
            secret("oct-HMAC-256", SymmetricKeySpec(SymmetricAlgorithm.HMAC, 256), "sig", "HS256"),
            secret("oct-AES-256", SymmetricKeySpec(SymmetricAlgorithm.AES, 256), "enc", "A256GCM")
        )
    }
}
