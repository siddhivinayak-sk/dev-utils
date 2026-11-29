package com.sk.devutils.packaging.model

import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_APP_IDENTITY
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_INSTALLER_IDENTITY
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_KEYCHAIN
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_NOTARY_APPLE_ID
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_NOTARY_PASSWORD
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.MAC_NOTARY_TEAM_ID
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.WIN_CERT_BASE64
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.WIN_CERT_PASSWORD
import com.sk.devutils.packaging.model.SigningConfiguration.Companion.WIN_TIMESTAMP_URL
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Unit tests for [SigningConfiguration] (Requirements 13.1, 13.2, 13.9). */
class SigningConfigurationTest {

    /** A distinctive sentinel value for every variable, so a leak of any of them is detectable. */
    private val sentinels = mapOf(
        WIN_CERT_BASE64 to "SENTINEL-WIN-CERT-MIIKdQIBAzCCCjsG",
        WIN_CERT_PASSWORD to "SENTINEL-WIN-PASSWORD-hunter2",
        WIN_TIMESTAMP_URL to "http://sentinel-timestamp.example.test",
        MAC_APP_IDENTITY to "Developer ID Application: SENTINEL-APP-IDENTITY (ABCDE12345)",
        MAC_INSTALLER_IDENTITY to "Developer ID Installer: SENTINEL-INSTALLER-IDENTITY (ABCDE12345)",
        MAC_KEYCHAIN to "/tmp/SENTINEL-KEYCHAIN.keychain-db",
        MAC_NOTARY_APPLE_ID to "sentinel-apple-id@example.test",
        MAC_NOTARY_TEAM_ID to "SENTINELTEAM",
        MAC_NOTARY_PASSWORD to "sentinel-abcd-efgh-ijkl-mnop",
    )

    private fun config(values: Map<String, String>): SigningConfiguration =
        SigningConfiguration.fromEnvironment(EnvironmentReader.of(values))

    private val oses = listOf(OsFamily.WINDOWS, OsFamily.MACOS, OsFamily.LINUX)

    @Test
    fun `empty environment disables signing everywhere and reports no problems`(): Unit {
        val signing = config(emptyMap())

        assertFalse(signing.isEnabled)
        assertNull(signing.windows)
        assertNull(signing.mac)
        for (os in oses) {
            assertFalse(signing.isEnabledFor(os), "$os")
            assertEquals(emptyList<String>(), signing.problems(os), "$os")
            assertTrue("unsigned" in signing.unsignedNotice(os), signing.unsignedNotice(os))
        }
        assertEquals(emptyList<String>(), signing.secretValues)
    }

    @Test
    fun `blank values count as unset`(): Unit {
        val signing = config(SigningConfiguration.ALL_VARIABLES.associateWith { "  \t" } + (WIN_CERT_BASE64 to ""))

        assertFalse(signing.isEnabled)
        assertEquals(emptySet<String>(), signing.presentVariables)
        assertEquals(emptyList<String>(), signing.problems(OsFamily.WINDOWS))
        assertEquals(emptyList<String>(), signing.problems(OsFamily.MACOS))
        assertTrue(signing.toString().contains("$WIN_CERT_BASE64=<unset>"), signing.toString())
    }

    @Test
    fun `macOS app identity without notary credentials enables signing only`(): Unit {
        val signing = config(mapOf(MAC_APP_IDENTITY to sentinels.getValue(MAC_APP_IDENTITY)))

        assertTrue(signing.isEnabledFor(OsFamily.MACOS))
        assertFalse(signing.isEnabledFor(OsFamily.WINDOWS))
        assertNotNull(signing.mac)
        val mac = signing.mac!!
        assertEquals(sentinels.getValue(MAC_APP_IDENTITY), mac.appIdentity)
        assertNull(mac.installerIdentity)
        assertNull(mac.keychain)
        assertNull(mac.notarization)
        assertEquals(emptyList<String>(), signing.problems(OsFamily.MACOS))
        assertTrue("notarize=false" in signing.inputFingerprint(), signing.inputFingerprint())
    }

    @Test
    fun `full macOS configuration enables notarization`(): Unit {
        val signing = config(sentinels.filterKeys { it.startsWith("DEVUTILS_MAC_") })

        val mac = signing.mac!!
        assertEquals(sentinels.getValue(MAC_INSTALLER_IDENTITY), mac.installerIdentity)
        assertEquals(sentinels.getValue(MAC_KEYCHAIN), mac.keychain)
        val notarization = mac.notarization!!
        assertEquals(sentinels.getValue(MAC_NOTARY_APPLE_ID), notarization.appleId)
        assertEquals(sentinels.getValue(MAC_NOTARY_TEAM_ID), notarization.teamId)
        assertEquals(sentinels.getValue(MAC_NOTARY_PASSWORD), notarization.password)
        assertEquals(emptyList<String>(), signing.problems(OsFamily.MACOS))
        assertFalse(signing.isEnabledFor(OsFamily.WINDOWS))
    }

