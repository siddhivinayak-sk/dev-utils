package com.sk.devutils.ui.catalog

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.util.CatalogConsolidation
import com.sk.devutils.util.UtilityRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UniqueDisplayNamesTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val registry: UtilityRegistry = UtilityCatalogAssembly(operations, engine).assemble()

    @AfterTest
    fun close() = engine.close()

    private fun normalized(name: String): String = name.filterNot { it.isWhitespace() }.lowercase()

    @Test
    fun `listed display names are unique ignoring case and whitespace`() {
        val duplicates = registry.listed()
            .groupBy { normalized(it.descriptor.displayName) }
            .filterValues { it.size > 1 }
            .mapValues { (_, list) -> list.map { it.descriptor.id } }
        assertTrue(duplicates.isEmpty(), duplicates.toString())
    }

    @Test
    fun `hidden utilities are not listed and do not count toward uniqueness`() {
        val listedIds = registry.listed().map { it.descriptor.id }.toSet()
        assertTrue(CatalogConsolidation.hiddenIds.isNotEmpty())
        assertTrue(listedIds.none { it in CatalogConsolidation.hiddenIds })
        assertEquals(registry.size - CatalogConsolidation.hiddenIds.size, listedIds.size)
    }

    @Test
    fun `every listed utility has a non blank name and summary`() {
        registry.listed().forEach { utility ->
            val descriptor = utility.descriptor
            assertTrue(descriptor.displayName.isNotBlank(), descriptor.id)
            assertTrue(descriptor.summary.isNotBlank(), descriptor.id)
        }
    }
}
