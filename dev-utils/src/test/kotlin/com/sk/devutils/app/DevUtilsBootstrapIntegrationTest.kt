package com.sk.devutils.app

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.persist.RecentFile
import com.sk.devutils.persist.Recipe
import com.sk.devutils.persist.RestoreOutcome
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.persist.TabContent
import com.sk.devutils.persist.WindowBounds
import com.sk.devutils.ui.dnd.DropNotices
import com.sk.devutils.ui.settings.AppearanceCodec
import com.sk.devutils.ui.settings.AppearanceSettings
import com.sk.devutils.ui.settings.Compactness
import com.sk.devutils.ui.settings.Density
import com.sk.devutils.ui.settings.ThemeChoice
import com.sk.devutils.ui.shell.WindowPlacement
import com.sk.devutils.ui.shell.WindowState
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.http.capture.InterceptionCaException
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import java.math.BigInteger
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.UUID
import javax.security.auth.x500.X500Principal
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder

class DevUtilsBootstrapIntegrationTest {

    private val windowState = WindowState(WindowBounds(140, 90, 1280, 820), maximized = true)

    private val appearance = AppearanceSettings.DEFAULT.copy(
        theme = ThemeChoice.Dark,
        editorFontSize = 16,
        accentColor = "#3366CC",
        syntaxScheme = "monokai",
        ligatures = true,
        density = Density(Compactness.COMPACT, 125)
    )

