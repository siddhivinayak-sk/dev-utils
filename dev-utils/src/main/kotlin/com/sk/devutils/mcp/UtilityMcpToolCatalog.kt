package com.sk.devutils.mcp

import com.sk.cryptoutils.mcp.McpToolAnnotations
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.text.TextSuiteUtility
import java.util.Locale
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

object UtilityMcpToolCatalog {

    const val JOSE_COMBO_ID = "jose-combo"
    const val NOTES_ID = "notes"
    const val TEXT_SUITE_ID = "text-suite"
    const val HTTP_CLIENT_ID = "http-client"

    val DEFAULT_EXCLUSIONS: Map<String, String> = emptyMap()

    private val nodes: JsonNodeFactory = JsonNodeFactory.instance

    private val nameOverrides: Map<String, String> = mapOf(
        "pdf.creator" to "pdf_create",
        "pdf.extractor" to "pdf_extract",
        "pdf.organizer" to "pdf_organize",
        "pdf.forms" to "pdf_forms",
        "pdf.pdfa-validator" to "pdf_a_validate",
        "pdf.pdfa-repairer" to "pdf_a_repair",
        "pdf.security" to "pdf_security",
        "pdf.redactor" to "pdf_redact",
        "pdf.ocr" to "pdf_ocr",
        "jwks-convert" to "jwks_convert",
        "http-client" to "http_client",
        "text-suite" to "text_transform"
    )

    private val binaryOutputIds: Set<String> = setOf(
        "pdf.creator", "pdf.organizer", "pdf.forms", "pdf.security", "pdf.redactor", "pdf.pdfa-repairer", "pdf.ocr",
        "image-convert", "image-compress", "gzip", "qr-generator", "keystore"
    )

    private val newFileOutputIds: Set<String> = setOf("pdf.redactor", "pdf.pdfa-repairer", "pdf.ocr")

    private val flags: Map<String, Flags> = mapOf(
        "jvm_security_audit" to Flags(readOnly = true, enabled = false),
        "jwks_convert" to Flags(readOnly = true, open = true, enabled = false),
        "pdf_create" to Flags(readOnly = false),
        "pdf_organize" to Flags(readOnly = false),
        "pdf_forms" to Flags(readOnly = false),
        "pdf_security" to Flags(readOnly = false, destructive = true, idempotent = false, enabled = false),
        "pdf_redact" to Flags(readOnly = false, destructive = true, enabled = false),
        "pdf_a_repair" to Flags(readOnly = false, destructive = true, enabled = false),
        "pdf_ocr" to Flags(readOnly = false, destructive = true, enabled = false),
        "http_client" to Flags(readOnly = false, idempotent = false, open = true, enabled = false),
        "http_import_postman" to Flags(readOnly = false, enabled = false),
        "http_capture_start" to Flags(readOnly = false, idempotent = false, open = true, enabled = false),
        "http_capture_stop" to Flags(readOnly = false, open = true, enabled = false),
        "http_capture_list" to Flags(readOnly = true, enabled = false),
        "notes_create" to Flags(readOnly = false, idempotent = false, enabled = false),
        "notes_update" to Flags(readOnly = false, destructive = true, enabled = false),
        "notes_search" to Flags(readOnly = true, enabled = false),
        "notes_delete" to Flags(readOnly = false, destructive = true, enabled = false),
        "ca_record_sign" to Flags(readOnly = false, destructive = true, enabled = false),
        "ca_mark_revoked" to Flags(readOnly = false, destructive = true, enabled = false),
        "ca_create_recorded_crl" to Flags(readOnly = false, destructive = true, enabled = false)
    )

    fun build(
        registry: UtilityRegistry,
        limits: UtilityMcpLimits = UtilityMcpLimits(),
        exclusions: Map<String, String> = DEFAULT_EXCLUSIONS
    ): List<UtilityMcpTool> = assemble(registry, limits, exclusions).tools

    fun assemble(
        registry: UtilityRegistry,
        limits: UtilityMcpLimits = UtilityMcpLimits(),
        exclusions: Map<String, String> = DEFAULT_EXCLUSIONS
    ): UtilityMcpCatalogResult {
        val tools = ArrayList<UtilityMcpTool>()
        val unavailable = ArrayList<UtilityMcpUnavailable>()
        val seen = HashSet<String>()
        for (utility in registry.listed()) {
            val id = utility.descriptor.id
            if (id.startsWith(CryptoUtilityCatalog.ID_PREFIX)) continue
            val reason = exclusions[id]
            if (reason != null) {
                unavailable += UtilityMcpUnavailable(id, reason)
                continue
            }
            for (tool in toolsFor(utility, limits)) {
                if (seen.add(tool.name)) tools += tool
            }
        }
        return UtilityMcpCatalogResult(tools, unavailable)
    }

