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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class YamlExporterTest {

    private val exporter = YamlExporter()
    private val mapper = ExportYamlMapper()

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

    @Test
    fun excludesSecretsByDefault() {
        val options = ExportOptions(includeSecrets = false, encryptSecrets = false, passphrase = null)
        val document = mapper.read(exporter.export(listOf(macConfiguration()), options))
        val secret = document.configurations.single().secrets.getValue("SYMMETRIC")
        assertFalse(secret.present)
        assertNull(secret.value)
        assertEquals(1, document.formatVersion)
    }

    @Test
    fun roundTripsPlaintextSecret() {
        val config = macConfiguration()
        val options = ExportOptions(includeSecrets = true, encryptSecrets = false, passphrase = null)
        val document = mapper.read(exporter.export(listOf(config), options))
        val exportConfig = document.configurations.single()

        val secrets = mapOf(
            "SYMMETRIC" to ConfigurationExportMapping.revealSecret(
                exportConfig.secrets.getValue("SYMMETRIC"),
                null
            )
        )
        val keyMaterial = ConfigurationExportMapping.toKeyMaterial(exportConfig.publicKey, secrets)
        val symmetric = keyMaterial as KeyMaterial.Symmetric
        val original = config.keyMaterial as KeyMaterial.Symmetric
        assertContentEquals(original.secret.bytes, symmetric.secret.bytes)
        assertEquals(original.bitLength, symmetric.bitLength)

        val parameters = ConfigurationExportMapping.fromExportParameters(exportConfig.parameters)
        assertEquals("Base64", parameters.choiceValue("outputEncoding"))
        assertEquals(5L, parameters.integerValue("iterations"))
        assertContentEquals(byteArrayOf(1, 2, 3, 4), parameters.bytesValue("salt")!!.value)
    }

    @Test
    fun roundTripsEncryptedSecret() {
        val config = macConfiguration()
        val passphrase = "correct horse battery".toCharArray()
        val options = ExportOptions(includeSecrets = true, encryptSecrets = true, passphrase = passphrase)
        val document = mapper.read(exporter.export(listOf(config), options))
        val exportConfig = document.configurations.single()
        val sealed = exportConfig.secrets.getValue("SYMMETRIC")
        assertTrue(sealed.present)
        assertEquals(ConfigurationExportMapping.PROTECTION_AESGCM, sealed.protection)

        val salt = ConfigurationExportMapping.exportSaltOf(exportConfig.secrets)!!
        val key = ConfigurationExportMapping.deriveExportKey("correct horse battery".toCharArray(), salt)
        val revealed = ConfigurationExportMapping.revealSecret(sealed, key)
        val original = config.keyMaterial as KeyMaterial.Symmetric
        assertContentEquals(original.secret.bytes, revealed.bytes)
        assertEquals(original.secret.representation, revealed.representation)
    }
}
