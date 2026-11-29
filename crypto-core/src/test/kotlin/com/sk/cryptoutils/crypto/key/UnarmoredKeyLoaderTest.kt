package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.security.KeyPair
import java.util.Base64
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class UnarmoredKeyLoaderTest {

    private val generator = KeyGenerator()
    private val loader = KeyLoader()

    @Test
    fun pkcs8PrivateKeyWithoutPemHeaderLoadsAsKeyPair() {
        val pair = rsaPair()
        val result = load(base64(pair.private.encoded, wrap = true))
        val material = assertInstanceOf(KeyMaterial.Pair::class.java, result.material)
        assertEquals(KeyFormat.DER, result.description?.detectedFormat)
        assertEquals(KeyKind.RSA, result.description?.keyKind)
        assertArrayEquals(pair.public.encoded, material.publicKey.encoded)
    }

    @Test
    fun subjectPublicKeyInfoWithoutPemHeaderLoadsAsPublicKey() {
        val pair = ecPair()
        val material = assertInstanceOf(KeyMaterial.PublicOnly::class.java, load(base64(pair.public.encoded)).material)
        assertArrayEquals(pair.public.encoded, material.publicKey.encoded)
    }

    @Test
    fun pkcs1RsaKeysWithoutPemHeaderLoad() {
        val pair = rsaPair()
        val pkcs1Private = PrivateKeyInfo.getInstance(pair.private.encoded).parsePrivateKey().toASN1Primitive().encoded
        val privateMaterial = assertInstanceOf(KeyMaterial.Pair::class.java, load(base64(pkcs1Private)).material)
        assertArrayEquals(pair.public.encoded, privateMaterial.publicKey.encoded)
        val pkcs1Public = SubjectPublicKeyInfo.getInstance(pair.public.encoded).parsePublicKey().encoded
        val publicMaterial = assertInstanceOf(KeyMaterial.PublicOnly::class.java, load(base64(pkcs1Public)).material)
        assertArrayEquals(pair.public.encoded, publicMaterial.publicKey.encoded)
    }

    @Test
    fun sec1EcPrivateKeyWithoutPemHeaderLoads() {
        val pair = ecPair()
        val info = PrivateKeyInfo.getInstance(pair.private.encoded)
        val inner = ECPrivateKey.getInstance(info.parsePrivateKey())
        val sec1 = ECPrivateKey(EC_ORDER_BITS, inner.key, info.privateKeyAlgorithm.parameters).encoded
        val material = assertInstanceOf(KeyMaterial.Pair::class.java, load(base64(sec1)).material)
        assertArrayEquals(pair.public.encoded, material.publicKey.encoded)
    }

    @Test
    fun randomBase64SecretStaysASymmetricKey() {
        val secret = ByteArray(32) { (it * 7 + 3).toByte() }
        val material = assertInstanceOf(KeyMaterial.Symmetric::class.java, load(base64(secret)).material)
        assertArrayEquals(secret, material.secret.bytes)
        val derLooking = byteArrayOf(0x30, 0x03, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        assertInstanceOf(KeyMaterial.Symmetric::class.java, load(base64(derLooking)).material)
    }

    @Test
    fun hexSecretIsNotReadAsDer() {
        val material = assertInstanceOf(KeyMaterial.Symmetric::class.java, load("30820122300d06092a864886f70d0101").material)
        assertEquals(16, material.secret.bytes.size)
    }

    private fun load(text: String): KeyLoadResult {
        val result = loader.load(KeySource.Text(text))
        assertNotNull(result.material, result.attemptsOnFailure.toString())
        return result
    }

    private fun base64(bytes: ByteArray, wrap: Boolean = false): String =
        if (wrap) Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(bytes) else Base64.getEncoder().encodeToString(bytes)

    private fun rsaPair(): KeyPair = requireNotNull(generator.generate(RsaKeySpec(2048)).keyPair)

    private fun ecPair(): KeyPair = requireNotNull(generator.generate(EcKeySpec("P-256")).keyPair)

    private companion object {
        const val EC_ORDER_BITS = 256
    }
}
