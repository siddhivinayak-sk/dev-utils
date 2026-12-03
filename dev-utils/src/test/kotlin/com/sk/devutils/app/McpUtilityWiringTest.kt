package com.sk.devutils.app

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.mcp.McpAccessSettings
import kotlin.test.Test
import kotlin.test.assertTrue

class McpUtilityWiringTest {

    @Test
    fun `factory exposes the new tools and notes are reported unavailable without a database`() {
        val operations = OperationRegistry.createDefault()
        ExecutionEngine(operations, 1).use { engine ->
            UtilityExecutor(workerCount = 1).use { executor ->
                val assembly = UtilityCatalogAssembly(operations, engine)
                val wiring = McpUtilityWiring(assembly.assemble(), executor, assembly.httpSession)
                val names = wiring.factory { McpAccessSettings() }.tools().map { it.name }.toSet()
                assertTrue(setOf("pdf_create", "text_transform", "http_client").all { it in names }, names.toString())
                assertTrue("notes" in wiring.unavailable().keys, wiring.unavailable().toString())
            }
        }
    }
}
