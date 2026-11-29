package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.crypto.spi.DataEncoding
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import java.time.Instant
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class YamlImporterTest {

    private val exporter = YamlExporter()
    private val importer = YamlImporter()

    private fun macConfiguration(): Configuration =
        Configuration(
            id = ConfigurationId.random(),
            name = "team-hmac",
            description = "Request signing key",
            category = OperationCategory.MAC,
            algorithmId = "HmacSHA256",
            parameters = ParameterValues(
                mapOf(
                    "outputEncoding" to ParameterValue.Choice("Base64"),
                    "iterations" to ParameterValue.Integer(5),
                    "salt" to ParameterValue.Bytes(byteArrayOf(1, 2, 3, 4), DataEncoding.HEX)
                )
            ),
            keyId = "hmac-2026",
            keyMaterial = KeyMaterial.Symmetric(
                SecretMaterial(byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2), KeyFormat.RAW_BASE64),
                64
            ),
            createdAt = Instant.parse("2026-10-01T12:00:00Z"),
            modifiedAt = Instant.parse("2026-10-02T08:15:00Z")
        )

    private fun assertRestores(original: Configuration, decoded: Configuration) {
        assertEquals(original.name, decoded.name)
        assertEquals(original.description, decoded.description)
        assertEquals(original.category, decoded.category)
        assertEquals(original.algorithmId, decoded.algorithmId)
        assertEquals(original.keyId, decoded.keyId)
        assertEquals(original.createdAt, decoded.createdAt)
        assertEquals(original.modifiedAt, decoded.modifiedAt)
        val originalKey = original.keyMaterial as KeyMaterial.Symmetric
        val decodedKey = decoded.keyMaterial as KeyMaterial.Symmetric
        assertContentEquals(originalKey.secret.bytes, decodedKey.secret.bytes)
        assertEquals(originalKey.secret.representation, decodedKey.secret.representation)
    }

    @Test
    fun roundTripsPlaintextSecret() {
        val config = macConfiguration()
        val options = ExportOptions(includeSecrets = true, encryptSecrets = false, passphrase = null)
        val document = exporter.export(listOf(config), options)
        val decoded = importer.decode(document) as DecodeOutcome.Decoded
        assertTrue(decoded.invalid.isEmpty())
        assertRestores(config, decoded.built.single())
    }

    @Test
    fun roundTripsEncryptedSecretWithPassphrase() {
        val config = macConfiguration()
        val options = ExportOptions(
            includeSecrets = true,
            encryptSecrets = true,
            passphrase = "correct horse battery".toCharArray()
        )
        val document = exporter.export(listOf(config), options)
        val decoded = importer.decode(document, "correct horse battery".toCharArray()) as DecodeOutcome.Decoded
        assertRestores(config, decoded.built.single())
    }

    @Test
    fun requiresPassphraseForEncryptedSecrets() {
        val options = ExportOptions(
            includeSecrets = true,
            encryptSecrets = true,
            passphrase = "correct horse battery".toCharArray()
        )
        val document = exporter.export(listOf(macConfiguration()), options)
        val outcome = importer.decode(document, null)
        assertTrue(outcome is DecodeOutcome.PassphraseRequired)
    }

    @Test
    fun reportsIntegrityFailureOnWrongPassphrase() {
        val options = ExportOptions(
            includeSecrets = true,
            encryptSecrets = true,
            passphrase = "correct horse battery".toCharArray()
        )
        val document = exporter.export(listOf(macConfiguration()), options)
        val outcome = importer.decode(document, "wrong passphrase here".toCharArray())
        assertTrue(outcome is DecodeOutcome.IntegrityFailure)
    }

    @Test
    fun rejectsNewerFormatVersion() {
        val document = exporter.export(
            listOf(macConfiguration()),
            ExportOptions(includeSecrets = false, encryptSecrets = false, passphrase = null)
        )
        val bumped = document.replace("formatVersion: 1", "formatVersion: 99")
        val preview = importer.preview(bumped) as ImportPreview.UnsupportedVersion
        assertEquals(99, preview.fileVersion)
        assertEquals(1, preview.supportedVersion)
    }

    @Test
    fun reportsFirstErrorForMalformedYaml() {
        val outcome = importer.decode("formatVersion: 1\nconfigurations: [unterminated")
        assertTrue(outcome is DecodeOutcome.Malformed)
    }

    @Test
    fun previewListsEntries() {
        val document = exporter.export(
            listOf(macConfiguration()),
            ExportOptions(includeSecrets = true, encryptSecrets = false, passphrase = null)
        )
        val preview = importer.preview(document) as ImportPreview.Ready
        val entry = preview.entries.single()
        assertEquals("team-hmac", entry.name)
        assertEquals("MAC", entry.category)
        assertTrue(entry.secretPresent)
    }
}
