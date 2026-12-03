package com.sk.cryptoutils.crypto.key

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.crypto.util.OpenSSHPrivateKeyUtil
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import org.bouncycastle.crypto.util.PrivateKeyFactory
import org.bouncycastle.crypto.util.PublicKeyFactory
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder

class KeyLoaderPemRepairTest {
    init {
        CryptoProviderRegistry.ensureRegistered()
    }

    private val loader = KeyLoader()
    private val rsa: KeyPair = pair("RSA") { it.initialize(2048) }
    private val ec: KeyPair = pair("EC") { it.initialize(ECGenParameterSpec("secp256r1")) }
    private val dsa: KeyPair = pair("DSA") { it.initialize(2048) }
    private val ed25519: KeyPair = pair("Ed25519") { }

    private fun pair(algorithm: String, init: (KeyPairGenerator) -> Unit): KeyPair =
        KeyPairGenerator.getInstance(algorithm).also(init).generateKeyPair()

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun mime(bytes: ByteArray): String = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(bytes)

    private fun pem(label: String, bytes: ByteArray) = "-----BEGIN $label-----\n${mime(bytes)}\n-----END $label-----"

    private fun pkcs1Rsa(): ByteArray = PrivateKeyInfo.getInstance(rsa.private.encoded).parsePrivateKey().toASN1Primitive().encoded

    private fun pkcs1RsaPublic(): ByteArray = SubjectPublicKeyInfo.getInstance(rsa.public.encoded).parsePublicKey().encoded

    private fun sec1Ec(withPublic: Boolean = true): ByteArray {
        val info = PrivateKeyInfo.getInstance(ec.private.encoded)
        val d = org.bouncycastle.asn1.sec.ECPrivateKey.getInstance(info.parsePrivateKey()).key
        val parameters = info.privateKeyAlgorithm.parameters
        val point = if (withPublic) SubjectPublicKeyInfo.getInstance(ec.public.encoded).publicKeyData else null
        return org.bouncycastle.asn1.sec.ECPrivateKey(256, d, point, parameters).encoded
    }

    private fun dsaTraditional(): ByteArray {
        val key = PrivateKeyFactory.createKey(dsa.private.encoded)
        return OpenSSHPrivateKeyUtil.encodePrivateKey(key)
    }

    private fun certificate(): ByteArray {
        val name = X500Name("CN=test")
        val now = Date()
        val builder = JcaX509v3CertificateBuilder(name, BigInteger.ONE, now, Date(now.time + 86_400_000L), name, rsa.public)
        return builder.build(JcaContentSignerBuilder("SHA256withRSA").build(rsa.private)).encoded
    }

    private fun csr(): ByteArray =
        JcaPKCS10CertificationRequestBuilder(X500Name("CN=csr"), ec.public).build(JcaContentSignerBuilder("SHA256withECDSA").build(ec.private)).encoded

    private fun load(text: String): KeyLoadResult = loader.load(KeySource.Text(text))

    private fun assertPrivate(text: String, name: String) {
        val material = load(text).material
        assertTrue(material is KeyMaterial.PrivateOnly || material is KeyMaterial.Pair, "$name -> $material ${load(text).attemptsOnFailure}")
    }

    private fun assertPublic(text: String, name: String) {
        val material = load(text).material
        assertTrue(
            material is KeyMaterial.PublicOnly || material is KeyMaterial.Certificate,
            "$name -> $material ${load(text).attemptsOnFailure}"
        )
    }

    @Test
    fun `bare bodies of every common private and public key format are recognised without a header`() {
        assertPrivate(mime(rsa.private.encoded), "PKCS#8 body")
        assertPrivate(mime(pkcs1Rsa()), "RSA PKCS#1 body")
        assertPrivate(mime(sec1Ec()), "EC SEC1 body")
        assertPrivate(b64(dsaTraditional()), "DSA body")
        assertPublic(mime(rsa.public.encoded), "SubjectPublicKeyInfo body")
        assertPublic(b64(pkcs1RsaPublic()), "RSA PKCS#1 public body")
        assertPublic(mime(certificate()), "certificate body")
        assertPublic(mime(csr()), "CSR body")
    }

