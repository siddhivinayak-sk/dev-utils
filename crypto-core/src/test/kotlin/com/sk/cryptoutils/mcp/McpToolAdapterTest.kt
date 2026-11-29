package com.sk.cryptoutils.mcp

import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class McpToolAdapterTest {

    private val mapper = JsonMapper.builder().build()
    private lateinit var operations: OperationRegistry
    private lateinit var engine: ExecutionEngine
    private lateinit var adapter: McpToolAdapter

    @BeforeEach
    fun setUp() {
        operations = OperationRegistry.createDefault()
        engine = ExecutionEngine(operations)
        adapter = McpToolAdapter(operations, engine)
    }

    @AfterEach
    fun tearDown() {
        engine.close()
    }

    @Test
    fun hashReturnsDigestWithoutError() {
        val result = adapter.run(
            def("hash"),
            node("""{"algorithm":"SHA-256","input":"abc","inputEncoding":"utf-8","outputEncoding":"hex"}""")
        )
        assertFalse(result.isError)
        assertEquals(SHA256_ABC, result.content.first().text)
    }

    @Test
    fun macGenerateThenVerifySucceeds() {
        val generated = adapter.run(
            def("mac"),
            node(
                """{"algorithm":"HmacSHA256","key":{"data":"$KEY_32","encoding":"hex"},""" +
                    """"input":"message","inputEncoding":"utf-8","outputEncoding":"hex"}"""
            )
        )
        assertFalse(generated.isError)
        val macHex = generated.content.first().text
        assertTrue(macHex.isNotEmpty())

        val verified = adapter.run(
            def("mac"),
            node(
                """{"algorithm":"HmacSHA256","direction":"reverse","key":{"data":"$KEY_32","encoding":"hex"},""" +
                    """"input":"message","inputEncoding":"utf-8","expectedValue":"$macHex","expectedEncoding":"hex"}"""
            )
        )
        assertFalse(verified.isError)
    }

    @Test
    fun symmetricEncryptReturnsCiphertextWithoutError() {
        val result = adapter.run(
            def("symmetric_encrypt"),
            node(
                """{"algorithm":"AES/GCM","key":{"data":"$KEY_16","encoding":"hex"},""" +
                    """"input":"hello world","inputEncoding":"utf-8","outputEncoding":"base64"}"""
            )
        )
        assertFalse(result.isError)
        assertTrue(result.content.first().text.isNotEmpty())
    }

    @Test
    fun encodeConvertRendersBase64() {
        val result = adapter.run(
            def("encode"),
            node(
                """{"algorithm":"convert","parameters":{"scheme":"BASE64"},""" +
                    """"input":"foo","inputEncoding":"utf-8","outputEncoding":"utf-8"}"""
            )
        )
        assertFalse(result.isError)
        assertEquals("Zm9v", result.content.first().text)
    }

    @Test
    fun generateUuidsReturnsValuesWithoutError() {
        val result = adapter.run(
            def("generate_key"),
            node("""{"algorithm":"uuid-v4","parameters":{"count":2},"outputEncoding":"utf-8"}""")
        )
        assertFalse(result.isError)
        assertEquals(2, result.content.first().text.lines().size)
    }

    @Test
    fun generateRandomBytesUsesDefaultsWithoutError() {
        val result = adapter.run(
            def("generate_key"),
            node("""{"algorithm":"random-bytes","outputEncoding":"utf-8"}""")
        )
        assertFalse(result.isError)
        assertTrue(result.content.first().text.isNotEmpty())
    }

    @Test
    fun integrityFailureIsReportedAsError() {
        val result = adapter.run(
            def("symmetric_decrypt"),
            node(
                """{"algorithm":"AES/GCM","key":{"data":"$KEY_16","encoding":"hex"},""" +
                    """"input":"AAAAAAAAAAAAAAAAAAAAAA==","inputEncoding":"base64"}"""
            )
        )
        assertTrue(result.isError)
    }

    @Test
    fun validationFailureIsReportedAsError() {
        val result = adapter.run(
            def("mac"),
            node(
                """{"algorithm":"HmacSHA256","direction":"reverse","key":{"data":"$KEY_32","encoding":"hex"},""" +
                    """"input":"message","inputEncoding":"utf-8"}"""
            )
        )
        assertTrue(result.isError)
    }

    @Test
    fun argumentsMustBeObject() {
        assertThrows<McpToolCallException> {
            adapter.run(def("hash"), node("\"not-an-object\""))
        }
    }

    @Test
    fun missingAlgorithmIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(def("hash"), node("""{"input":"abc"}"""))
        }
    }

    @Test
    fun unknownAlgorithmIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(def("hash"), node("""{"algorithm":"NOPE","input":"abc"}"""))
        }
    }

    @Test
    fun missingInputIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(def("hash"), node("""{"algorithm":"SHA-256"}"""))
        }
    }

    @Test
    fun missingRequiredKeyIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("mac"),
                node("""{"algorithm":"HmacSHA256","input":"message","inputEncoding":"utf-8"}""")
            )
        }
    }

    @Test
    fun badDirectionIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("mac"),
                node(
                    """{"algorithm":"HmacSHA256","direction":"sideways",""" +
                        """"key":{"data":"$KEY_32","encoding":"hex"},"input":"message"}"""
                )
            )
        }
    }

    @Test
    fun badEncodingIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("hash"),
                node("""{"algorithm":"SHA-256","input":"zz","inputEncoding":"hex"}""")
            )
        }
    }

    @Test
    fun unsupportedEncodingTokenIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("hash"),
                node("""{"algorithm":"SHA-256","input":"abc","inputEncoding":"morse"}""")
            )
        }
    }

    @Test
    fun macWithExplicitKeyFormatSucceeds() {
        val result = adapter.run(
            def("mac"),
            node(
                """{"algorithm":"HmacSHA256","key":{"data":"$KEY_32","encoding":"hex","format":"raw_hex"},""" +
                    """"input":"message","inputEncoding":"utf-8","outputEncoding":"hex"}"""
            )
        )
        assertFalse(result.isError)
    }

    @Test
    fun invalidKeyFormatIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("mac"),
                node(
                    """{"algorithm":"HmacSHA256","key":{"data":"$KEY_32","encoding":"hex","format":"weird"},""" +
                        """"input":"message"}"""
                )
            )
        }
    }

    @Test
    fun keyMustBeAnObject() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("mac"),
                node("""{"algorithm":"HmacSHA256","key":"not-object","input":"message"}""")
            )
        }
    }

    @Test
    fun keyDataIsRequired() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("mac"),
                node("""{"algorithm":"HmacSHA256","key":{"encoding":"hex"},"input":"message"}""")
            )
        }
    }

    @Test
    fun passwordGenerationWithBooleanAndIntegerParameters() {
        val result = adapter.run(
            def("generate_key"),
            node(
                """{"algorithm":"password","parameters":{"length":12,"count":1,""" +
                    """"lowercase":true,"uppercase":true,"digits":true,"symbols":false},"outputEncoding":"utf-8"}"""
            )
        )
        assertFalse(result.isError)
        assertEquals(12, result.content.first().text.trim().length)
    }

    @Test
    fun integerParameterFromStringIsAccepted() {
        val result = adapter.run(
            def("generate_key"),
            node("""{"algorithm":"uuid-v4","parameters":{"count":"3"},"outputEncoding":"utf-8"}""")
        )
        assertFalse(result.isError)
        assertEquals(3, result.content.first().text.lines().size)
    }

    @Test
    fun integerParameterOutOfRangeIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("generate_key"),
                node("""{"algorithm":"password","parameters":{"length":9999}}""")
            )
        }
    }

    @Test
    fun invalidChoiceParameterIsRejected() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("encode"),
                node("""{"algorithm":"convert","parameters":{"scheme":"NOPE"},"input":"foo"}""")
            )
        }
    }

    @Test
    fun parametersMustBeAnObject() {
        assertThrows<McpToolCallException> {
            adapter.run(
                def("hash"),
                node("""{"algorithm":"SHA-256","input":"abc","parameters":"nope"}""")
            )
        }
    }

    @Test
    fun symmetricEncryptWithAdditionalDataSucceeds() {
        val result = adapter.run(
            def("symmetric_encrypt"),
            node(
                """{"algorithm":"AES/GCM","key":{"data":"$KEY_16","encoding":"hex"},""" +
                    """"input":"hello","inputEncoding":"utf-8","additionalData":"YWFk","outputEncoding":"base64"}"""
            )
        )
        assertFalse(result.isError)
        assertTrue(result.content.first().text.isNotEmpty())
    }

    private fun def(name: String): McpToolDefinition =
        McpToolCatalog.defaults().first { it.name == name }

    private fun node(json: String): JsonNode = mapper.readTree(json)

    private companion object {
        const val SHA256_ABC =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val KEY_32 =
            "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
        const val KEY_16 = "000102030405060708090a0b0c0d0e0f"
    }
}
