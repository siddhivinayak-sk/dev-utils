package com.sk.devutils.util

import com.sk.devutils.ui.tab.OptionValidator
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.validate.XmlValidatorTool
import com.sk.devutils.util.validate.YamlValidatorTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LegacyInputMigrationTest {

    @Test
    fun schemaMovesIntoAnEmptySecondaryInputForEverySchemaUtility() {
        listOf(JsonFormatterTool.ID, YamlValidatorTool.ID, XmlValidatorTool.ID).forEach { id ->
            listOf(null, "", " \n").forEach { secondary ->
                val migrated = LegacyInputMigration.apply(id, mapOf("mode" to "X", "schema" to "{}"), secondary)
                assertEquals(mapOf("mode" to "X"), migrated.options, id)
                assertEquals("{}", migrated.secondaryText, id)
                assertTrue(migrated.discarded.isEmpty(), id)
            }
        }
    }

    @Test
    fun wordlistMovesIntoTheSecondaryInputForTheJwtInspector() {
        val migrated = LegacyInputMigration.apply(JwtInspectorTool.ID, mapOf("wordlist" to "a\nb", "publicKey" to "k"), null)
        assertEquals(mapOf("publicKey" to "k"), migrated.options)
        assertEquals("a\nb", migrated.secondaryText)
    }

    @Test
    fun existingSecondaryTextIsKeptAndTheLegacyValueIsReportedAsDiscarded() {
        val migrated = LegacyInputMigration.apply(JsonFormatterTool.ID, mapOf("schema" to "{\"a\":1}"), "{}")
        assertEquals(emptyMap(), migrated.options)
        assertEquals("{}", migrated.secondaryText)
        assertEquals(mapOf("schema" to "{\"a\":1}"), migrated.discarded)
    }

    @Test
    fun blankLegacyValuesAreDroppedWithoutTouchingTheSecondaryInput() {
        val migrated = LegacyInputMigration.apply(YamlValidatorTool.ID, mapOf("schema" to "  "), null)
        assertEquals(emptyMap(), migrated.options)
        assertNull(migrated.secondaryText)
        assertTrue(migrated.discarded.isEmpty())
    }

    @Test
    fun otherUtilitiesAndOtherKeysAreUntouched() {
        val options = mapOf("schema" to "x", "wordlist" to "y")
        assertEquals(MigratedInputs(options, "s"), LegacyInputMigration.apply("base64", options, "s"))
        val wrongKey = LegacyInputMigration.apply(JwtInspectorTool.ID, mapOf("schema" to "x"), null)
        assertEquals(mapOf("schema" to "x"), wrongKey.options)
        assertNull(wrongKey.secondaryText)
    }

    @Test
    fun optionValidatorResolveMigratesAndDropsUnknownKeys() {
        val tool = JsonFormatterTool()
        val stored = mapOf("mode" to JsonFormatterTool.MODE_VALIDATE_SCHEMA, "schema" to "{}", "stale" to "1")
        val resolved = OptionValidator.resolve(tool.descriptor.id, tool.descriptor.options, stored, null)
        assertEquals(tool.descriptor.options.map { it.key }, resolved.options.keys.toList())
        assertEquals(JsonFormatterTool.MODE_VALIDATE_SCHEMA, resolved.options[JsonFormatterTool.OPTION_MODE])
        assertEquals("{}", resolved.secondaryText)
    }
}