    @Test
    fun `Windows certificate and password enable signing with the default timestamp server`(): Unit {
        val signing = config(sentinels.filterKeys { it == WIN_CERT_BASE64 || it == WIN_CERT_PASSWORD })

        assertTrue(signing.isEnabledFor(OsFamily.WINDOWS))
        assertFalse(signing.isEnabledFor(OsFamily.MACOS))
        val windows = signing.windows!!
        assertEquals(sentinels.getValue(WIN_CERT_BASE64), windows.certificateBase64)
        assertEquals(sentinels.getValue(WIN_CERT_PASSWORD), windows.certificatePassword)
        assertEquals("http://timestamp.digicert.com", windows.timestampUrl)
        assertEquals(emptyList<String>(), signing.problems(OsFamily.WINDOWS))
    }

    @Test
    fun `custom timestamp server is honoured`(): Unit {
        val signing = config(sentinels.filterKeys { it.startsWith("DEVUTILS_WIN_") })

        assertEquals(sentinels.getValue(WIN_TIMESTAMP_URL), signing.windows!!.timestampUrl)
    }

    @Test
    fun `partial configurations are reported by problems`(): Unit {
        val timestampOnly = config(mapOf(WIN_TIMESTAMP_URL to sentinels.getValue(WIN_TIMESTAMP_URL)))
        assertFalse(timestampOnly.isEnabledFor(OsFamily.WINDOWS))
        assertEquals(1, timestampOnly.problems(OsFamily.WINDOWS).size)
        assertTrue(WIN_CERT_BASE64 in timestampOnly.problems(OsFamily.WINDOWS).single())

        val notaryWithoutApp = config(sentinels.filterKeys { it in SigningConfiguration.NOTARY_VARIABLES })
        assertFalse(notaryWithoutApp.isEnabledFor(OsFamily.MACOS))
        assertTrue(notaryWithoutApp.problems(OsFamily.MACOS).any { MAC_APP_IDENTITY in it })

        val notaryWithoutInstaller = config(
            sentinels.filterKeys { it == MAC_APP_IDENTITY || it in SigningConfiguration.NOTARY_VARIABLES },
        )
        assertTrue(notaryWithoutInstaller.problems(OsFamily.MACOS).any { MAC_INSTALLER_IDENTITY in it })

        val incompleteNotary = config(sentinels.filterKeys { it == MAC_APP_IDENTITY || it == MAC_NOTARY_APPLE_ID })
        assertNull(incompleteNotary.mac!!.notarization)
        val problem = incompleteNotary.problems(OsFamily.MACOS).single()
        assertTrue(MAC_NOTARY_TEAM_ID in problem && MAC_NOTARY_PASSWORD in problem, problem)

        assertTrue(timestampOnly.inputFingerprint().endsWith(";invalid"), timestampOnly.inputFingerprint())
        assertEquals(emptyList<String>(), timestampOnly.problems(OsFamily.LINUX))
    }

    @Test
    fun `toString lists every variable name and contains no values`(): Unit {
        val signing = config(sentinels)
        val text = signing.toString()

        for ((name, value) in sentinels) {
            assertTrue("$name=****" in text, text)
            assertFalse(value in text, "toString leaks $name: $text")
        }
        for (part in listOf(signing.windows.toString(), signing.mac.toString(), signing.mac!!.notarization.toString())) {
            sentinels.values.forEach { assertFalse(it in part, part) }
        }
        val empty = config(emptyMap()).toString()
        SigningConfiguration.ALL_VARIABLES.forEach { assertTrue("$it=<unset>" in empty, empty) }
    }

    @Test
    fun `inputFingerprint contains no secret values`(): Unit {
        val fingerprint = config(sentinels).inputFingerprint()

        for ((name, value) in sentinels) {
            if (name == WIN_TIMESTAMP_URL) continue // the timestamp URL is not a secret and is part of the fingerprint
            assertFalse(value in fingerprint, "fingerprint leaks $name: $fingerprint")
        }
        assertEquals("windows=off;macos=off", config(emptyMap()).inputFingerprint())
    }

    @Test
    fun `redact replaces every secret in tool output`(): Unit {
        val signing = config(sentinels)
        val secrets = listOf(WIN_CERT_BASE64, WIN_CERT_PASSWORD, MAC_NOTARY_APPLE_ID, MAC_NOTARY_PASSWORD)
            .map { sentinels.getValue(it) }
        val output = "signtool: /p ${secrets[1]} cert=${secrets[0]}\n" +
            "notarytool submit --apple-id ${secrets[2]} --password ${secrets[3]} failed (${secrets[3]})"

        val redacted = signing.redact(output)

        secrets.forEach { assertFalse(it in redacted, redacted) }
        assertTrue("signtool: /p **** cert=****" in redacted, redacted)
        assertEquals(output, config(emptyMap()).redact(output))
    }
}
