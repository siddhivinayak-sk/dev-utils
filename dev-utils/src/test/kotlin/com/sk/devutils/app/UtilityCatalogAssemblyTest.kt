package com.sk.devutils.app
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.devutils.persist.SessionPolicy
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.crypto.KeyGeneratorTool
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.spi.UtilityCategory
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
class UtilityCatalogAssemblyTest {
    private val operationRegistry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operationRegistry, 1)
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val assembly = UtilityCatalogAssembly(operationRegistry, engine, clock, SecureRandom())
    private val registry: UtilityRegistry = assembly.assemble()
    private val developerIds = mapOf(
        UtilityCategory.ENCODING to setOf("base64", "basic-auth", "url", "html-entity", "escape", "gzip", "base-convert"),
        UtilityCategory.FORMATTING to setOf("json-format", "xml-format", "sql-format", "json-yaml", "resx-translation"),
        UtilityCategory.CONVERSION to setOf("image-convert", "image-compress", "file-splitter", "chmod", "color", "semver", "measurement", "chronometer", "timestamp"),
        UtilityCategory.GENERATION to setOf("uuid", "ulid", "qr-generator", "open-graph", "parameter-export", "password", "lorem"),
        UtilityCategory.INSPECTION to setOf(
            "yaml-validate", "xml-validate", "cron", "regex", "glob", "media-type", "duplicate-files", "markdown",
            "checksum", "hash-generator", "certificate-decoder", "keystore", "jvm-security-audit", "qr-reader", "jwt"
        ),
        UtilityCategory.COMPARISON to setOf("text-compare")
    )
    private val securityIds = setOf("magic-decoder", "hash-identifier", "jwt-inspector", "ioc-extractor", "defang")
    private val pdfIds = setOf(
        "pdf.creator", "pdf.extractor", "pdf.organizer", "pdf.forms", "pdf.security",
        "pdf.pdfa-validator", "pdf.redactor", "pdf.ocr", "pdf.pdfa-repairer"
    )
    private val expansionByCategory = mapOf(
        UtilityCategory.PDF to pdfIds,
        UtilityCategory.TEXT to setOf("text-suite"),
        UtilityCategory.NETWORK to setOf("http-client", "ip-calculator"),
        UtilityCategory.DATA to setOf("notes")
    )
    private val joseIds = setOf("jose-combo", "jwks-convert")
    private val expansionIds = expansionByCategory.values.flatten().toSet() + joseIds
    private val cryptoIdList = CryptoUtilityCatalog.tools.map { it.id } + CryptoUtilityCatalog.standaloneIds
    private val cryptoIds = cryptoIdList.toSet()
    @AfterTest
    fun closeEngine() {
        engine.close()
    }
    @Test
    fun `registry holds every developer utility security tool and crypto adapter`() {
        val expected = developerIds.values.flatten().toSet() + securityIds + cryptoIds + expansionIds
        val actual = registry.all().map { it.descriptor.id }
        assertEquals(expected, actual.toSet())
        assertEquals(actual.size, actual.toSet().size)
        assertEquals(44, developerIds.values.sumOf { it.size })
        assertEquals(5, securityIds.size)
        assertEquals(44 + 5 + cryptoIdList.size + expansionIds.size, registry.size)
    }
    @Test
    fun `utilities are grouped into every catalog category`() {
        val grouped = registry.grouped()
        assertEquals(UtilityCategory.entries, grouped.keys.toList())
        assertEquals(12, grouped.size)
        val v1Categories = UtilityCategory.entries.take(8)
        assertTrue(UtilityCategory.entries.all { grouped.getValue(it).isNotEmpty() })
        val counts = v1Categories.associateWith { grouped.getValue(it).size }
        val expected = mapOf(
            UtilityCategory.ENCODING to 7,
            UtilityCategory.FORMATTING to 5,
            UtilityCategory.CONVERSION to 9,
            UtilityCategory.GENERATION to 7,
            UtilityCategory.INSPECTION to 15,
            UtilityCategory.COMPARISON to 1,
            UtilityCategory.SECURITY to 5,
            UtilityCategory.CRYPTO to cryptoIdList.size + joseIds.size
        )
        assertEquals(expected, counts)
        expansionByCategory.forEach { (category, ids) ->
            assertEquals(ids, grouped.getValue(category).map { it.descriptor.id }.toSet())
        }
        developerIds.forEach { (category, ids) ->
            assertEquals(ids, registry.inCategory(category).map { it.descriptor.id }.toSet())
        }
    }
    @Test
    fun `security tools are flagged and listed under the security category`() {
        val security = registry.inCategory(UtilityCategory.SECURITY)
        assertEquals(securityIds, security.map { it.descriptor.id }.toSet())
        assertTrue(security.all { it.descriptor.isSecurityTool })
        val nonCrypto = registry.all().filter { it.descriptor.category != UtilityCategory.CRYPTO }
        assertEquals(securityIds + "pdf.security", nonCrypto.filter { it.descriptor.isSecurityTool }.map { it.descriptor.id }.toSet())
        assertEquals(securityIds, assembly.securityTools().map { it.descriptor.id }.toSet())
    }
    @Test
    fun `crypto adapters are registered under the crypto category with no missing tool`() {
        val crypto = registry.inCategory(UtilityCategory.CRYPTO).filter { it.descriptor.id !in joseIds }
        assertEquals(cryptoIdList, crypto.map { it.descriptor.id })
        assertIs<KeyGeneratorTool>(registry.get(KeyGeneratorTool.ID))
        assertTrue(crypto.all { it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) })
        assertTrue(registry.all().filter { it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) }
            .all { it.descriptor.category == UtilityCategory.CRYPTO })
        assertTrue(assembly.missingCryptoTools().isEmpty())
        assertTrue(CryptoUtilityCatalog.missingTools(operationRegistry).isEmpty())
    }
    @Test
    fun `the three crypto duplicates stay registered but are not listed`() {
        val hidden = CatalogConsolidation.hiddenIds
        assertEquals(setOf("crypto.hash-identifier", "crypto.certificate-viewer", "crypto.jwt-analyzer", "qr-reader"), hidden)
        val listedIds = registry.listed().map { it.descriptor.id }
        assertEquals(registry.size - hidden.size, listedIds.size)
        assertTrue(listedIds.none { it in hidden })
        assertTrue(registry.listedGrouped().values.flatten().none { it.descriptor.id in hidden })
        hidden.forEach { id ->
            assertFalse(registry.get(id).descriptor.listed)
            val replacement = assertNotNull(registry.replacementFor(id))
            assertTrue(registry.get(replacement).descriptor.listed, replacement)
        }
        assertEquals("hash-identifier", registry.replacementFor("crypto.hash-identifier"))
        assertEquals("certificate-decoder", registry.replacementFor("crypto.certificate-viewer"))
        assertEquals("jwt-inspector", registry.replacementFor("crypto.jwt-analyzer"))
        assertNull(registry.replacementFor("base64"))
    }
    @Test
    fun `listed utilities have unique display names and the renamed names`() {
        val names = registry.listed().map { it.descriptor.displayName }
        assertEquals(names.size, names.toSet().size, names.groupBy { it }.filterValues { it.size > 1 }.keys.toString())
        val expected = mapOf(
            "crypto.hash" to "Hash",
            "hash-generator" to "Hash Generator",
            "checksum" to "File Checksum",
            "crypto.jwt" to "JWT",
            "jwt" to "JWT Builder and Decoder",
            "crypto.random" to "Random Bytes and Keys",
            "crypto.encoding" to "Binary Encodings"
        )
        expected.forEach { (id, name) -> assertEquals(name, registry.get(id).descriptor.displayName, id) }
        val summaries = mapOf(
            "crypto.hash" to "Single digest with full algorithm list and encodings",
            "hash-generator" to "Several digests and HMACs at once",
            "checksum" to "Verify a download against a published checksum",
            "crypto.jwt" to "Advanced JWT claims validation",
            "crypto.random" to "Raw random bytes and key material",
            "crypto.encoding" to "Hex, Base32, Base58, quoted-printable, and more"
        )
        summaries.forEach { (id, start) -> assertTrue(registry.get(id).descriptor.summary.startsWith(start), id) }
    }
    @Test
    fun `ids and display names fit the catalog limits`() {
        assertTrue(registry.all().all { it.descriptor.id.length <= 64 && it.descriptor.id.isNotBlank() })
        assertTrue(registry.all().all { it.descriptor.displayName.isNotBlank() })
    }
    @Test
    fun `the session empty tab utility resolves to the base64 tool`() {
        val id = SessionPolicy().emptyTabUtilityId
        assertEquals("base64", id)
        assertIs<Base64Tool>(registry.get(id))
    }
    @Test
    fun `developer utilities do not include crypto adapters`() {
        val utilities = assembly.developerUtilities()
        assertEquals(44, utilities.size)
        assertTrue(utilities.none { it.descriptor.isSecurityTool })
        assertTrue(utilities.none { it.descriptor.category in setOf(UtilityCategory.SECURITY, UtilityCategory.CRYPTO) })
    }
    @Test
    fun `a partial operation registry reports the crypto tools it cannot back`() {
        val hashOnly = OperationRegistry(listOf(HashProvider()))
        ExecutionEngine(hashOnly, 1).use { partialEngine ->
            val missing = UtilityCatalogAssembly(hashOnly, partialEngine, clock).missingCryptoTools()
            assertEquals(CryptoUtilityCatalog.tools.size - 1, missing.size)
            assertTrue(missing.none { it.id == "crypto.hash" })
        }
    }
}
