package com.sk.devutils.ui.catalog

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.util.UtilityRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeywordSearchTest {

    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 1)
    private val registry: UtilityRegistry = UtilityCatalogAssembly(operations, engine).assemble()

    @AfterTest
    fun close() = engine.close()

    private fun names(query: String): List<String> = registry.filter(query).map { it.descriptor.displayName }

    private fun ids(query: String): List<String> = registry.filter(query).map { it.descriptor.id }

    @Test
    fun `every listed utility declares at least three keywords that are lowercase and unique`() {
        registry.listed().forEach { utility ->
            val descriptor = utility.descriptor
            assertTrue(descriptor.keywords.size >= 3, "${descriptor.id} declares ${descriptor.keywords.size} keywords")
            assertEquals(descriptor.keywords.distinct(), descriptor.keywords, descriptor.id)
            assertTrue(descriptor.keywords.all { it == it.lowercase() && it.isNotBlank() }, descriptor.id)
            assertTrue(descriptor.keywords.none { it == descriptor.displayName.lowercase() }, descriptor.id)
        }
    }

    @Test
    fun `sha256 finds the hash tools`() {
        assertTrue("Hash Generator" in names("sha256"), names("sha256").toString())
        assertTrue("crypto.hash" in ids("sha256"))
    }

    @Test
    fun `decode token finds the JWT Builder and Decoder`() {
        assertTrue("jwt" in ids("decode token"), ids("decode token").toString())
        assertEquals("JWT Builder and Decoder", registry.get("jwt").descriptor.displayName)
    }

    @Test
    fun `synonyms find their utilities`() {
        assertTrue("timestamp" in ids("epoch"))
        assertTrue("uuid" in ids("guid"))
        assertTrue("json-format" in ids("pretty print"))
        assertTrue("base64" in ids("encode"))
        assertTrue("crypto.symmetric" in ids("aes"))
        assertTrue("crypto.password-hash" in ids("argon2"))
        assertTrue("text-suite" in ids("duplicate line detector"))
        assertTrue("text-suite" in ids("text delimiter"))
        assertTrue("xml-format" in ids("xsd generator"))
        assertTrue("json-format" in ids("json schema generator"))
        assertTrue("resx-translation" in ids("resource translation"))
        assertTrue("image-compress" in ids("png compressor"))
        assertTrue("escape" in ids("text to unicode"))
        assertTrue("escape" in ids("unicode to text"))
        assertTrue("crypto.keygen" in ids("csr generator"))
        assertTrue("crypto.keygen" in ids("self-signed certificate"))
    }

    @Test
    fun `a name match ranks before a keyword match`() {
        val result = ids("hash")
        assertTrue(result.indexOf("hash-generator") < result.indexOf("checksum"), result.toString())
    }

    @Test
    fun `sha256 and decode token rank the expected utilities near the top`() {
        assertTrue("hash-generator" in ids("sha256").take(5), ids("sha256").toString())
        assertTrue("jwt" in ids("decode token").take(5), ids("decode token").toString())
    }

    @Test
    fun `queries are case and token order insensitive`() {
        assertEquals(ids("sha256"), ids("SHA256"))
        assertEquals(ids("decode token").toSet(), ids("token decode").toSet())
        assertEquals(ids("decode token").toSet(), ids("  Decode   TOKEN ").toSet())
    }

    @Test
    fun `hidden utilities are never returned for any name or keyword`() {
        val hidden = registry.all().filter { !it.descriptor.listed }.map { it.descriptor.id }.toSet()
        assertTrue(hidden.isNotEmpty())
        registry.all().forEach { utility ->
            (listOf(utility.descriptor.displayName) + utility.descriptor.keywords).forEach { query ->
                assertTrue(ids(query).none { it in hidden }, "'$query' returned a hidden utility")
            }
        }
    }

    @Test
    fun `every listed utility is found by its display name and by each keyword`() {
        registry.listed().forEach { utility ->
            val descriptor = utility.descriptor
            val byName = ids(descriptor.displayName)
            assertTrue(byName.isNotEmpty() && byName.first() == descriptor.id, "${descriptor.id} by name: ${byName.take(3)}")
            descriptor.keywords.forEach { keyword ->
                assertTrue(descriptor.id in ids(keyword), "${descriptor.id} not found by keyword '$keyword'")
            }
        }
    }

    @Test
    fun `hidden utilities never appear in search results`() {
        val hidden = setOf("crypto.hash-identifier", "crypto.certificate-viewer", "crypto.jwt-analyzer")
        listOf("hash", "jwt", "certificate", "token").forEach { query ->
            assertTrue(ids(query).none { it in hidden }, query)
        }
    }
}