    @Test
    fun `recorded issuance is available through bootstrap and survives application restart`() {
        val location = newLocation()
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val subject = X500Principal("CN=Bootstrap CA")
        val now = Instant.now()
        val ca = JcaX509v3CertificateBuilder(
            subject, BigInteger.ONE, Date.from(now.minusSeconds(60)), Date.from(now.plusSeconds(86400 * 10)),
            subject, keys.public
        ).addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
        val csr = JcaPKCS10CertificationRequestBuilder(X500Principal("CN=Issued"), keys.public)
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
        fun pem(label: String, bytes: ByteArray): String =
            "-----BEGIN $label-----\n${Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(bytes)}\n-----END $label-----\n"
        val id = UUID.randomUUID().toString()
        val request = UtilityRequest(csr, null, mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR_RECORDED,
            CertificateDecoderTool.CA_CERTIFICATE to pem("CERTIFICATE", ca),
            CertificateDecoderTool.CA_PRIVATE_KEY to pem("PRIVATE KEY", keys.private.encoded),
            CertificateDecoderTool.SIGN_VALIDITY_DAYS to "1",
            CertificateDecoderTool.CONFIRM_SIGN to "true",
            CertificateDecoderTool.CA_CONFIRM_RECORDING to "true",
            CertificateDecoderTool.CA_OPERATION_ID to id
        ), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        val issued = DevUtilsBootstrap(location).assemble().use { context ->
            val utility = context.registry.get(CertificateDecoderTool.ID)
            assertTrue(utility.validate(request).isEmpty())
            utility.run(request).output
        }
        DevUtilsBootstrap(location).assemble().use { context ->
            val utility = context.registry.get(CertificateDecoderTool.ID)
            val recovery = request.copy(input = byteArrayOf(), options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_RECOVER,
                CertificateDecoderTool.CA_OPERATION_ID to id
            ))
            assertTrue(utility.validate(recovery).isEmpty())
            assertTrue(issued.contentEquals(utility.run(recovery).output))
        }
    }

    @Test
    fun `bootstrap registry holds every utility and crypto adapter`() {
        DevUtilsBootstrap(newLocation()).assemble().use { context ->
            val reference = OperationRegistry.createDefault()
            ExecutionEngine(reference, 1).use { engine ->
                val assembly = UtilityCatalogAssembly(reference, engine)
                val developer = assembly.developerUtilities()
                val security = assembly.securityTools()
                val cryptoIds = reference.categories()
                    .filter { reference.algorithmsFor(it).isNotEmpty() }
                    .map { CryptoUtilityCatalog.specFor(it).id } + CryptoUtilityCatalog.standaloneIds
                val registered = context.registry.all().associateBy { it.descriptor.id }
                val expansion = assembly.expansionUtilities()
                val expectedIds = (developer + security + expansion).map { it.descriptor.id } + cryptoIds
                assertEquals(expectedIds.toSet(), registered.keys)
                assertEquals(expectedIds.size, context.registry.size)
                assertEquals(
                    (CryptoUtilityCatalog.tools.map { it.id } + CryptoUtilityCatalog.standaloneIds).toSet(),
                    cryptoIds.toSet()
                )
                assertEquals(reference.categories(), context.operations.categories())
                (developer + security + expansion).forEach { utility ->
                    val actual = registered.getValue(utility.descriptor.id).descriptor
                    assertEquals(utility.descriptor.category, actual.category)
                    assertEquals(utility.descriptor.isSecurityTool, actual.isSecurityTool)
                }
                val crypto = context.registry.inCategory(UtilityCategory.CRYPTO).map { it.descriptor.id }
                val joseIds = setOf("jose-combo", "jwks-convert")
                assertEquals(cryptoIds.toSet() + joseIds, crypto.toSet())
                assertEquals(cryptoIds.size + joseIds.size, crypto.size)
                val securityIds = context.registry.inCategory(UtilityCategory.SECURITY).map { it.descriptor.id }
                assertEquals(security.map { it.descriptor.id }.toSet(), securityIds.toSet())
                val grouped = context.registry.grouped()
                assertEquals(UtilityCategory.entries, grouped.keys.toList())
                assertEquals(12, grouped.size)
                assertTrue(UtilityCategory.entries.all { grouped.getValue(it).isNotEmpty() })
            }
        }
    }

    @Test
    fun `second bootstrap restores the session persisted at exit`() {
        val location = newLocation()
        val savedTabs: List<PersistedTab>
        val savedRecent: List<RecentFile>
        val savedRecipe: Recipe
        val first = DevUtilsBootstrap(location).assemble()
        first.use { context ->
            val tabs = context.tabManager
            val base64 = context.restoreTabs().tabs.single()
            val json = tabs.open(context.registry.get("json-format"))
            val uuid = tabs.open(context.registry.get("uuid"))
            val hash = tabs.open(context.registry.get("crypto.hash"))
            tabs.move(3, 0)
            tabs.rename(hash, "Digest")
            tabs.rename(base64, "Encode payload")
            tabs.rename(json, "Pretty JSON")
            tabs.rename(uuid, "Ids")
            tabs.activate(json)
            base64.inputText = "hello world"
            base64.options = mapOf("variant" to "URL_SAFE", "direction" to "encode")
            base64.lineEnding = LineEnding.CRLF
            json.inputText = "{\"a\":1}"
            json.charset = "UTF-16LE"
            json.lineEnding = LineEnding.CR
            hash.inputText = "abc"
            hash.options = mapOf("algorithm" to "SHA-512")
            assertTrue(context.favoritesStore.mark("json-format"))
            assertTrue(context.favoritesStore.mark("crypto.hash"))
            assertTrue(context.recentFiles.record("C:/data/payload.json", "UTF-8"))
            assertTrue(context.recentFiles.record("/tmp/cert.pem", "US-ASCII"))
            val steps = listOf(PipelineStep("base64", mapOf("direction" to "decode")), PipelineStep("json-format", emptyMap()))
            savedRecipe = assertNotNull(context.recipeStore.save("Decode and pretty print", steps))
            assertTrue(context.dismissedNotices.dismiss("magic-decoder"))
            val encoded = AppearanceCodec.encode(appearance)
            assertTrue(context.sessionService.update { it.copy(appearance = encoded) })
            persistAsShellExit(context)
            savedTabs = tabs.toPersisted()
            savedRecent = context.recentFiles.entries()
        }
        assertTrue(first.isClosed)
        DevUtilsBootstrap(location).assemble().use { context ->
            assertEquals(RestoreOutcome.RESTORED, context.session.outcome)
            val restore = context.restoreTabs()
            assertEquals(RestoreOutcome.RESTORED, restore.outcome)
            assertEquals(listOf("crypto.hash", "base64", "json-format", "uuid"), restore.tabs.map { it.utilityId })
            assertEquals(listOf("Digest", "Encode payload", "Pretty JSON", "Ids"), restore.tabs.map { it.title })
            assertEquals(2, restore.activeIndex)
            assertSame(restore.tabs[2], context.tabManager.activeTab())
            assertEquals(savedTabs, restore.tabs.map { it.toPersisted() })
            val base64 = restore.tabs[1]
            assertEquals("hello world", base64.inputText)
            assertEquals(mapOf("variant" to "URL_SAFE", "direction" to "encode"), base64.options)
            assertEquals(LineEnding.CRLF, base64.lineEnding)
            val json = restore.tabs[2]
            assertEquals("{\"a\":1}", json.inputText)
            assertEquals("UTF-16LE", json.charset)
            assertEquals(LineEnding.CR, json.lineEnding)
            assertEquals(mapOf("algorithm" to "SHA-512"), restore.tabs[0].options)
            assertEquals("", restore.tabs[3].inputText)
            assertEquals(listOf("json-format", "crypto.hash"), context.favoritesStore.favorites())
            assertEquals(savedRecent, context.recentFiles.entries())
            assertEquals(listOf("/tmp/cert.pem", "C:/data/payload.json"), savedRecent.map { it.path })
            assertEquals(listOf(savedRecipe), context.recipeStore.list())
            assertEquals(listOf("magic-decoder"), context.dismissedNotices.dismissed())
            assertEquals(AppearanceCodec.encode(appearance), context.session.state.appearance)
            assertEquals(appearance, AppearanceCodec.decode(context.session.state.appearance))
            assertEquals(windowState, WindowPlacement.stateOf(context.session.state))
            assertEquals(emptyList(), context.startupNotices(restore))
        }
    }

    @Test
    fun `unknown utilities are skipped and over cap input is truncated`() {
        val location = newLocation()
        val policy = SessionPolicy(maxTabContentBytes = 64)
        val oversized = "x".repeat(200)
        DevUtilsBootstrap(location, policy).assemble().use { context ->
            val big = context.restoreTabs().tabs.single()
            context.tabManager.rename(big, "Big")
            big.inputText = oversized
            val small = context.tabManager.open(context.registry.get("json-format"), "{}")
            context.tabManager.rename(small, "Small")
            persistAsShellExit(context)
            val retired = PersistedTab("retired-utility", "Gone", emptyMap(), TabContent.Stored("old"), "UTF-8", LineEnding.LF)
            val retiredCrypto = retired.copy(utilityId = "crypto.retired", title = "Gone too")
            assertTrue(
                context.sessionService.update { state ->
                    state.copy(tabs = listOf(retired) + state.tabs + retiredCrypto, activeTabIndex = 2)
                }
            )
        }
        DevUtilsBootstrap(location, policy).assemble().use { context ->
            val restore = context.restoreTabs()
            assertEquals(RestoreOutcome.RESTORED, restore.outcome)
            assertEquals(listOf("Big", "Small"), restore.tabs.map { it.title })
            assertEquals(listOf("retired-utility", "crypto.retired"), restore.skippedUtilityIds)
            assertEquals(1, restore.activeIndex)
            val big = restore.tabs[0]
            assertEquals(200L, big.restoredTruncatedBytes)
            assertEquals("", big.inputText)
            assertEquals(listOf(big), restore.truncatedTabs)
            assertEquals("{}", restore.tabs[1].inputText)
            val expected = listOf(
                Messages.text("startup.notice.truncated", "Big", DropNotices.formatSize(200)),
                Messages.text("startup.notice.skipped", "retired-utility, crypto.retired")
            )
            assertEquals(expected, context.startupNotices(restore))
        }
    }

    @Test
    fun `corrupt session falls back to one empty base64 tab with a notice`() {
        val corruptions = listOf(
            "UPDATE session_tab SET options_json = 'not json'",
            "UPDATE session_state SET active_tab_index = 99"
        )
        corruptions.forEach { corruption ->
            val location = newLocation()
            DevUtilsBootstrap(location).assemble().use { context ->
                context.restoreTabs()
                context.tabManager.open(context.registry.get("uuid"), "seed")
                assertTrue(context.favoritesStore.mark("uuid"))
                context.tabManager.flushPendingWrites()
                requireNotNull(context.database).connection.createStatement().use { it.execute(corruption) }
            }
            DevUtilsBootstrap(location).assemble().use { context ->
                assertEquals(RestoreOutcome.FALLBACK, context.session.outcome, corruption)
                assertEquals(SessionPolicy().emptySession(), context.session.state)
                val restore = context.restoreTabs()
                assertEquals(RestoreOutcome.FALLBACK, restore.outcome)
                val tab = restore.tabs.single()
                assertEquals(SessionPolicy.DEFAULT_EMPTY_TAB_UTILITY_ID, tab.utilityId)
                assertEquals(SessionPolicy.DEFAULT_EMPTY_TAB_TITLE, tab.title)
                assertEquals("", tab.inputText)
                assertEquals(0, restore.activeIndex)
                assertEquals(listOf(Messages.text("startup.notice.fallback")), context.startupNotices(restore))
            }
        }
    }

    @Test
    fun `close releases the database file for the next bootstrap`() {
        val location = newLocation()
        val first = DevUtilsBootstrap(location).assemble()
        assertTrue(first.favoritesStore.mark("uuid"))
        first.close()
        first.close()
        assertTrue(first.isClosed)
        DevUtilsBootstrap(location).assemble().use { second ->
            assertEquals(listOf("uuid"), second.favoritesStore.favorites())
            assertTrue(second.favoritesStore.mark("regex"))
        }
        DevUtilsBootstrap(location).assemble().use { third ->
            assertEquals(listOf("uuid", "regex"), third.favoritesStore.favorites())
        }
        Files.delete(location.databaseFile)
        assertFalse(Files.exists(location.databaseFile))
    }

    @Test
    fun `interception CA key is sealed by the master password and restored after a restart`() {
        val location = newLocation()
        DevUtilsBootstrap(location).assemble().use { context ->
            val authority = assertNotNull(context.interceptionCa)
            val protection = assertNotNull(context.masterPassword).protection
            authority.generate(true)
            assertEquals("PLAINTEXT", keyProtection(context))

            protection.enable(MASTER_PASSWORD.toCharArray())
            assertEquals("AESGCM", keyProtection(context))

            protection.lock()
            assertFailsWith<InterceptionCaException> { authority.regenerate(true) }
            protection.unlock(MASTER_PASSWORD.toCharArray())
            assertNotNull(authority.leafContext("localhost"))
        }
        DevUtilsBootstrap(location).assemble().use { restarted ->
            val authority = assertNotNull(restarted.interceptionCa)
            assertFailsWith<InterceptionCaException> { authority.exists() }

            assertNotNull(restarted.masterPassword).protection.unlock(MASTER_PASSWORD.toCharArray())

            assertTrue(authority.exists())
            authority.delete(true)
            assertEquals(0, keyRows(restarted))
        }
    }

    private fun keyProtection(context: DevUtilsContext): String =
        query(context, "SELECT protection FROM http_vault_secret")

    private fun keyRows(context: DevUtilsContext): Int = query(context, "SELECT count(*) FROM http_vault_secret").toInt()

    private fun query(context: DevUtilsContext, sql: String): String =
        assertNotNull(context.database).connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getString(1)
            }
        }

    private fun persistAsShellExit(context: DevUtilsContext) {
        assertTrue(context.tabManager.persist())
        assertTrue(context.sessionService.update { WindowPlacement.applyTo(it, windowState) })
    }

    private fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-integration").resolve("store"))

    companion object {
        private const val MASTER_PASSWORD = "correct horse battery"

        @JvmStatic
        @BeforeAll
        fun useHeadlessToolkit() {
            if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        }
    }
}
