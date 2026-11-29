package com.sk.devutils.app

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.persist.secret.BackOffSleeper
import com.sk.cryptoutils.persist.secret.DbSecretProtectionService
import com.sk.cryptoutils.persist.secret.SecretProtection
import com.sk.cryptoutils.persist.secret.SecretTable
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PresetSaved
import com.sk.devutils.persist.PresetSecrets
import com.sk.devutils.persist.PresetStore
import com.sk.devutils.persist.SessionSchema
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.ui.shell.UtilityTab
import com.sk.devutils.ui.tab.UtilityTabView
import com.sk.devutils.util.inspect.JwtTool
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.Signature
import java.sql.Connection
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class JwtPresetFlowTest {

    private class Session(location: DatabaseLocation, master: String?, enableProtection: Boolean) : AutoCloseable {
        val connection: Connection = StoreTestDatabase.open(location)
        val protection: DbSecretProtectionService
        val presets: PresetService

        init {
            SessionSchema().apply(connection)
            protection = DbSecretProtectionService(
                connection,
                sleeper = BackOffSleeper { },
                tables = listOf(SecretTable.CONFIGURATION, PRESET_SECRET_TABLE)
            )
            if (master != null) {
                if (enableProtection) protection.enable(master.toCharArray()) else protection.unlock(master.toCharArray())
            }
            presets = PresetService(PresetStore(connection, protection))
        }

        override fun close() {
            presets.close()
            connection.close()
        }
    }

    private class Run(val engine: ExecutionEngine, val tool: JwtTool, val executor: UtilityExecutor) : AutoCloseable {
        override fun close() {
            executor.close()
            engine.close()
        }
    }

    @Test
    fun rs256BuildPresetReloadedAfterARestartSignsAFreshOneHourToken() = flow(master = null)

    @Test
    fun rs256BuildPresetSurvivesARestartWithUnlockedSecretProtection() = flow(master = MASTER)

    private fun flow(master: String?) {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val privatePem = pem("PRIVATE KEY", keys.private.encoded)
        val publicPem = pem("PUBLIC KEY", keys.public.encoded)
        val location = StoreTestDatabase.newLocation()

        val firstToken = savePreset(location, master, privatePem)
        assertSecretStoredOutsideOptions(location, privatePem, protected = master != null)
        val secondToken = reloadAndRun(location, master, privatePem)

        assertTokenContents(secondToken, T2)
        assertTokenContents(firstToken, T1)
        assertSignatureValid(secondToken, keys.public)
        assertSignatureValid(firstToken, keys.public)
        assertVerifiedAt(T2, secondToken, publicPem, keys)
        assertFirstTokenExpiredAtTheRerun(firstToken, publicPem)
    }

    private fun savePreset(location: DatabaseLocation, master: String?, privatePem: String): String =
        runtime(T1).use { run ->
            Session(location, master, enableProtection = true).use { session ->
                val options = mapOf(
                    JwtTool.OPTION_MODE to JwtTool.MODE_BUILD,
                    JwtTool.OPTION_ALGORITHM to ALGORITHM,
                    JwtTool.OPTION_KEY to privatePem,
                    JwtTool.OPTION_KID to KID,
                    JwtTool.OPTION_TYP to TYP,
                    JwtTool.OPTION_ISSUED_AT_NOW to "true",
                    JwtTool.OPTION_EXPIRES_IN to EXPIRES_IN.toString()
                )
                val tab = UtilityTab(1, run.tool, "JWT", CLAIMS, options, "UTF-8", LineEnding.LF)
                lateinit var view: UtilityTabView
                lateinit var capture: PresetCapture
                onEdt {
                    view = UtilityTabView(tab, run.executor)
                    capture = session.presets.capture(view.presetTarget)
                }
                assertEquals(JwtTool.ID, capture.utilityId)
                assertEquals(mapOf(JwtTool.OPTION_KEY to privatePem), capture.secrets)
                assertFalse(JwtTool.OPTION_KEY in capture.options)
                assertEquals(JwtTool.MODE_BUILD, capture.options[JwtTool.OPTION_MODE])
                assertEquals(ALGORITHM, capture.options[JwtTool.OPTION_ALGORITHM])
                assertEquals(KID, capture.options[JwtTool.OPTION_KID])
                assertEquals(TYP, capture.options[JwtTool.OPTION_TYP])
                assertEquals(EXPIRES_IN.toString(), capture.options[JwtTool.OPTION_EXPIRES_IN])
                assertEquals(CLAIMS, capture.inputText)
                val preset = session.presets.newPreset(capture, PRESET_KEY, "Staging API token", includeInput = true)
                assertIs<PresetSaved>(session.presets.save(preset).get(WAIT, TimeUnit.SECONDS))
                val token = runView(view)
                onEdt { view.close() }
                token
            }
        }

    private fun reloadAndRun(location: DatabaseLocation, master: String?, privatePem: String): String =
        runtime(T2).use { run ->
            Session(location, master, enableProtection = false).use { session ->
                assertEquals(master != null, session.protection.enabled)
                val load = assertNotNull(session.presets.find(JwtTool.ID, PRESET_KEY.lowercase()).get(WAIT, TimeUnit.SECONDS))
                assertEquals(PresetSecrets.Revealed(mapOf(JwtTool.OPTION_KEY to privatePem)), load.secrets)
                val tab = UtilityTab(2, run.tool, "JWT", "", emptyMap(), "UTF-8", LineEnding.LF)
                lateinit var view: UtilityTabView
                lateinit var report: ApplyReport
                onEdt {
                    view = UtilityTabView(tab, run.executor)
                    report = session.presets.apply(load, view.presetTarget)
                }
                assertTrue(report.skipped.isEmpty(), report.skipped.toString())
                assertTrue(report.notices.isEmpty(), report.notices.toString())
                assertFalse(report.secretsLocked)
                assertEquals(load.preset.id, tab.presetId)
                onEdt {
                    assertEquals(CLAIMS, view.inputEditor.text)
                    assertEquals(privatePem, tab.options[JwtTool.OPTION_KEY])
                    assertEquals(JwtTool.MODE_BUILD, tab.options[JwtTool.OPTION_MODE])
                    assertFalse(session.presets.isModified(load.preset, view.presetTarget))
                }
                val token = runView(view)
                onEdt { view.close() }
                token
            }
        }

    private fun runView(view: UtilityTabView): String {
        onEdt { assertTrue(view.run()) }
        awaitIdle { !view.running && view.currentResult != null }
        lateinit var result: UtilityResult
        lateinit var shown: String
        onEdt {
            result = assertNotNull(view.currentResult)
            shown = view.outputEditor.text
            assertNull(view.noticePanel.notice)
        }
        val token = String(result.output, Charsets.UTF_8)
        assertEquals(token, shown.trim())
        assertEquals(emptyList(), result.warnings)
        assertEquals(ALGORITHM, result.details[JwtTool.DETAIL_ALG])
        assertEquals(KID, result.details[JwtTool.DETAIL_KID])
        assertEquals(TYP, result.details[JwtTool.DETAIL_TYP])
        assertEquals("false", result.details[JwtTool.DETAIL_EXPIRED])
        return token
    }

    private fun assertTokenContents(token: String, runAt: Instant) {
        val parts = token.split('.')
        assertEquals(3, parts.size)
        val header = json(parts[0])
        assertEquals(ALGORITHM, header.get("alg").stringValue())
        assertEquals(KID, header.get("kid").stringValue())
        assertEquals(TYP, header.get("typ").stringValue())
        val claims = json(parts[1])
        assertEquals("https://issuer.example", claims.get("iss").stringValue())
        assertEquals("alice", claims.get("sub").stringValue())
        assertEquals("orders-api", claims.get("aud").stringValue())
        val iat = claims.get("iat").longValue()
        val exp = claims.get("exp").longValue()
        assertEquals(runAt.epochSecond, iat)
        assertEquals(3600L, exp - iat)
        assertFalse(claims.has("nbf") || claims.has("jti"))
    }

    private fun assertSignatureValid(token: String, publicKey: PublicKey) {
        val signingInput = token.substringBeforeLast('.').toByteArray(Charsets.US_ASCII)
        val signature = Base64.getUrlDecoder().decode(token.substringAfterLast('.'))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update(signingInput)
        assertTrue(verifier.verify(signature))
        val tampered = signingInput.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        verifier.initVerify(publicKey)
        verifier.update(tampered)
        assertFalse(verifier.verify(signature))
    }

    private fun assertVerifiedAt(now: Instant, token: String, publicPem: String, keys: KeyPair) {
        runtime(now).use { run ->
            val verified = run.tool.run(verifyRequest(token, publicPem))
            assertEquals(Verdict.VALID, verified.verdict)
            assertEquals(JwtTool.VERIFIED_TRUE, verified.details[JwtTool.DETAIL_VERIFIED])
            assertEquals(ALGORITHM, verified.details[JwtTool.DETAIL_ALG])
            val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            assertFalse(other.public.encoded.contentEquals(keys.public.encoded))
            val mismatch = run.tool.run(verifyRequest(token, pem("PUBLIC KEY", other.public.encoded)))
            assertEquals(JwtTool.VERIFIED_FALSE, mismatch.details[JwtTool.DETAIL_VERIFIED])
            assertEquals(false, mismatch.verdict?.valid)
        }
    }

    private fun assertFirstTokenExpiredAtTheRerun(firstToken: String, publicPem: String) {
        assertTrue(Duration.between(T1, T2).seconds > EXPIRES_IN)
        listOf(T2, T2.plusSeconds(EXPIRES_IN.toLong())).forEach { now ->
            runtime(now).use { run ->
                val result = run.tool.run(verifyRequest(firstToken, publicPem))
                assertEquals(JwtTool.VERIFIED_TRUE, result.details[JwtTool.DETAIL_VERIFIED])
                assertEquals("true", result.details[JwtTool.DETAIL_EXPIRED])
                assertEquals(false, result.verdict?.valid)
            }
        }
    }

    private fun assertSecretStoredOutsideOptions(location: DatabaseLocation, privatePem: String, protected: Boolean) {
        StoreTestDatabase.open(location).use { connection ->
            val stored = connection.createStatement().use { statement ->
                statement.executeQuery("SELECT options_json FROM utility_preset WHERE utility_id = '${JwtTool.ID}'").use { rows ->
                    assertTrue(rows.next())
                    rows.getString(1).also { assertFalse(rows.next()) }
                }
            }
            assertFalse(stored.contains("PRIVATE KEY"), stored)
            assertFalse(stored.contains("\"${JwtTool.OPTION_KEY}\""), stored)
            assertTrue(stored.contains(KID), stored)
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT secret_role, protection, secret_bytes FROM ${PRESET_SECRET_TABLE.name}").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(JwtTool.OPTION_KEY, rows.getString(1))
                    val protection = SecretProtection.valueOf(rows.getString(2))
                    val bytes = rows.getBytes(3)
                    if (protected) {
                        assertEquals(SecretProtection.AESGCM, protection)
                        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("PRIVATE KEY"))
                    } else {
                        assertEquals(SecretProtection.PLAINTEXT, protection)
                        assertContentEquals(privatePem.toByteArray(Charsets.UTF_8), bytes)
                    }
                    assertFalse(rows.next())
                }
            }
        }
    }

    private fun verifyRequest(token: String, publicPem: String) = UtilityRequest(
        input = token.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = mapOf(JwtTool.OPTION_MODE to JwtTool.MODE_VERIFY, JwtTool.OPTION_KEY to publicPem),
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private fun runtime(now: Instant): Run {
        val registry = OperationRegistry.createDefault()
        val engine = ExecutionEngine(registry, 2)
        val tool = JwtTool(registry, engine, Clock.fixed(now, ZoneOffset.UTC), zone = ZoneOffset.UTC)
        return Run(engine, tool, UtilityExecutor(workerCount = 1))
    }

    private fun json(segment: String): JsonNode = MAPPER.readTree(Base64.getUrlDecoder().decode(segment))

    private fun pem(label: String, encoded: ByteArray): String =
        "-----BEGIN $label-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(encoded) +
            "\n-----END $label-----\n"

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (System.nanoTime() < deadline) {
            var finished = false
            onEdt { finished = done() }
            if (finished) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("The run did not finish")
    }

    private fun onEdt(block: () -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                block()
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val WAIT = 30L
        const val WAIT_NANOS = 30_000_000_000L
        const val POLL_MILLIS = 20L
        const val MASTER = "preset-master-password"
        const val ALGORITHM = "RS256"
        const val KID = "staging-2026"
        const val TYP = "at+jwt"
        const val EXPIRES_IN = 3600
        const val PRESET_KEY = "Staging API"
        const val CLAIMS = """{"iss":"https://issuer.example","sub":"alice","aud":"orders-api"}"""
        val PRESET_SECRET_TABLE = SecretTable("utility_preset_secret")
        val T1: Instant = Instant.parse("2026-03-01T09:15:30Z")
        val T2: Instant = T1.plus(Duration.ofDays(2)).plusSeconds(4321)
        val MAPPER: JsonMapper = JsonMapper.builder().build()
    }
}
