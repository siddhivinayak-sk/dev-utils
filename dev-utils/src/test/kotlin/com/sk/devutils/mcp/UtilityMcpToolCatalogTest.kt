package com.sk.devutils.mcp

import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.generate.UuidTool
import com.sk.devutils.util.http.HttpClientUtility
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.inspect.JvmSecurityAuditTool
import com.sk.devutils.util.jose.JoseComboUtility
import com.sk.devutils.util.jwks.JwksConverterUtility
import com.sk.devutils.util.notes.NotesUtility
import com.sk.devutils.util.pdf.PdfAValidatorTool
import com.sk.devutils.util.pdf.PdfARepairerTool
import com.sk.devutils.util.pdf.PdfCreatorTool
import com.sk.devutils.util.pdf.PdfExtractorTool
import com.sk.devutils.util.pdf.PdfFormsTool
import com.sk.devutils.util.pdf.PdfOcrTool
import com.sk.devutils.util.pdf.PdfOrganizerTool
import com.sk.devutils.util.pdf.PdfRedactorTool
import com.sk.devutils.util.pdf.PdfSecurityTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.text.TextSuiteUtility
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UtilityMcpToolCatalogTest {

    private val registry = UtilityRegistry(
        listOf(
            Base64Tool(), UuidTool(), JwtInspectorTool(),
            JoseComboUtility(), JwksConverterUtility(),
            PdfCreatorTool(), PdfExtractorTool(), PdfOrganizerTool(), PdfFormsTool(), PdfAValidatorTool(),
            PdfARepairerTool(), PdfSecurityTool(), PdfRedactorTool(), PdfOcrTool(),
            TextSuiteUtility(), HttpClientUtility(), KeystoreTool(), CertificateDecoderTool(), JvmSecurityAuditTool(), NotesUtility { null }
        )
    )

    private val tools = UtilityMcpToolCatalog.build(registry)

    private fun strings(node: tools.jackson.databind.JsonNode): List<String> {
        val result = ArrayList<String>()
        for (child in node) result.add(child.asString())
        return result
    }

    private fun tool(name: String): UtilityMcpTool = assertNotNull(tools.firstOrNull { it.name == name }, name)

    @Test
    fun namesAreStableSnakeCase() {
        val names = tools.map { it.name }
        assertEquals(names.size, names.toSet().size)
        names.forEach { assertTrue(Regex("[a-z][a-z0-9_]*").matches(it), it) }
        listOf(
            "base64", "uuid", "jose_unwrap", "jose_wrap", "jwks_convert", "pdf_create", "pdf_extract", "pdf_organize",
            "pdf_forms", "pdf_a_validate", "pdf_a_repair", "pdf_security", "pdf_redact", "pdf_ocr", "text_transform",
            "text_list_actions", "http_client", "http_import_postman", "http_capture_start", "http_capture_stop",
            "http_capture_list", "notes_create", "notes_update", "notes_search", "notes_delete", "jwt_inspector",
            "certificate_decoder", "ca_record_sign", "ca_mark_revoked", "ca_create_recorded_crl"
        ).forEach { assertTrue(it in names, it) }
    }

    @Test
    fun descriptionLimitsHold() {
        for (tool in tools) {
            assertTrue(tool.description.isNotBlank())
            assertTrue(tool.description.length <= 200, tool.name)
            tool.inputSchema.get("properties").properties().forEach { (key, property) ->
                assertTrue(property.get("description").asString().length <= 100, "${tool.name}.$key")
            }
        }
    }

    @Test
    fun everyToolHasAllFiveAnnotationFields() {
        for (tool in tools) {
            assertTrue(tool.annotations.title.isNotBlank())
            assertEquals(tool.defaultEnabled, tool.toMcpTool().defaultEnabled)
        }
    }

    @Test
    fun annotationsFollowTheCatalogue() {
        assertTrue(tool("base64").annotations.readOnlyHint)
        assertFalse(tool("base64").annotations.openWorldHint)
        assertTrue(tool("jwks_convert").annotations.openWorldHint)
        assertTrue(tool("http_client").annotations.openWorldHint)
        for (name in listOf("pdf_redact", "pdf_a_repair", "pdf_ocr")) {
            val annotations = tool(name).annotations
            assertFalse(annotations.readOnlyHint)
            assertTrue(annotations.destructiveHint)
            assertFalse(annotations.openWorldHint)
        }
        assertFalse(tool("http_import_postman").annotations.readOnlyHint)
        assertFalse(tool("http_import_postman").annotations.destructiveHint)
        assertFalse(tool("http_import_postman").annotations.openWorldHint)
        assertTrue(tool("http_capture_start").annotations.openWorldHint)
        assertTrue(tool("http_capture_stop").annotations.openWorldHint)
        assertTrue(tool("http_capture_list").annotations.readOnlyHint)
        assertFalse(tool("http_capture_list").annotations.openWorldHint)
        assertTrue(tool("text_transform").annotations.readOnlyHint)
        assertTrue(tool("notes_update").annotations.destructiveHint)
        assertTrue(tool("notes_delete").annotations.destructiveHint)
        assertTrue(tool("notes_search").annotations.readOnlyHint)
        assertTrue(tool("pdf_security").annotations.destructiveHint)
        assertTrue(tool("pdf_extract").annotations.readOnlyHint)
        assertFalse(tool("uuid").annotations.idempotentHint)
        for (name in listOf("ca_record_sign", "ca_mark_revoked", "ca_create_recorded_crl")) {
            val annotations = tool(name).annotations
            assertFalse(annotations.readOnlyHint)
            assertTrue(annotations.destructiveHint)
            assertFalse(annotations.openWorldHint)
            assertTrue(annotations.idempotentHint)
        }
    }

    @Test
    fun defaultEnabledFollowsRequirement17Point13() {
        val disabled = setOf(
            "jwks_convert", "http_client", "http_import_postman", "http_capture_start", "http_capture_stop",
            "http_capture_list", "notes_create", "notes_update", "notes_search", "notes_delete", "pdf_security",
            "pdf_ocr", "pdf_redact", "pdf_a_repair", "jvm_security_audit",
            "ca_record_sign", "ca_mark_revoked", "ca_create_recorded_crl"
        )
        for (tool in tools) {
            assertEquals(tool.name !in disabled, tool.defaultEnabled, tool.name)
        }
    }

    @Test
    fun textTransformPublishesActionEnumAndGroups() {
        val suite = TextSuiteUtility()
        val ids = suite.catalog().actionIds().map { it.value }
        val action = tool("text_transform").inputSchema.get("properties").get("action")
        assertEquals(ids, strings(action.get("enum")))
        assertTrue("action" in strings(tool("text_transform").inputSchema.get("required")))
        assertEquals(ids.toSet(), tool("text_transform").actionGroups.values.flatten().toSet())
        val list = tool("text_list_actions")
        assertEquals(UtilityMcpToolRole.LIST_TEXT_ACTIONS, list.role)
        assertEquals(tool("text_transform").actionGroups.keys.toList(), strings(list.inputSchema.get("properties").get("group").get("enum")))
    }

    @Test
    fun secretOptionsAreMarked() {
        val http = tool("http_client")
        val bearer = http.inputSchema.get("properties").get("bearer")
        assertTrue(bearer.get("description").asString().endsWith(UtilityMcpToolSchema.SECRET_MARKER))
        assertTrue(bearer.get("x-secret").asBoolean())
        assertTrue("input" in http.secretArguments)
        assertFalse(tool("base64").secretArguments.isNotEmpty())
        val keystore = tool("keystore")
        assertTrue(setOf("password", "inputBase64").all { it in keystore.secretArguments })
        assertTrue(keystore.inputSchema.get("properties").has("outputPath"))
        val caSign = tool("ca_record_sign")
        assertTrue(setOf(CertificateDecoderTool.CA_PRIVATE_KEY, CertificateDecoderTool.CA_KEY_PASSWORD).all { it in caSign.secretArguments })
        assertFalse(caSign.inputSchema.get("properties").has(CertificateDecoderTool.DOCUMENT_TYPE))
        assertTrue(caSign.inputSchema.get("properties").has("input"))
        assertTrue(caSign.inputSchema.get("anyOf").any { "input" in strings(it.get("required")) })
    }

    @Test
    fun binaryToolsAcceptBase64WithSizeLimitAndPath() {
        val schema = tool("pdf_extract").inputSchema
        val base64 = schema.get("properties").get("inputBase64")
        assertEquals(UtilityMcpLimits().base64Length(), base64.get("maxLength").asLong())
        assertNotNull(schema.get("properties").get("inputPath"))
        assertFalse(schema.get("properties").has("input"))
        assertEquals(2, schema.get("anyOf").size())
        assertTrue(tool("pdf_extract").acceptsFilePaths)
        assertFalse(tool("uuid").acceptsFilePaths)
    }

    @Test
    fun newFilePdfToolsRequireOutputPath() {
        for (name in listOf("pdf_redact", "pdf_a_repair", "pdf_ocr")) {
            val schema = tool(name).inputSchema
            assertTrue("outputPath" in strings(schema.get("required")), name)
            assertTrue(tool(name).requiresOutputPath)
            assertFalse(schema.get("properties").has("enginePath"), name)
        }
        assertFalse(tool("pdf_create").requiresOutputPath)
        assertTrue(tool("pdf_create").inputSchema.get("properties").has("outputPath"))
    }

    @Test
    fun groupedToolsFixTheirOperationAndHideOthers() {
        val create = tool("notes_create")
        assertEquals("CREATE", create.fixedOptions["operation"])
        val properties = create.inputSchema.get("properties")
        assertFalse(properties.has("operation"))
        assertFalse(properties.has("format"))
        assertFalse(properties.has("id"))
        assertTrue(properties.has("title"))
        assertTrue("id" in strings(tool("notes_update").inputSchema.get("required")))
        val delete = tool("notes_delete").inputSchema.get("properties")
        assertFalse(delete.has("input"))
        assertTrue(delete.has("id"))
        assertEquals("unwrap", tool("jose_unwrap").fixedOptions["mode"])
        assertEquals("wrap", tool("jose_wrap").fixedOptions["mode"])
        assertFalse(tool("jose_wrap").inputSchema.get("properties").has("mode"))
    }

    @Test
    fun captureToolsTakeNoSecurityArguments() {
        for (name in listOf("http_capture_start", "http_capture_stop")) {
            assertEquals(0, tool(name).inputSchema.get("properties").size())
        }
        val keys = tool("http_capture_list").inputSchema.get("properties").propertyNames().toSet()
        assertEquals(setOf("limit", "filter"), keys)
    }

    @Test
    fun cryptoBridgedAndExcludedUtilitiesAreNotExposed() {
        val result = UtilityMcpToolCatalog.assemble(registry, exclusions = mapOf("uuid" to "needs a prompt"))
        assertFalse(result.tools.any { it.utilityId == "uuid" })
        assertEquals(listOf(UtilityMcpUnavailable("uuid", "needs a prompt")), result.unavailable)
    }

    @Test
    fun choiceAndRangeOptionsBecomeEnumAndBounds() {
        val organizer = tool("pdf_organize").inputSchema.get("properties")
        assertTrue(organizer.get("action").has("enum"))
        assertEquals("integer", organizer.get("size").get("type").asString())
        assertTrue(organizer.get("size").has("minimum"))
        assertEquals(false, tool("pdf_organize").inputSchema.get("additionalProperties").asBoolean(true))
    }
}
