package com.sk.devutils.util.crypto
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.hash.HashProvider
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.UtilityCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
class CryptoUtilityCatalogTest {
    private val registry = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(registry, 1)
    @Test
    fun `catalog lists one crypto utility per registered crypto tool`() {
        val utilities = CryptoUtilityCatalog.utilities(registry, engine)
        assertEquals(registry.categories().size, utilities.size)
        assertEquals(OperationCategory.entries.toSet(), utilities.map { it.tool.category }.toSet())
        assertEquals(utilities.size, utilities.map { it.descriptor.id }.toSet().size)
        assertTrue(utilities.all { it.descriptor.category == UtilityCategory.CRYPTO })
        assertTrue(utilities.all { it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) })
        assertTrue(utilities.all { it.descriptor.id.length <= 64 && it.descriptor.displayName.isNotBlank() })
        assertEquals(CryptoUtilityCatalog.tools.map { it.id }, utilities.map { it.descriptor.id })
        assertTrue(CryptoUtilityCatalog.missingTools(registry).isEmpty())
    }
    @Test
    fun `security analysis tools are flagged as security tools`() {
        val flagged = CryptoUtilityCatalog.tools.filter { it.securityTool }.map { it.category }.toSet()
        assertEquals(setOf(OperationCategory.HASH_ID, OperationCategory.JWT_ANALYSIS), flagged)
    }
    @Test
    fun `tools without a registered provider are reported as missing`() {
        val hashOnly = OperationRegistry(listOf(HashProvider()))
        val utilities = CryptoUtilityCatalog.utilities(hashOnly, ExecutionEngine(hashOnly, 1))
        assertEquals(listOf("crypto.hash"), utilities.map { it.descriptor.id })
        val missing = CryptoUtilityCatalog.missingTools(hashOnly)
        assertEquals(CryptoUtilityCatalog.tools.size - 1, missing.size)
        assertTrue(missing.none { it.category == OperationCategory.HASH })
    }
    @Test
    fun `registering the catalog fills the crypto category of the utility registry`() {
        val target = UtilityRegistry()
        val registered = CryptoUtilityCatalog.registerAll(target, registry, engine)
        assertEquals(registered.map { it.descriptor.id }, target.inCategory(UtilityCategory.CRYPTO).map { it.descriptor.id })
        assertEquals(CryptoUtilityCatalog.tools.map { it.id } + KeyGeneratorTool.ID, registered.map { it.descriptor.id })
    }
    @Test
    fun `fallback spec derives an id and name from the category`() {
        val spec = CryptoUtilityCatalog.fallbackSpec(OperationCategory.KEY_ENCAPSULATION)
        assertEquals("crypto.key-encapsulation", spec.id)
        assertEquals("Key Encapsulation", spec.displayName)
    }
}