    fun toolName(utilityId: String): String =
        nameOverrides[utilityId]
            ?: utilityId.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')

    private fun toolsFor(utility: Utility, limits: UtilityMcpLimits): List<UtilityMcpTool> {
        val descriptor = utility.descriptor
        return when (descriptor.id) {
            JOSE_COMBO_ID -> joseTools(utility, limits)
            CertificateDecoderTool.ID -> certificateTools(utility, limits)
            NOTES_ID -> notesTools(utility, limits)
            TEXT_SUITE_ID -> textTools(utility, limits)
            HTTP_CLIENT_ID -> listOf(runTool(utility, limits, Spec(toolName(descriptor.id), inputRequired = false))) + httpSpecials(descriptor)
            else -> listOf(runTool(utility, limits, Spec(toolName(descriptor.id))))
        }
    }

    private fun certificateTools(utility: Utility, limits: UtilityMcpLimits): List<UtilityMcpTool> {
        val general = runTool(utility, limits, Spec(toolName(utility.descriptor.id)))
        val actions = listOf(
            Spec(
                name = "ca_record_sign",
                title = "Record Certificate Issuance",
                description = "Sign a CSR and durably record its certificate by caller-provided operation UUID",
                fixed = mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR_RECORDED),
                requiredOptions = setOf(
                    CertificateDecoderTool.CA_OPERATION_ID,
                    CertificateDecoderTool.CA_CERTIFICATE,
                    CertificateDecoderTool.CA_PRIVATE_KEY,
                    CertificateDecoderTool.CA_CONFIRM_RECORDING,
                    CertificateDecoderTool.CONFIRM_SIGN
                )
            ),
            Spec(
                name = "ca_mark_revoked",
                title = "Mark Recorded Certificate Revoked",
                description = "Record an immutable local revocation reason for an issued certificate UUID",
                fixed = mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_REVOKE),
                acceptsInput = false,
                inputRequired = false,
                requiredOptions = setOf(
                    CertificateDecoderTool.CA_OPERATION_ID,
                    CertificateDecoderTool.CA_CERTIFICATE,
                    CertificateDecoderTool.CA_REVOCATION_REASON,
                    CertificateDecoderTool.CA_CONFIRM_REVOCATION
                )
            ),
            Spec(
                name = "ca_create_recorded_crl",
                title = "Create Recorded CRL",
                description = "Sign and durably record a CRL snapshot using a caller-provided operation UUID",
                fixed = mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_CRL_CREATE),
                acceptsInput = false,
                inputRequired = false,
                requiredOptions = setOf(
                    CertificateDecoderTool.CA_OPERATION_ID,
                    CertificateDecoderTool.CA_CERTIFICATE,
                    CertificateDecoderTool.CA_PRIVATE_KEY
                )
            )
        ).map { spec -> caSideEffectTool(utility, limits, spec) }
        return listOf(general) + actions
    }

    private fun caSideEffectTool(utility: Utility, limits: UtilityMcpLimits, spec: Spec): UtilityMcpTool {
        val descriptor = utility.descriptor
        val plan = UtilityMcpSchemaPlan(
            fixedOptions = spec.fixed,
            acceptsInput = spec.acceptsInput,
            inputRequired = spec.inputRequired,
            requiredOptions = spec.requiredOptions,
            limits = limits
        )
        val flag = flagsFor(spec.name, descriptor)
        val title = spec.title ?: descriptor.displayName
        return UtilityMcpTool(
            name = spec.name,
            title = title,
            description = UtilityMcpToolSchema.cap(spec.description ?: descriptor.summary, UtilityMcpToolSchema.MAX_TOOL_DESCRIPTION),
            utilityId = descriptor.id,
            category = descriptor.category,
            role = UtilityMcpToolRole.CA_SIDE_EFFECT,
            fixedOptions = spec.fixed,
            inputSchema = UtilityMcpToolSchema.build(descriptor, plan),
            annotations = annotations(title, flag),
            defaultEnabled = flag.enabled,
            secretArguments = UtilityMcpToolSchema.secretArguments(descriptor, plan),
            acceptsFilePaths = spec.acceptsInput && descriptor.inputKind.acceptsBinary,
            writesFiles = false,
            requiresOutputPath = false,
            networkAccess = false
        )
    }

    private fun joseTools(utility: Utility, limits: UtilityMcpLimits): List<UtilityMcpTool> = listOf(
        runTool(
            utility, limits,
            Spec(
                "jose_unwrap", "JOSE Unwrap", "Unwrap a JOSE token: decrypt a JWE, verify a JWS and validate JWT claims in one call",
                fixed = mapOf(MODE to "unwrap")
            )
        ),
        runTool(
            utility, limits,
            Spec(
                "jose_wrap", "JOSE Wrap", "Wrap a payload into a JOSE token: build a JWT, sign it as a JWS and optionally encrypt it as a JWE",
                fixed = mapOf(MODE to "wrap")
            )
        )
    )

    private fun notesTools(utility: Utility, limits: UtilityMcpLimits): List<UtilityMcpTool> = listOf(
        runTool(
            utility, limits,
            Spec("notes_create", "Create Note", "Create a note with a title, mode, tags and folder from the input text", fixed = mapOf(OPERATION to "CREATE"), inputRequired = false)
        ),
        runTool(
            utility, limits,
            Spec(
                "notes_update", "Update Note", "Update the note with the given id using the input text and the supplied fields",
                fixed = mapOf(OPERATION to "UPDATE"), inputRequired = false, requiredOptions = setOf("id")
            )
        ),
        runTool(
            utility, limits,
            Spec("notes_search", "Search Notes", "Search notes by the input text and list the matches", fixed = mapOf(OPERATION to "SEARCH"), inputRequired = false)
        ),
        runTool(
            utility, limits,
            Spec(
                "notes_delete", "Delete Note", "Move the note with the given id to the trash",
                fixed = mapOf(OPERATION to "DELETE"), acceptsInput = false, requiredOptions = setOf("id")
            )
        )
    )

    private fun textTools(utility: Utility, limits: UtilityMcpLimits): List<UtilityMcpTool> {
        val descriptor = utility.descriptor
        val catalog = (utility as? TextSuiteUtility)?.catalog()
        val groups = catalog?.groups()?.associate { group ->
            group.displayName to catalog.byGroup(group).map { it.id.value }
        }.orEmpty()
        val transform = runTool(
            utility, limits,
            Spec(
                toolName(descriptor.id), "Text Transform",
                "Apply one text action by Action_Id with its parameters to the input text and return the result",
                requiredOptions = setOf("action")
            )
        ).copy(actionGroups = groups)
        val schema = nodes.objectNode()
        schema.put("type", "object")
        val properties = nodes.objectNode()
        properties.set("query", UtilityMcpToolSchema.textProperty("Filter by words in the name, id, description or keywords"))
        properties.set("group", UtilityMcpToolSchema.enumProperty("Only list actions of this group", groups.keys.toList(), null))
        schema.set("properties", properties)
        schema.put("additionalProperties", false)
        val list = special(
            "text_list_actions", "List Text Actions",
            "List the Action_Ids of text_transform with name, group and a one-line description",
            descriptor, UtilityMcpToolRole.LIST_TEXT_ACTIONS, schema
        )
        return listOf(transform, list)
    }

    private fun httpSpecials(descriptor: UtilityDescriptor): List<UtilityMcpTool> {
        val importSchema = nodes.objectNode()
        importSchema.put("type", "object")
        val importProperties = nodes.objectNode()
        importProperties.set("input", UtilityMcpToolSchema.textProperty("Postman collection JSON text"))
        importProperties.set(
            UtilityMcpToolSchema.INPUT_BASE64,
            UtilityMcpToolSchema.textProperty("Postman collection as Base64").also {
                it.put("maxLength", UtilityMcpLimits().base64Length())
            }
        )
        importProperties.set(
            UtilityMcpToolSchema.INPUT_PATH,
            UtilityMcpToolSchema.textProperty("Absolute path of a Postman file inside the file allow-list")
        )
        importSchema.set("properties", importProperties)
        val alternatives = nodes.arrayNode()
        listOf("input", UtilityMcpToolSchema.INPUT_BASE64, UtilityMcpToolSchema.INPUT_PATH).forEach { key ->
            alternatives.add(nodes.objectNode().also { it.set("required", nodes.arrayNode().add(nodes.stringNode(key))) })
        }
        importSchema.set("anyOf", alternatives)
        importSchema.put("additionalProperties", false)
        val emptySchema = { nodes.objectNode().also { it.put("type", "object"); it.set("properties", nodes.objectNode()); it.put("additionalProperties", false) } }
        val listSchema = nodes.objectNode()
        listSchema.put("type", "object")
        val listProperties = nodes.objectNode()
        listProperties.set("limit", UtilityMcpToolSchema.integerProperty("Maximum number of exchanges to return", 1, 1000, 100))
        listProperties.set("filter", UtilityMcpToolSchema.textProperty("Only exchanges whose URL contains this text"))
        listSchema.set("properties", listProperties)
        listSchema.put("additionalProperties", false)
        return listOf(
            special(
                "http_import_postman", "Import Postman Collection",
                "Import a Postman collection from Base64 text or an allow-listed file path and return the import report",
                descriptor, UtilityMcpToolRole.HTTP_IMPORT_POSTMAN, importSchema, acceptsFilePaths = true
            ),
            special(
                "http_capture_start", "Start Traffic Capture",
                "Start the traffic capture proxy with the settings saved in the application",
                descriptor, UtilityMcpToolRole.HTTP_CAPTURE_START, emptySchema(), network = true
            ),
            special(
                "http_capture_stop", "Stop Traffic Capture",
                "Stop the traffic capture proxy",
                descriptor, UtilityMcpToolRole.HTTP_CAPTURE_STOP, emptySchema(), network = true
            ),
            special(
                "http_capture_list", "List Captured Traffic",
                "List captured exchanges with secrets masked",
                descriptor, UtilityMcpToolRole.HTTP_CAPTURE_LIST, listSchema
            )
        )
    }

    private fun special(
        name: String,
        title: String,
        description: String,
        descriptor: UtilityDescriptor,
        role: UtilityMcpToolRole,
        schema: ObjectNode,
        acceptsFilePaths: Boolean = false,
        network: Boolean = false
    ): UtilityMcpTool {
        val flag = flagsFor(name, descriptor)
        return UtilityMcpTool(
            name = name,
            title = title,
            description = UtilityMcpToolSchema.cap(description, UtilityMcpToolSchema.MAX_TOOL_DESCRIPTION),
            utilityId = descriptor.id,
            category = descriptor.category,
            role = role,
            fixedOptions = emptyMap(),
            inputSchema = schema,
            annotations = annotations(title, flag),
            defaultEnabled = flag.enabled,
            secretArguments = emptySet(),
            acceptsFilePaths = acceptsFilePaths,
            writesFiles = false,
            requiresOutputPath = false,
            networkAccess = network || flag.open
        )
    }

    private fun runTool(utility: Utility, limits: UtilityMcpLimits, spec: Spec): UtilityMcpTool {
        val descriptor = utility.descriptor
        val outputPath = descriptor.id in binaryOutputIds
        val plan = UtilityMcpSchemaPlan(
            fixedOptions = spec.fixed,
            acceptsInput = spec.acceptsInput,
            inputRequired = spec.inputRequired,
            requiredOptions = spec.requiredOptions,
            outputPath = outputPath,
            outputPathRequired = descriptor.id in newFileOutputIds,
            limits = limits
        )
        val flag = flagsFor(spec.name, descriptor)
        val title = spec.title ?: descriptor.displayName
        val schema = UtilityMcpToolSchema.build(descriptor, plan)
        return UtilityMcpTool(
            name = spec.name,
            title = title,
            description = UtilityMcpToolSchema.cap(spec.description ?: descriptor.summary, UtilityMcpToolSchema.MAX_TOOL_DESCRIPTION),
            utilityId = descriptor.id,
            category = descriptor.category,
            role = UtilityMcpToolRole.RUN_UTILITY,
            fixedOptions = spec.fixed,
            inputSchema = schema,
            annotations = annotations(title, flag),
            defaultEnabled = flag.enabled,
            secretArguments = UtilityMcpToolSchema.secretArguments(descriptor, plan),
            acceptsFilePaths = spec.acceptsInput && descriptor.inputKind.acceptsBinary,
            writesFiles = outputPath,
            requiresOutputPath = plan.outputPathRequired,
            networkAccess = flag.open
        )
    }

    private fun flagsFor(name: String, descriptor: UtilityDescriptor): Flags =
        flags[name] ?: when (descriptor.category) {
            UtilityCategory.NETWORK -> Flags(readOnly = false, idempotent = false, open = true, enabled = false)
            UtilityCategory.GENERATION -> Flags(idempotent = false)
            else -> Flags()
        }

    private fun annotations(title: String, flag: Flags): McpToolAnnotations =
        McpToolAnnotations(
            title = title,
            readOnlyHint = flag.readOnly,
            destructiveHint = flag.destructive,
            idempotentHint = flag.idempotent,
            openWorldHint = flag.open
        )

    private const val MODE = "mode"
    private const val OPERATION = "operation"

    private data class Flags(
        val readOnly: Boolean = true,
        val destructive: Boolean = false,
        val idempotent: Boolean = true,
        val open: Boolean = false,
        val enabled: Boolean = true
    )

    private data class Spec(
        val name: String,
        val title: String? = null,
        val description: String? = null,
        val fixed: Map<String, String> = emptyMap(),
        val acceptsInput: Boolean = true,
        val inputRequired: Boolean = true,
        val requiredOptions: Set<String> = emptySet()
    )
}