    @Test
    fun `armoured keys load with every standard header`() {
        assertPrivate(pem("PRIVATE KEY", rsa.private.encoded), "PRIVATE KEY")
        assertPrivate(pem("RSA PRIVATE KEY", pkcs1Rsa()), "RSA PRIVATE KEY")
        assertPrivate(pem("EC PRIVATE KEY", sec1Ec()), "EC PRIVATE KEY")
        assertPrivate(pem("EC PRIVATE KEY", sec1Ec(withPublic = false)), "EC PRIVATE KEY without the public point")
        assertPrivate(pem("DSA PRIVATE KEY", dsaTraditional()), "DSA PRIVATE KEY")
        assertPublic(pem("PUBLIC KEY", rsa.public.encoded), "PUBLIC KEY")
        assertPublic(pem("RSA PUBLIC KEY", pkcs1RsaPublic()), "RSA PUBLIC KEY")
        assertPublic(pem("CERTIFICATE", certificate()), "CERTIFICATE")
        assertPublic(pem("CERTIFICATE REQUEST", csr()), "CERTIFICATE REQUEST")
    }

    @Test
    fun `pasted pem with a missing footer, on one line, or under the wrong header still loads`() {
        assertPrivate("-----BEGIN PRIVATE KEY-----\n${mime(rsa.private.encoded)}", "missing footer")
        assertPrivate("-----BEGIN PRIVATE KEY----- ${b64(rsa.private.encoded)} -----END PRIVATE KEY-----", "one line")
        assertPrivate(pem("PRIVATE KEY", pkcs1Rsa()), "PKCS#1 body under PRIVATE KEY")
        assertPublic(pem("PUBLIC KEY", pkcs1RsaPublic()), "PKCS#1 public body under PUBLIC KEY")
        val ecParameters = "-----BEGIN EC PARAMETERS-----\nBggqhkjOPQMBBw==\n-----END EC PARAMETERS-----\n"
        assertPrivate(ecParameters + pem("EC PRIVATE KEY", sec1Ec()), "EC PARAMETERS before the key")
    }

    @Test
    fun `openssh and ssh2 keys load armoured, bare and as one-line public keys`() {
        val v1 = OpenSSHPrivateKeyUtil.encodePrivateKey(PrivateKeyFactory.createKey(ed25519.private.encoded))
        assertEquals("openssh-key-v1", String(v1, 0, 14, Charsets.US_ASCII))
        assertPrivate(pem("OPENSSH PRIVATE KEY", v1), "Ed25519 OPENSSH PRIVATE KEY")
        assertPrivate(mime(v1), "Ed25519 bare OpenSSH body")
        for (pair in listOf(ed25519, ec, rsa)) {
            val publicBlob = OpenSSHPublicKeyUtil.encodePublicKey(PublicKeyFactory.createKey(pair.public.encoded))
            val name = pair.private.algorithm
            val type = String(publicBlob, 4, BigInteger(1, publicBlob.copyOf(4)).toInt(), Charsets.US_ASCII)
            assertPublic("$type ${b64(publicBlob)} user@host", "$name one-line OpenSSH public key")
            val ssh2 = "---- BEGIN SSH2 PUBLIC KEY ----\nComment: \"test key\"\n${mime(publicBlob)}\n---- END SSH2 PUBLIC KEY ----"
            assertPublic(ssh2, "$name SSH2 PUBLIC KEY")
        }
    }

    @Test
    fun `an encrypted openssh key and an ssh_com private key explain what to do`() {
        val blob = OpenSSHPrivateKeyUtil.encodePrivateKey(PrivateKeyFactory.createKey(ed25519.private.encoded))
        val encrypted = blob.copyOf().also { bytes ->
            val name = "aes256-ctr".toByteArray()
            val offset = "openssh-key-v1".length + 1
            assertEquals("none", String(bytes, offset + 4, 4))
            val rebuilt = bytes.copyOfRange(0, offset) + byteArrayOf(0, 0, 0, name.size.toByte()) + name + bytes.copyOfRange(offset + 8, bytes.size)
            rebuilt.copyInto(bytes, 0, 0, minOf(rebuilt.size, bytes.size))
        }
        val result = load(pem("OPENSSH PRIVATE KEY", encrypted))
        assertNull(result.material)
        assertTrue(result.attemptsOnFailure.any { "passphrase" in it.reason }, result.attemptsOnFailure.toString())
        val ssh2Private = load("---- BEGIN SSH2 ENCRYPTED PRIVATE KEY ----\nAAAA\n---- END SSH2 ENCRYPTED PRIVATE KEY ----")
        assertTrue(ssh2Private.attemptsOnFailure.any { "not supported" in it.reason }, ssh2Private.attemptsOnFailure.toString())
    }

    @Test
    fun `short secrets are still secrets`() {
        val secret = load("Vc89HYnJGB9vAL4dU0xuCHlqqcO_iBkcJ9hw9asbOb6").material
        assertIs<KeyMaterial.Symmetric>(secret)
        assertEquals(32, secret.secret.bytes.size)
        assertNotNull(load("00112233445566778899aabbccddeeff").material as? KeyMaterial.Symmetric)
    }
}
