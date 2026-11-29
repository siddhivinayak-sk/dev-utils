package com.sk.devutils.util

import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.validate.XmlValidatorTool
import com.sk.devutils.util.validate.YamlValidatorTool

data class MigratedInputs(
    val options: Map<String, String>,
    val secondaryText: String?,
    val discarded: Map<String, String> = emptyMap()
)

object LegacyInputMigration {
    const val LEGACY_SCHEMA = "schema"
    const val LEGACY_WORDLIST = "wordlist"

    val legacyKeys: Map<String, String> = mapOf(
        JsonFormatterTool.ID to LEGACY_SCHEMA,
        YamlValidatorTool.ID to LEGACY_SCHEMA,
        XmlValidatorTool.ID to LEGACY_SCHEMA,
        JwtInspectorTool.ID to LEGACY_WORDLIST
    )

    fun apply(utilityId: String, options: Map<String, String>, secondaryText: String?): MigratedInputs {
        val key = legacyKeys[utilityId] ?: return MigratedInputs(options, secondaryText)
        val value = options[key] ?: return MigratedInputs(options, secondaryText)
        val remaining = LinkedHashMap(options).apply { remove(key) }
        return when {
            value.isBlank() -> MigratedInputs(remaining, secondaryText)
            secondaryText.isNullOrBlank() -> MigratedInputs(remaining, value)
            else -> MigratedInputs(remaining, secondaryText, mapOf(key to value))
        }
    }
}
