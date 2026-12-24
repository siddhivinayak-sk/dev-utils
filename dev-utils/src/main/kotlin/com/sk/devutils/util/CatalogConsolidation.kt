package com.sk.devutils.util

import com.sk.devutils.util.crypto.CryptoOptionKeys
import com.sk.devutils.util.security.JwtInspectorTool

object CatalogConsolidation {
    const val HASH_IDENTIFIER = "crypto.hash-identifier"
    const val CERTIFICATE_VIEWER = "crypto.certificate-viewer"
    const val JWT_ANALYZER = "crypto.jwt-analyzer"

    val replacements: Map<String, String> = linkedMapOf(
        HASH_IDENTIFIER to "hash-identifier",
        CERTIFICATE_VIEWER to "certificate-decoder",
        JWT_ANALYZER to JwtInspectorTool.ID,
        "qr-reader" to "qr-generator"
    )

    val hiddenIds: Set<String> get() = replacements.keys

    private val optionRenames: Map<String, Map<String, String>> = mapOf(
        JWT_ANALYZER to mapOf(
            CryptoOptionKeys.parameterKey("wordlist") to LegacyInputMigration.LEGACY_WORDLIST,
            CryptoOptionKeys.parameterKey("signerPublicKeyPem") to JwtInspectorTool.OPTION_PUBLIC_KEY
        )
    )

    fun migrateOptions(hiddenId: String, options: Map<String, String>): Map<String, String> {
        if (hiddenId == "qr-reader") return options + ("action" to "read")
        val renames = optionRenames[hiddenId] ?: return options
        val migrated = LinkedHashMap<String, String>()
        options.forEach { (key, value) ->
            val renamed = renames[key]
            if (renamed == null) migrated.putIfAbsent(key, value) else migrated[renamed] = value
        }
        return migrated
    }
}
