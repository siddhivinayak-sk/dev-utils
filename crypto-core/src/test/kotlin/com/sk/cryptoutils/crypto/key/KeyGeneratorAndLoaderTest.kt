package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyKind
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class KeyGeneratorAndLoaderTest {

    private val generator = KeyGenerator()
    private val loader = KeyLoader()
    private val writer = KeyWriter()

    @Test
    fun generatesSymmetricAesKey() {
        val key = generator.generate(SymmetricKeySpec(SymmetricAlgorithm.AES, 256))
        assertEquals(KeyKind.SYMMETRIC, key.keyKind)
        assertEquals("AES", key.algorithmName)
        assertEquals(256, key.bitLength)
        assertNotNull(key.secretKey)
        assertNull(key.keyPair)
        assertNull(key.publicFingerprintSha256)
        assertTrue(key.keyMaterial is KeyMaterial.Symmetric)
    }

    @Test
    fun generatesHmacKeyOfRequestedSize() {
        val key = generator.generate(SymmetricKeySpec(SymmetricAlgorithm.HMAC, 512))
        val material = key.keyMaterial as KeyMaterial.Symmetric
        assertEquals(512, material.bitLength)
        assertEquals(64, material.secret.bytes.size)
    }

    @Test
    fun generatesRsaKeyPairWithFingerprint() {
        val key = generator.generate(RsaKeySpec(2048))
        assertEquals(KeyKind.RSA, key.keyKind)
        assertEquals(2048, key.bitLength)
        assertNotNull(key.keyPair)
        assertTrue(key.keyMaterial is KeyMaterial.Pair)
        assertTrue(key.publicFingerprintSha256!!.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
    }

    @Test
    fun generatesEcKeyPairWithCurve() {
        val key = generator.generate(EcKeySpec("P-256"))
        assertEquals(KeyKind.EC, key.keyKind)
        assertEquals("P-256", key.curve)
        assertNotNull(key.keyPair)
    }

    @Test
    fun generatesDsaAndDerivesItsMatchingPublicKeyFromPrivatePem() {
        val key = generator.generate(DsaKeySpec(2048))
        assertEquals(KeyKind.DSA, key.keyKind)
        assertEquals(2048, key.bitLength)
        val pem = writer.export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).asText()
        val loaded = loader.load(KeySource.Text(pem))
        assertTrue(loaded.succeeded)
        assertEquals(KeyKind.DSA, loaded.description!!.keyKind)
        assertEquals(key.publicFingerprintSha256, loaded.description!!.publicFingerprintSha256)
        val pair = loaded.material as KeyMaterial.Pair
        val factory = KeyFactory.getInstance("DSA")
        val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(pair.privateKey.bytes))
        val publicKey = factory.generatePublic(X509EncodedKeySpec(pair.publicKey.encoded))
        val message = "legacy interoperability test".toByteArray()
        val signer = Signature.getInstance("SHA256withDSA").apply { initSign(privateKey); update(message) }
        val signature = signer.sign()
        val verifier = Signature.getInstance("SHA256withDSA").apply { initVerify(publicKey); update(message) }
        assertTrue(verifier.verify(signature))
        assertThrows(IllegalArgumentException::class.java) { generator.generate(DsaKeySpec(1024)) }
    }

    @Test
    fun generatesEdwardsKeyPair() {
        val key = generator.generate(EdwardsKeySpec(EdwardsAlgorithm.ED25519))
        assertEquals(KeyKind.EDWARDS, key.keyKind)
        assertEquals("Ed25519", key.algorithmName)
        assertNotNull(key.keyPair)
    }

    @Test
    fun generatesMontgomeryKeyPair() {
        val key = generator.generate(EdwardsKeySpec(EdwardsAlgorithm.X25519))
        assertEquals(KeyKind.MONTGOMERY, key.keyKind)
        assertEquals("X25519", key.algorithmName)
        assertNotNull(key.keyPair)
    }

    @Test
    fun generatesPostQuantumKemKeyPair() {
        val key = generator.generate(PostQuantumKeySpec(PostQuantumFamily.ML_KEM, "ML-KEM-512"))
        assertEquals(KeyKind.ML_KEM, key.keyKind)
        assertEquals("ML-KEM-512", key.algorithmName)
        assertNotNull(key.keyPair)
    }

    @Test
    fun derivesPublicKeyFromRsaPrivatePem() {
        val key = generator.generate(RsaKeySpec(2048))
        val pem = writer.export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).asText()
        val result = loader.load(KeySource.Text(pem))
        assertTrue(result.succeeded)
        assertTrue(result.material is KeyMaterial.Pair)
        assertEquals(KeyKind.RSA, result.description!!.keyKind)
        assertEquals(key.publicFingerprintSha256, result.description!!.publicFingerprintSha256)
    }

    @Test
    fun derivesPublicKeyFromEdwardsPrivatePem() {
        val key = generator.generate(EdwardsKeySpec(EdwardsAlgorithm.ED25519))
        val pem = writer.export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).asText()
        val result = loader.load(KeySource.Text(pem))
        assertTrue(result.succeeded)
        assertTrue(result.material is KeyMaterial.Pair)
        assertEquals(KeyKind.EDWARDS, result.description!!.keyKind)
        assertEquals(key.publicFingerprintSha256, result.description!!.publicFingerprintSha256)
    }

    @Test
    fun computesMatchingPublicFingerprintOnLoad() {
        val key = generator.generate(EcKeySpec("P-256"))
        val pem = writer.export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PUBLIC)).asText()
        val result = loader.load(KeySource.Text(pem))
        assertTrue(result.succeeded)
        assertEquals(key.publicFingerprintSha256, result.description!!.publicFingerprintSha256)
    }

    @Test
    fun loadsKeystoreEntryWithAlias(@TempDir dir: Path) {
        val key = generator.generate(RsaKeySpec(2048))
        val password = "changeit".toCharArray()
        val options = KeystoreOptions(alias = "mykey", storePassword = password)
        val export = writer.export(key.keyMaterial, KeyExportRequest(KeyFormat.PKCS12, keystore = options))
        val path = writeBytes(dir, "store.p12", export.bytes)
        val result = loader.load(KeySource.File(path), KeyLoadHints(password = password, alias = "mykey"))
        assertTrue(result.succeeded)
        assertTrue(result.material is KeyMaterial.Certificate)
        assertEquals(KeyKind.CERTIFICATE, result.description!!.keyKind)
    }

    @Test
    fun reportsPasswordInteractionForProtectedKeystore(@TempDir dir: Path) {
        val key = generator.generate(RsaKeySpec(2048))
        val options = KeystoreOptions(alias = "mykey", storePassword = "changeit".toCharArray())
        val export = writer.export(key.keyMaterial, KeyExportRequest(KeyFormat.PKCS12, keystore = options))
        val path = writeBytes(dir, "store.p12", export.bytes)
        val result = loader.load(KeySource.File(path))
        assertFalse(result.succeeded)
        assertEquals(InteractionKind.PASSWORD, result.requiredInteraction!!.kind)
    }

    @Test
    fun reportsAttemptsWhenAliasMissing(@TempDir dir: Path) {
        val key = generator.generate(RsaKeySpec(2048))
        val password = "changeit".toCharArray()
        val options = KeystoreOptions(alias = "mykey", storePassword = password)
        val export = writer.export(key.keyMaterial, KeyExportRequest(KeyFormat.PKCS12, keystore = options))
        val path = writeBytes(dir, "store.p12", export.bytes)
        val result = loader.load(KeySource.File(path), KeyLoadHints(password = password, alias = "absent"))
        assertFalse(result.succeeded)
        assertTrue(result.attemptsOnFailure.any { it.format == KeyFormat.PKCS12 })
    }

    @Test
    fun reportsAttemptsForUnrecognisedInput() {
        val result = loader.load(KeySource.Text("{\"kty\":\"unknown\"}"))
        assertFalse(result.succeeded)
        assertNull(result.requiredInteraction)
        assertTrue(result.attemptsOnFailure.isNotEmpty())
    }

    @Test
    fun loadsHexAndBase64TextThatStartsWithZeroAsSymmetricKeys() {
        listOf(
            "0a1b2c3d4e5f60718293a4b5c6d7e8f9" to KeyFormat.RAW_HEX,
            "0A1B2C3D4E5F6071" to KeyFormat.RAW_HEX,
            "0AAAAAAAAAAAAAAAAAAAAA==" to KeyFormat.RAW_BASE64
        ).forEach { (text, format) ->
            val result = loader.load(KeySource.Text(text))
            assertTrue(result.material is KeyMaterial.Symmetric, text)
            assertNull(result.requiredInteraction, text)
            assertEquals(format, result.description?.detectedFormat, text)
        }
    }

    private fun writeBytes(dir: Path, name: String, bytes: ByteArray): Path {
        val path = dir.resolve(name)
        Files.write(path, bytes)
        return path
    }
}
