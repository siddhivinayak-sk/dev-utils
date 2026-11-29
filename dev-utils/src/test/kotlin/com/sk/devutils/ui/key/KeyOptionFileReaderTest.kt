package com.sk.devutils.ui.key

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.GeneratedKey
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.key.KeystoreOptions
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.ui.tab.OptionFileContent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class KeyOptionFileReaderTest {
    private val generator = KeyGenerator()
    private val writer = KeyWriter()
    private val loader = KeyLoader()

    @TempDir
    lateinit var directory: Path

    private class ScriptedPrompts(
        private val passwords: MutableList<String?> = mutableListOf(),
        private val alias: String? = null
    ) : KeyLoadPrompts {
        val passwordCalls = ArrayList<Pair<String, Boolean>>()
        val aliasCalls = ArrayList<List<String>>()
        val handedOut = ArrayList<CharArray>()

        override fun password(fileName: String, retry: Boolean): CharArray? {
            passwordCalls += fileName to retry
            val next = if (passwords.isEmpty()) null else passwords.removeAt(0)
            return next?.toCharArray()?.also { handedOut += it }
        }

        override fun alias(fileName: String, choices: List<String>): String? {
            aliasCalls += choices
            return alias
        }
    }

    private fun ecKey(): GeneratedKey = generator.generate(EcKeySpec("P-256"))

    private fun reader(prompts: KeyLoadPrompts = ScriptedPrompts(), limit: Long = 1024L * 1024L) =
        KeyOptionFileReader(prompts, limit)

    private fun loadedText(content: OptionFileContent): String = assertIs<OptionFileContent.Loaded>(content).text

    private fun fingerprintOf(text: String): String? = loader.load(KeySource.Text(text)).description?.publicFingerprintSha256

    @Test
    fun textKeysAreLoadedAsIs() {
        val key = ecKey()
        val pem = writer.export(key, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).asText()
        val jwk = writer.export(key, KeyExportRequest(KeyFormat.JWK, KeyScope.PUBLIC)).asText()
        val prompts = ScriptedPrompts()
        assertEquals(pem, loadedText(reader(prompts).read(Files.writeString(directory.resolve("key.pem"), pem))))
        assertEquals(jwk, loadedText(reader(prompts).read(Files.writeString(directory.resolve("key.jwk"), jwk))))
        assertTrue(prompts.passwordCalls.isEmpty())
    }

    @Test
    fun binaryDerIsConvertedToPem() {
        val key = ecKey()
        val der = writer.export(key, KeyExportRequest(KeyFormat.DER, KeyScope.PRIVATE)).bytes
        val text = loadedText(reader().read(Files.write(directory.resolve("key.der"), der)))
        assertTrue(text.startsWith("-----BEGIN PRIVATE KEY-----\n"))
        assertTrue(text.contains("-----END PRIVATE KEY-----\n\n-----BEGIN PUBLIC KEY-----\n"))
        assertTrue(text.endsWith("-----END PUBLIC KEY-----\n"))
        assertTrue(!text.contains('\r'))
        assertEquals(key.publicFingerprintSha256, fingerprintOf(text))
        assertIs<KeyMaterial.Pair>(loader.load(KeySource.Text(text)).material)
    }

    @Test
    fun pkcs12AsksForThePasswordAndRetriesUntilCorrectOrCancelled() {
        val key = ecKey()
        val store = writer.export(
            key,
            KeyExportRequest(KeyFormat.PKCS12, keystore = KeystoreOptions(alias = "key", storePassword = "changeit".toCharArray()))
        ).bytes
        val path = Files.write(directory.resolve("store.p12"), store)

        val correct = ScriptedPrompts(mutableListOf("changeit"))
        val text = loadedText(reader(correct).read(path))
        assertEquals(listOf("store.p12" to false), correct.passwordCalls)
        assertTrue(text.startsWith("-----BEGIN PRIVATE KEY-----"))
        assertTrue(text.contains("-----BEGIN CERTIFICATE-----"))
        assertEquals(key.publicFingerprintSha256, fingerprintOf(text))
        assertTrue(correct.handedOut.all { password -> password.all { it == Char.MIN_VALUE } })

        val retried = ScriptedPrompts(mutableListOf("wrong", "changeit"))
        loadedText(reader(retried).read(path))
        assertEquals(listOf("store.p12" to false, "store.p12" to true), retried.passwordCalls)
        assertTrue(retried.handedOut.all { password -> password.all { it == Char.MIN_VALUE } })

        val cancelled = ScriptedPrompts(mutableListOf("wrong", null))
        assertEquals(OptionFileContent.Cancelled, reader(cancelled).read(path))
        assertEquals(2, cancelled.passwordCalls.size)
        assertEquals(OptionFileContent.Cancelled, reader(ScriptedPrompts()).read(path))
    }

    @Test
    fun jksWithSeveralEntriesAsksWhichEntryToLoad() {
        val password = "storepass".toCharArray()
        val first = ecKey()
        val second = ecKey()
        val store = KeyStore.getInstance("JKS")
        store.load(ByteArrayInputStream(jks(first, "first", password)), password)
        val other = KeyStore.getInstance("JKS")
        other.load(ByteArrayInputStream(jks(second, "second", password)), password)
        store.setKeyEntry("second", other.getKey("second", password), password, other.getCertificateChain("second"))
        val bytes = ByteArrayOutputStream().also { store.store(it, password) }.toByteArray()
        val path = Files.write(directory.resolve("store.jks"), bytes)

        val prompts = ScriptedPrompts(mutableListOf("storepass"), alias = "second")
        val text = loadedText(reader(prompts).read(path))
        assertEquals(setOf("first", "second"), prompts.aliasCalls.single().toSet())
        assertEquals(1, prompts.passwordCalls.size)
        assertEquals(second.publicFingerprintSha256, fingerprintOf(text))

        val noChoice = ScriptedPrompts(mutableListOf("storepass"))
        assertEquals(OptionFileContent.Cancelled, reader(noChoice).read(path))
    }

    @Test
    fun largeAndUnknownFilesAreRejectedWithoutTheirContent() {
        val pem = writer.export(ecKey(), KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).asText()
        val large = reader(limit = 16).read(Files.writeString(directory.resolve("big.pem"), pem))
        assertEquals("The file \"big.pem\" is larger than 16 B.", assertIs<OptionFileContent.Rejected>(large).message)
        val junk = Files.write(directory.resolve("junk.bin"), byteArrayOf(0x00, 0x01, 0x02, 0xFF.toByte(), 0x7F))
        val rejected = assertIs<OptionFileContent.Rejected>(reader().read(junk))
        assertEquals("The file \"junk.bin\" is not a PEM, DER, JWK, PKCS#12, or JKS key file.", rejected.message)
    }

    private fun jks(key: GeneratedKey, alias: String, password: CharArray): ByteArray =
        writer.export(
            key,
            KeyExportRequest(KeyFormat.JKS, keystore = KeystoreOptions(alias = alias, storePassword = password.copyOf()))
        ).bytes
}
