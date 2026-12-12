package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class JsonSchemaGeneratorTest {
    private val tool = JsonFormatterTool()

    @Test
    fun `generates a schema for mixed nested arrays and merged objects`() {
        val input = """{"values":[{"x":1,"nested":[true,null]},{"x":"s","y":false},null,[]],"empty":[]}"""
        val result = tool.run(request(input))
        val schema = mapper.readTree(result.output)
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.get("\$schema").asString())
        val properties = schema.get("properties")
        val variants = properties.get("values").get("items").get("anyOf")
        assertEquals(3, variants.size())
        val objectVariant = variants.first { it.get("type").asString() == "object" }
        assertEquals(2, objectVariant.get("properties").get("x").get("anyOf").size())
        assertTrue(objectVariant.get("required") == null)
        assertTrue(properties.get("empty").get("items") == null)
        assertTrue(result.warnings.isNotEmpty())

        assertAccepted(result.output, input)
        assertAccepted(result.output, """{"values":[{"x":2.5,"extra":"allowed"},null,[]],"empty":[1]}""")
        assertRejected(result.output, """{"values":[{"y":"not a boolean"}]}""")
    }

    @Test
    fun `handles root scalars and arrays without inferred business constraints`() {
        for (input in listOf("null", "true", "\"text\"", "42", "[]", "{}")) {
            val result = tool.run(request(input))
            assertAccepted(result.output, input)
        }
        assertAccepted(tool.run(request("42")).output, "3.5")
        assertAccepted(tool.run(request("[]")).output, """[null,{"new":1}]""")
    }

    @Test
    fun `rejects invalid input and respects cancellation`() {
        val invalid = listOf(
            """{"a":1,"a":2}""",
            """{"\uD800":1}""",
            (0..10_000).joinToString(",", "[", "]"),
            "[".repeat(130) + "0" + "]".repeat(130),
            " ".repeat(1024 * 1024 + 1)
        )
        for (input in invalid) {
            assertTrue(tool.validate(request(input)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request(input)) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request("{}", cancelled)) }
    }

    @Test
    fun `enforces the actual output limit for deeply nested wide objects`() {
        val entries = (1..9_000).joinToString(",") { "\"k$it\":0" }
        val input = "{\"x\":".repeat(125) + "{$entries}" + "}".repeat(125)
        val failure = assertFailsWith<IllegalArgumentException> { tool.run(request(input)) }
        assertTrue(failure.message.orEmpty().contains("4 MiB"))
    }

    @Test
    fun `accepts the nesting boundary and can cancel while generating`() {
        val input = "{\"x\":".repeat(128) + "null" + "}".repeat(128)
        assertAccepted(tool.run(request(input)).output, input)
        val token = object : CancellationToken {
            private var checks = 0
            override val cancelled: Boolean get() = ++checks > 145
        }
        assertFailsWith<CancellationException> { tool.run(request(input, token)) }
    }

    private fun assertAccepted(schema: ByteArray, document: String) {
        val loaded = assertIs<JsonFormatterSchemaLoad.Loaded>(JsonFormatterSchema.load(schema.toString(Charsets.UTF_8)))
        assertTrue(JsonFormatterSchema.validate(loaded.schema, JsonFormatterSchema.readDocument(document)).isEmpty())
    }

    private fun assertRejected(schema: ByteArray, document: String) {
        val loaded = assertIs<JsonFormatterSchemaLoad.Loaded>(JsonFormatterSchema.load(schema.toString(Charsets.UTF_8)))
        assertTrue(JsonFormatterSchema.validate(loaded.schema, JsonFormatterSchema.readDocument(document)).isNotEmpty())
    }

    private fun request(input: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input.toByteArray(Charsets.UTF_8), null, mapOf("mode" to "GENERATE_SCHEMA"),
            Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    companion object {
        private val mapper = JsonMapper()
    }
}
