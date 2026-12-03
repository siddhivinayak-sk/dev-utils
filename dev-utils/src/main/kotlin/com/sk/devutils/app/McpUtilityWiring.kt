package com.sk.devutils.app

import com.sk.devutils.mcp.UtilityMcpSpecialHandlers
import com.sk.devutils.mcp.UtilityMcpToolAdapter
import com.sk.devutils.mcp.UtilityMcpToolCatalog
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.PostmanImporter
import com.sk.devutils.util.spi.UtilityReadiness
import java.util.TreeMap

class McpUtilityWiring(
    private val registry: UtilityRegistry,
    private val executor: UtilityExecutor,
    private val httpSession: HttpClientSession
) {

    private val handlers = UtilityMcpSpecialHandlers(importPostman = ::importPostman)

    val factory: UtilityAdapterFactory = { settings ->
        UtilityMcpToolAdapter(
            utilities = registry,
            executor = executor,
            tools = UtilityMcpToolCatalog.build(registry),
            settings = settings,
            handlers = handlers
        )
    }

    fun unavailable(): Map<String, String> {
        val result = TreeMap<String, String>()
        registry.listed().filter { !it.descriptor.id.startsWith(CryptoUtilityCatalog.ID_PREFIX) }.forEach { utility ->
            val readiness = utility.readiness()
            if (readiness is UtilityReadiness.Unavailable) {
                result[UtilityMcpToolCatalog.toolName(utility.descriptor.id)] = "${readiness.reason}. ${readiness.remediation}"
            }
        }
        UtilityMcpToolCatalog.assemble(registry).unavailable.forEach {
            result[UtilityMcpToolCatalog.toolName(it.utilityId)] = it.reason
        }
        return result
    }

    private fun importPostman(document: ByteArray): String {
        val imported = PostmanImporter().importCollection(String(document, Charsets.UTF_8))
        synchronized(httpSession.collections) { httpSession.collections.add(imported.collection) }
        return imported.report.render()
    }
}
