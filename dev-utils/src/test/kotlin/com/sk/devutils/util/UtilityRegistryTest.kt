package com.sk.devutils.util
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
class UtilityRegistryTest {
    private class FakeUtility(id: String, name: String, category: UtilityCategory, listed: Boolean = true) : Utility {
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = category,
            summary = "fake $name",
            inputKind = InputKind.TEXT,
            options = emptyList(),
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = category == UtilityCategory.SECURITY,
            keywords = emptyList(),
            listed = listed
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult =
            UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        override fun supportsStreaming(): Boolean = false
    }
    private val base64 = FakeUtility("base64", "Base64 Encoder", UtilityCategory.ENCODING)
    private val url = FakeUtility("url", "URL Encoder", UtilityCategory.ENCODING)
    private val json = FakeUtility("json", "JSON Formatter", UtilityCategory.FORMATTING)
    private val aes = FakeUtility("aes", "AES Cipher", UtilityCategory.CRYPTO)
    private val jwt = FakeUtility("jwt", "JWT Inspector", UtilityCategory.SECURITY)
    private fun sampleRegistry() = UtilityRegistry(listOf(aes, url, json, jwt, base64))
    private fun ids(list: List<Utility>) = list.map { it.descriptor.id }
    @Test
    fun `exposes the eight catalog categories in display order`() {
        val labels = UtilityRegistry().categories.map { it.catalogLabel }
        assertEquals(
            listOf(
                "Encoding", "Formatting", "Conversion", "Generation",
                "Inspection", "Comparison", "Security", "Crypto",
                "Pdf", "Text", "Network", "Data"
            ),
            labels
        )
    }
    @Test
    fun `indexes utilities by id`() {
        val registry = sampleRegistry()
        assertEquals(5, registry.size)
        assertSame(json, registry.find("json"))
        assertSame(aes, registry.get("aes"))
        assertTrue(registry.contains("jwt"))
        assertFalse(registry.contains("missing"))
        assertNull(registry.find("missing"))
        val error = assertFailsWith<NoSuchElementException> { registry.get("missing") }
        assertTrue(error.message!!.contains("missing"))
    }
    @Test
    fun `rejects duplicate and blank ids`() {
        val registry = sampleRegistry()
        val duplicate = FakeUtility("json", "Another JSON", UtilityCategory.CONVERSION)
        val error = assertFailsWith<IllegalArgumentException> { registry.register(duplicate) }
        assertTrue(error.message!!.contains("'json'"))
        assertSame(json, registry.get("json"))
        assertEquals(emptyList(), registry.inCategory(UtilityCategory.CONVERSION))
        assertFailsWith<IllegalArgumentException> {
            registry.register(FakeUtility(" ", "Blank", UtilityCategory.ENCODING))
        }
        assertEquals(5, registry.size)
    }
    @Test
    fun `groups by category keeping registration order and empty groups`() {
        val grouped = sampleRegistry().grouped()
        assertEquals(UtilityCategory.entries, grouped.keys.toList())
        assertEquals(listOf("url", "base64"), ids(grouped.getValue(UtilityCategory.ENCODING)))
        assertEquals(listOf("json"), ids(grouped.getValue(UtilityCategory.FORMATTING)))
        assertEquals(emptyList(), grouped.getValue(UtilityCategory.GENERATION))
        assertEquals(listOf("jwt"), ids(grouped.getValue(UtilityCategory.SECURITY)))
        assertEquals(listOf("aes"), ids(grouped.getValue(UtilityCategory.CRYPTO)))
    }
    @Test
    fun `lists all utilities in category order`() {
        val registry = sampleRegistry()
        assertEquals(listOf("url", "base64", "json", "jwt", "aes"), ids(registry.all()))
        registry.register(FakeUtility("uuid", "UUID Generator", UtilityCategory.GENERATION))
        assertEquals(listOf("uuid"), ids(registry.inCategory(UtilityCategory.GENERATION)))
        assertEquals(listOf("url", "base64", "json", "uuid", "jwt", "aes"), ids(registry.all()))
    }
    @Test
    fun `filters by name case-insensitively`() {
        val registry = sampleRegistry()
        assertEquals(listOf("base64", "url"), ids(registry.filter("eNcOdEr")))
        assertEquals(listOf("jwt"), ids(registry.filter("  jwt ")))
        assertEquals(listOf("json"), ids(registry.filter("FORMAT")))
        assertEquals(emptyList(), registry.filter("nothing"))
        assertEquals(ids(registry.all()), ids(registry.filter("")))
        assertEquals(ids(registry.all()), ids(registry.filter("   ")))
    }
    @Test
    fun `filters the grouped view keeping every category`() {
        val grouped = sampleRegistry().filterGrouped("ENCODER")
        assertEquals(UtilityCategory.entries, grouped.keys.toList())
        assertEquals(listOf("base64", "url"), ids(grouped.getValue(UtilityCategory.ENCODING)))
        assertTrue(grouped.filterKeys { it != UtilityCategory.ENCODING }.values.all { it.isEmpty() })
    }
    @Test
    fun `hidden utilities resolve by id but are left out of listed views and name filters`() {
        val hidden = FakeUtility("crypto.jwt-analyzer", "JWT Analyzer", UtilityCategory.CRYPTO, listed = false)
        val inspector = FakeUtility("jwt-inspector", "JWT Security Inspector", UtilityCategory.SECURITY)
        val registry = UtilityRegistry(listOf(aes, hidden, jwt, inspector))
        assertEquals(4, registry.size)
        assertSame(hidden, registry.find("crypto.jwt-analyzer"))
        assertEquals(listOf("jwt", "jwt-inspector", "aes"), ids(registry.listed()))
        assertEquals(listOf("aes"), ids(registry.listedGrouped().getValue(UtilityCategory.CRYPTO)))
        assertEquals(listOf("jwt", "jwt-inspector"), ids(registry.filter("jwt")))
        assertEquals(listOf("aes"), ids(registry.filterGrouped("").getValue(UtilityCategory.CRYPTO)))
        assertEquals("jwt-inspector", registry.replacementFor("crypto.jwt-analyzer"))
        assertNull(registry.replacementFor("jwt"))
        assertNull(UtilityRegistry(listOf(hidden)).replacementFor("crypto.jwt-analyzer"))
    }
    @Test
    fun `returned views are snapshots`() {
        val registry = sampleRegistry()
        val before = registry.inCategory(UtilityCategory.ENCODING)
        val groupedBefore = registry.grouped()
        registry.register(FakeUtility("hex", "Hex Encoder", UtilityCategory.ENCODING))
        assertEquals(2, before.size)
        assertEquals(2, groupedBefore.getValue(UtilityCategory.ENCODING).size)
        assertEquals(3, registry.inCategory(UtilityCategory.ENCODING).size)
    }
}
