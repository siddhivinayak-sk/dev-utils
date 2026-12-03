package com.sk.devutils.util.jwks

import com.nimbusds.jose.jwk.Curve
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.OctetKeyPair
import com.nimbusds.jose.jwk.gen.ECKeyGenerator
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.util.Base64URL
import com.sk.cryptoutils.crypto.jose.JwkConverter
import com.sk.cryptoutils.crypto.jose.JwkThumbprint
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.security.KeyPairGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName

class JwksPemRoundTripPropertyTest {
    private val writer = JwksPemWriter()
    private val loader = KeyLoader()
    private val converter = JwkConverter()

    private fun pool(): List<JWK> {
        val keys = ArrayList<JWK>()
        repeat(RSA_POOL) { keys += RSAKeyGenerator(2048).generate() }
        listOf(Curve.P_256, Curve.P_384, Curve.P_521).forEach { curve ->
            repeat(EC_POOL) { keys += ECKeyGenerator(curve).generate() }
        }
        repeat(OKP_POOL) {
            keys += okp("Ed25519", Curve.Ed25519)
            keys += okp("X25519", Curve.X25519)
        }
        return keys
    }

    private fun okp(algorithm: String, curve: Curve): JWK {
        val encoded = KeyPairGenerator.getInstance(algorithm).generateKeyPair().public.encoded
        val raw = encoded.copyOfRange(encoded.size - RAW_OKP_LENGTH, encoded.size)
        return OctetKeyPair.Builder(curve, Base64URL.encode(raw)).build()
    }

    private val keyPool: List<JWK> = pool().map { it.toPublicJWK() }

    private fun parameters(jwk: JWK): Map<String, Any?> =
        jwk.toJSONObject().filterKeys { it in KEY_PARAMETERS }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 4: JWKS PEM round trip (Validates: Requirements 9.11)")
    fun convertingJwkToPemAndBackKeepsKeyParameters(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = ITERATIONS), Arb.list(Arb.int(0 until keyPool.size), 1..3)) { picks ->
            val originals = picks.map { keyPool[it] }
            val jwks = """{"keys":[${originals.joinToString(",") { it.toJSONString() }}]}"""
            val conversion = writer.convert(jwks, includePrivate = false)
            assertEquals(originals.size, conversion.entries.size)
            conversion.entries.zip(originals).forEach { (entry, original) ->
                assertFalse(entry.skipped, entry.skipReason)
                val pem = assertNotNull(entry.publicPem)
                assertTrue(pem.contains("BEGIN PUBLIC KEY"))
                val material = assertNotNull(loader.load(KeySource.Text(pem)).material)
                val restored = converter.toJwk(material).toPublicJWK()
                assertEquals(parameters(original), parameters(restored))
                assertEquals(JwkThumbprint.compute(original), JwkThumbprint.compute(restored))
                assertEquals(JwkThumbprint.compute(original), entry.thumbprint)
            }
        }
    }

    companion object {
        private const val ITERATIONS = 150
        private const val RSA_POOL = 3
        private const val EC_POOL = 2
        private const val OKP_POOL = 2
        private const val RAW_OKP_LENGTH = 32
        private val KEY_PARAMETERS = setOf("kty", "crv", "n", "e", "x", "y")
    }
}
