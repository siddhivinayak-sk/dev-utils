package com.sk.devutils.mcp

import com.sk.cryptoutils.mcp.JsonRpcErrorCode
import com.sk.cryptoutils.mcp.McpToolCallException
import com.sk.cryptoutils.mcp.McpToolResult
import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.McpToolSelectorStore
import com.sk.cryptoutils.persist.store.StorageDirectory
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.PrivateAddressGuard
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.text.TextSuiteUtility
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class UtilityMcpToolAdapterTest {

    @TempDir
    lateinit var root: Path

    private val mapper = JsonMapper.builder().build()
    private val executors = ArrayList<UtilityExecutor>()

    @AfterTest
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private class FakeUtility(
        id: String,
        category: UtilityCategory,
        kind: InputKind,
        options: List<UtilityOption> = emptyList(),
        sensitive: Boolean = false,
        sideEffectAwareWhen: OptionCondition? = null,
        private val ready: UtilityReadiness = UtilityReadiness.Ready,
        private val validator: (UtilityRequest) -> List<UtilityFinding> = { emptyList() },
        private val action: (UtilityRequest) -> UtilityResult
    ) : Utility {
        val requests = ArrayList<UtilityRequest>()
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = "Fake $id",
            category = category,
            summary = "summary of $id",
            inputKind = kind,
            options = options,
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false,
            sensitiveInput = sensitive,
            sideEffectAwareWhen = sideEffectAwareWhen
        )

        override fun validate(request: UtilityRequest): List<UtilityFinding> = validator(request)

        override fun run(request: UtilityRequest): UtilityResult {
            synchronized(requests) { requests += request }
            return action(request)
        }

        override fun supportsStreaming(): Boolean = false
        override fun readiness(): UtilityReadiness = ready
    }

    private fun text(value: String, details: Map<String, String> = emptyMap()) =
        UtilityResult(value.toByteArray(), SyntaxStyle.NONE, details, emptyList(), null)

    private fun binary(bytes: ByteArray) =
        UtilityResult(bytes, SyntaxStyle.NONE, emptyMap(), emptyList(), null, OutputKind.BINARY, "pdf", "application/pdf")

    private fun echo(
        ready: UtilityReadiness = UtilityReadiness.Ready,
        action: (UtilityRequest) -> UtilityResult = { text(String(it.input).uppercase()) }
    ) = FakeUtility(
        "fake-echo", UtilityCategory.ENCODING, InputKind.TEXT,
        listOf(UtilityOption.TextField("token", "Token", "", false, secret = true), UtilityOption.Toggle("flag", "Flag", false)),
        ready = ready, action = action
    )

    private fun redactor(action: (UtilityRequest) -> UtilityResult = { binary(it.input.reversedArray()) }) =
        FakeUtility("pdf.redactor", UtilityCategory.PDF, InputKind.BINARY, action = action)

    private fun http(action: (UtilityRequest) -> UtilityResult) = FakeUtility(
        "http-client", UtilityCategory.NETWORK, InputKind.DUAL_TEXT,
        listOf(
            UtilityOption.Choice("method", "Method", listOf("GET", "POST"), "GET"),
            UtilityOption.TextField("url", "Url", "", true),
            UtilityOption.TextField("contentType", "Type", "", false),
            UtilityOption.TextField("bearer", "Bearer", "", false, secret = true),
            UtilityOption.Toggle("followRedirects", "Follow", true),
            UtilityOption.IntRange("timeoutSeconds", "Timeout", 1, 300, 30),
            UtilityOption.Toggle("allowPrivateAddress", "Private", false)
        ),
        sensitive = true, action = action
    )

    private fun adapter(
        utilities: List<Utility>,
        settings: McpAccessSettings = McpAccessSettings(),
        handlers: UtilityMcpSpecialHandlers = UtilityMcpSpecialHandlers(),
        adapterLimits: UtilityMcpAdapterLimits = UtilityMcpAdapterLimits(),
        disabled: Set<String> = emptySet()
    ): UtilityMcpToolAdapter {
        val registry = UtilityRegistry(utilities)
        val executor = UtilityExecutor(workerCount = 2)
        executors += executor
        return UtilityMcpToolAdapter(
            registry, executor, UtilityMcpToolCatalog.build(registry), { settings }, adapterLimits = adapterLimits,
            guard = PrivateAddressGuard { emptyList() }, handlers = handlers, disabledActionGroups = { disabled }
        )
    }

    private fun json(text: String): JsonNode = mapper.readTree(text)

    private fun McpToolResult.joined(): String = content.joinToString("\n") { it.text }

    private fun invalidParams(block: () -> Unit): String {
        val failure = assertFailsWith<McpToolCallException>(block = block)
        assertEquals(JsonRpcErrorCode.INVALID_PARAMS, failure.error.code)
        return failure.error.message
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun runsUtilityAndReturnsOutput() {
        val result = adapter(listOf(echo())).call("fake_echo", json("""{"input":"abc"}"""), "c")
        assertFalse(result.isError)
        assertEquals("ABC", result.content.first().text)
    }

    @Test
    fun recordedCertificateWritesCannotBeInvokedThroughMcp() {
        val utility = FakeUtility(
            CertificateDecoderTool.ID, UtilityCategory.INSPECTION, InputKind.TEXT,
            listOf(UtilityOption.Choice(CertificateDecoderTool.DOCUMENT_TYPE, "Type",
                listOf(CertificateDecoderTool.CERTIFICATE, CertificateDecoderTool.SIGN_CSR_RECORDED, CertificateDecoderTool.CA_RECOVER, CertificateDecoderTool.CA_INDEX, CertificateDecoderTool.CA_REVOKE, CertificateDecoderTool.CA_CRL_CREATE, CertificateDecoderTool.CA_CRL_RECOVER),
                CertificateDecoderTool.CERTIFICATE)),
            action = { error("must not execute") }
        )
        val adapter = adapter(listOf(utility))
        for (mode in listOf(CertificateDecoderTool.SIGN_CSR_RECORDED, CertificateDecoderTool.CA_REVOKE, CertificateDecoderTool.CA_CRL_CREATE)) {
            val result = adapter.call("certificate_decoder", json("""{"input":"x","documentType":"$mode"}"""), "c")
            assertTrue(result.isError)
            assertTrue(result.joined().contains("not available through MCP"))
        }
        assertTrue(utility.requests.isEmpty())
    }

    @Test
    fun recordedCertificateRecoveryAndIndexAreAvailableThroughMcp() {
        val utility = FakeUtility(
            CertificateDecoderTool.ID, UtilityCategory.INSPECTION, InputKind.TEXT,
            listOf(UtilityOption.Choice(CertificateDecoderTool.DOCUMENT_TYPE, "Type",
                listOf(CertificateDecoderTool.CA_RECOVER, CertificateDecoderTool.CA_INDEX, CertificateDecoderTool.CA_CRL_RECOVER),
                CertificateDecoderTool.CA_INDEX)),
            action = { text(it.options.getValue(CertificateDecoderTool.DOCUMENT_TYPE)) }
        )
        val adapter = adapter(listOf(utility))
        for (mode in listOf(CertificateDecoderTool.CA_RECOVER, CertificateDecoderTool.CA_INDEX, CertificateDecoderTool.CA_CRL_RECOVER)) {
            val result = adapter.call("certificate_decoder", json("""{"input":"","documentType":"$mode"}"""), "c")
            assertFalse(result.isError)
            assertEquals(mode, result.joined())
        }
    }

    @Test
    fun confirmedRevocationUsesItsDedicatedSideEffectAwareMcpTool() {
        val utility = FakeUtility(
            CertificateDecoderTool.ID,
            UtilityCategory.INSPECTION,
            InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice(
                    CertificateDecoderTool.DOCUMENT_TYPE,
                    "Type",
                    listOf(CertificateDecoderTool.CA_REVOKE),
                    CertificateDecoderTool.CA_REVOKE
                ),
                UtilityOption.TextField(CertificateDecoderTool.CA_OPERATION_ID, "Issuance UUID", "", false),
                UtilityOption.TextField(CertificateDecoderTool.CA_CERTIFICATE, "CA certificate", "", false),
                UtilityOption.Choice(CertificateDecoderTool.CA_REVOCATION_REASON, "Reason", listOf("KEY_COMPROMISE"), "KEY_COMPROMISE"),
                UtilityOption.Toggle(CertificateDecoderTool.CA_CONFIRM_REVOCATION, "Confirm revocation", false)
            ),
            sideEffectAwareWhen = OptionCondition.Equals(CertificateDecoderTool.DOCUMENT_TYPE, CertificateDecoderTool.CA_REVOKE),
            action = { text(it.options.getValue(CertificateDecoderTool.DOCUMENT_TYPE)) }
        )
        val adapter = adapter(listOf(utility))
        val result = adapter.call(
            "ca_mark_revoked",
            json("""{"caOperationId":"93e5e62f-c07d-4c3a-a0f6-8ca5ec2fbc47","caCertificate":"issuer-cert","caRevocationReason":"KEY_COMPROMISE","caConfirmRevocation":true}"""),
            "c"
        )
        assertFalse(result.isError)
        assertEquals(CertificateDecoderTool.CA_REVOKE, result.joined())
        assertTrue(utility.requests.single().executionId != null)
    }

    @Test
    fun certificateRehashAndRecoveryAreUnavailableThroughTheGeneralMcpAction() {
        val utility = FakeUtility(
            CertificateDecoderTool.ID,
            UtilityCategory.INSPECTION,
            InputKind.TEXT,
            options = listOf(
                UtilityOption.Choice(
                    CertificateDecoderTool.DOCUMENT_TYPE,
                    "Type",
                    listOf(CertificateDecoderTool.HASH_REHASH, CertificateDecoderTool.HASH_REHASH_RECOVER),
                    CertificateDecoderTool.HASH_REHASH
                ),
                UtilityOption.TextField(CertificateDecoderTool.REHASH_DIRECTORY, "Directory", "", false),
                UtilityOption.Choice(
                    CertificateDecoderTool.REHASH_MODE,
                    "Mode",
                    listOf("symlink", "copy"),
                    "symlink"
                ),
                UtilityOption.Toggle(CertificateDecoderTool.REHASH_CONFIRM, "Confirm", false),
                UtilityOption.TextField(CertificateDecoderTool.REHASH_OPERATION_ID, "Operation UUID", "", false)
            ),
            sideEffectAwareWhen = OptionCondition.Equals(CertificateDecoderTool.DOCUMENT_TYPE, CertificateDecoderTool.HASH_REHASH),
            action = { text("unexpected") }
        )
        val adapter = adapter(listOf(utility))
        val arguments = listOf(
            """{"input":"","documentType":"hash-directory-rehash","rehashDirectory":"C:\\temp","rehashMode":"copy","rehashConfirm":true}""",
            """{"input":"","documentType":"hash-directory-recovery","rehashOperationId":""}"""
        )
        for (request in arguments) {
            val result = adapter.call("certificate_decoder", json(request), "c")
            assertTrue(result.isError)
            assertTrue(result.joined().contains("desktop utility"))
        }
        assertTrue(utility.requests.isEmpty())
    }

    @Test
    fun invalidArgumentsNameTheArgument() {
        val adapter = adapter(listOf(echo()))
        assertTrue(invalidParams { adapter.call("fake_echo", json("""{"input":"a","bogus":1}"""), "c") }.contains("'bogus'"))
        assertTrue(invalidParams { adapter.call("fake_echo", json("""{"input":"a","flag":"yes"}"""), "c") }.contains("'flag'"))
        assertTrue(invalidParams { adapter.call("fake_echo", json("""{}"""), "c") }.contains("'input'"))
    }

    @Test
    fun secretsAreNotEchoedInErrorsOrActivityDetail() {
        val failing = echo(action = { throw IllegalStateException("cannot use hunter2secret here\n\tat com.example.Hidden") })
        val adapter = adapter(listOf(failing))
        val arguments = json("""{"input":"abc","token":"hunter2secret"}""")
        val result = adapter.call("fake_echo", arguments, "c")
        assertTrue(result.isError)
        val message = result.joined()
        assertFalse(message.contains("hunter2secret"))
        assertFalse(message.contains("at com."))
        assertTrue(message.contains("***"))
        val detail = adapter.activityDetail("fake_echo", arguments)
        assertFalse(detail.contains("hunter2secret"))
        assertTrue(detail.contains("token=***"))
    }

    @Test
    fun validationFindingForAnArgumentIsInvalidParams() {
        val rejecting = FakeUtility(
            "fake-echo", UtilityCategory.ENCODING, InputKind.TEXT, listOf(UtilityOption.Toggle("flag", "Flag", false)),
            validator = { listOf(UtilityFinding("flag", "not acceptable", emptyList(), null)) }, action = { text("x") }
        )
        val message = invalidParams { adapter(listOf(rejecting)).call("fake_echo", json("""{"input":"a"}"""), "c") }
        assertTrue(message.contains("'flag'"))
    }

    @Test
    fun unavailableUtilityNamesRemediation() {
        val unavailable = echo(ready = UtilityReadiness.Unavailable("engine missing", "Set the engine path in the OCR settings"))
        val result = adapter(listOf(unavailable)).call("fake_echo", json("""{"input":"a"}"""), "c")
        assertTrue(result.isError)
        assertTrue(result.joined().contains("engine missing"))
        assertTrue(result.joined().contains("Set the engine path in the OCR settings"))
    }

    @Test
    fun emptyAllowListRefusesPathsButAcceptsBase64() {
        val adapter = adapter(listOf(redactor()))
        val file = Files.write(root.resolve("in.pdf"), byteArrayOf(1, 2, 3))
        val message = invalidParams {
            adapter.call("pdf_redact", json("""{"inputPath":${quote(file)},"outputPath":${quote(root.resolve("o.pdf"))}}"""), "c")
        }
        assertTrue(message.contains("'inputPath'"))
        val outPath = invalidParams {
            adapter.call("pdf_redact", json("""{"inputBase64":"${b64(byteArrayOf(1))}","outputPath":${quote(root.resolve("o.pdf"))}}"""), "c")
        }
        assertTrue(outPath.contains("'outputPath'"))
    }

    private fun quote(path: Path): String = mapper.writeValueAsString(path.toString())

    @Test
    fun redactionWritesANewFileAndRefusesInputPathAndExistingFiles() {
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val input = Files.write(allowed.resolve("in.pdf"), byteArrayOf(1, 2, 3))
        val adapter = adapter(listOf(redactor()), McpAccessSettings(fileAllowList = listOf(allowed.toString())))
        val output = allowed.resolve("out.pdf")
        val result = adapter.call("pdf_redact", json("""{"inputPath":${quote(input)},"outputPath":${quote(output)}}"""), "c")
        assertFalse(result.isError)
        assertEquals(listOf<Byte>(3, 2, 1), Files.readAllBytes(output).toList())
        assertTrue(invalidParams {
            adapter.call("pdf_redact", json("""{"inputPath":${quote(input)},"outputPath":${quote(input)}}"""), "c")
        }.contains("'outputPath'"))
        assertTrue(invalidParams {
            adapter.call("pdf_redact", json("""{"inputPath":${quote(input)},"outputPath":${quote(output)}}"""), "c")
        }.contains("new file"))
        val outside = root.resolve("outside.pdf")
        assertTrue(invalidParams {
            adapter.call("pdf_redact", json("""{"inputPath":${quote(input)},"outputPath":${quote(outside)}}"""), "c")
        }.contains("'outputPath'"))
        val escape = allowed.toString() + java.io.File.separator + ".." + java.io.File.separator + "esc.pdf"
        assertTrue(invalidParams {
            adapter.call("pdf_redact", json("""{"inputPath":${quote(input)},"outputPath":${mapper.writeValueAsString(escape)}}"""), "c")
        }.contains("'outputPath'"))
    }

    @Test
    fun outputArgumentIsRequiredForNewFileTools() {
        val adapter = adapter(listOf(redactor()))
        assertTrue(invalidParams {
            adapter.call("pdf_redact", json("""{"inputBase64":"${b64(byteArrayOf(1))}"}"""), "c")
        }.contains("'outputPath'"))
    }

    @Test
    fun binaryResultIsBase64WhenSmall() {
        val create = FakeUtility("pdf.creator", UtilityCategory.PDF, InputKind.TEXT) { binary(byteArrayOf(9, 8, 7)) }
        val result = adapter(listOf(create)).call("pdf_create", json("""{"input":"hello"}"""), "c")
        assertFalse(result.isError)
        assertEquals(b64(byteArrayOf(9, 8, 7)), result.content.first().text)
        assertTrue(result.content[1].text.contains("base64"))
    }

    @Test
    fun oversizedBinaryResultIsWrittenToTheAllowList() {
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val create = FakeUtility("pdf.creator", UtilityCategory.PDF, InputKind.TEXT) { binary(ByteArray(5000) { 1 }) }
        val settings = McpAccessSettings(fileAllowList = listOf(allowed.toString()), maxResultBytes = 2048)
        val result = adapter(listOf(create), settings).call("pdf_create", json("""{"input":"hello"}"""), "c")
        assertFalse(result.isError)
        val written = Files.list(allowed).use { it.toList() }
        assertEquals(1, written.size)
        assertEquals(5000L, Files.size(written.first()))
        assertTrue(result.joined().contains("5000"))
        assertTrue(result.joined().contains(written.first().fileName.toString()))
    }

    @Test
    fun oversizedBinaryResultWithoutAllowListIsAnError() {
        val create = FakeUtility("pdf.creator", UtilityCategory.PDF, InputKind.TEXT) { binary(ByteArray(5000) { 1 }) }
        val result = adapter(listOf(create), McpAccessSettings(maxResultBytes = 2048)).call("pdf_create", json("""{"input":"hello"}"""), "c")
        assertTrue(result.isError)
        assertTrue(result.joined().contains("5000"))
    }

    @Test
    fun oversizedTextResultIsTruncatedWithNotice() {
        val big = echo(action = { text("x".repeat(10_000)) })
        val result = adapter(listOf(big), McpAccessSettings(maxResultBytes = 2048)).call("fake_echo", json("""{"input":"a"}"""), "c")
        assertFalse(result.isError)
        val total = result.content.sumOf { it.text.toByteArray().size }
        assertTrue(total <= 2048 + 64, "total $total")
        assertTrue(result.joined().contains("[truncated: showing"))
    }

    @Test
    fun readsInputFromAllowedPathOnly() {
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val inside = Files.writeString(allowed.resolve("a.txt"), "inside")
        val outside = Files.writeString(root.resolve("b.txt"), "outside")
        val tool = FakeUtility("fake-file", UtilityCategory.ENCODING, InputKind.TEXT_OR_FILE) { text(String(it.input)) }
        val adapter = adapter(listOf(tool), McpAccessSettings(fileAllowList = listOf(allowed.toString())))
        assertEquals("inside", adapter.call("fake_file", json("""{"inputPath":${quote(inside)}}"""), "c").content.first().text)
        assertTrue(invalidParams { adapter.call("fake_file", json("""{"inputPath":${quote(outside)}}"""), "c") }.contains("'inputPath'"))
        assertTrue(invalidParams { adapter.call("fake_file", json("""{"inputBase64":"!!!"}"""), "c") }.contains("'inputBase64'"))
    }

    @Test
    fun hostMustBeInTheAllowList() {
        val calls = AtomicInteger()
        val client = http { calls.incrementAndGet(); text("ok", mapOf("status" to "200", "headers" to "")) }
        val closed = adapter(listOf(client))
        assertTrue(invalidParams { closed.call("http_client", json("""{"url":"https://api.example.com/x"}"""), "c") }.contains("'url'"))
        val open = adapter(listOf(client), McpAccessSettings(hostAllowList = listOf("api.example.com")))
        assertFalse(open.call("http_client", json("""{"url":"https://api.example.com/x"}"""), "c").isError)
        assertTrue(invalidParams { open.call("http_client", json("""{"url":"https://other.example.com/x"}"""), "c") }.contains("'url'"))
        assertEquals(1, calls.get())
    }

    @Test
    fun privateAddressFlagIsServerEnforced() {
        val client = http { text("ok", mapOf("status" to "200", "headers" to "")) }
        val denied = adapter(listOf(client), McpAccessSettings(hostAllowList = listOf("127.0.0.1")))
        assertTrue(invalidParams {
            denied.call("http_client", json("""{"url":"http://127.0.0.1/x","allowPrivateAddress":true}"""), "c")
        }.contains("'url'"))
        val allowed = adapter(listOf(client), McpAccessSettings(hostAllowList = listOf("127.0.0.1"), allowPrivateAddresses = true))
        assertFalse(allowed.call("http_client", json("""{"url":"http://127.0.0.1/x"}"""), "c").isError)
        assertEquals("true", client.requests.last().options["allowPrivateAddress"])
        assertEquals("false", client.requests.last().options["followRedirects"])
    }

    @Test
    fun redirectsAreRecheckedAgainstTheAllowList() {
        val seen = ArrayList<String>()
        val client = http { request ->
            seen += request.options.getValue("url")
            when (request.options.getValue("url")) {
                "https://api.example.com/a" -> text("", mapOf("status" to "302", "headers" to "Location: /b\nServer: x"))
                "https://api.example.com/b" -> text("", mapOf("status" to "302", "headers" to "Location: https://evil.example.net/c"))
                else -> text("done", mapOf("status" to "200", "headers" to ""))
            }
        }
        val settings = McpAccessSettings(hostAllowList = listOf("api.example.com"))
        val result = adapter(listOf(client), settings).call("http_client", json("""{"url":"https://api.example.com/a"}"""), "c")
        assertTrue(result.isError)
        assertTrue(result.joined().contains("evil.example.net"))
        assertEquals(listOf("https://api.example.com/a", "https://api.example.com/b"), seen)
    }

    @Test
    fun allowedRedirectIsFollowedAndCredentialsStayOnTheSameHost() {
        val seen = ArrayList<UtilityRequest>()
        val client = http { request ->
            seen += request
            if (request.options.getValue("url").endsWith("/a")) {
                text("", mapOf("status" to "301", "headers" to "Location: https://cdn.example.com/z"))
            } else {
                text("done", mapOf("status" to "200", "headers" to ""))
            }
        }
        val settings = McpAccessSettings(hostAllowList = listOf("api.example.com", "cdn.example.com"))
        val result = adapter(listOf(client), settings)
            .call("http_client", json("""{"url":"https://api.example.com/a","bearer":"topsecretvalue"}"""), "c")
        assertEquals("done", result.content.first().text)
        assertEquals("topsecretvalue", seen[0].options["bearer"])
        assertEquals("", seen[1].options["bearer"])
    }

    @Test
    fun networkCallsAreCancelledAtTheConfiguredDuration() {
        val client = http { request ->
            while (!request.cancellation.cancelled) LockSupport.parkNanos(1_000_000)
            text("late")
        }
        val settings = McpAccessSettings(hostAllowList = listOf("api.example.com"))
        val limits = UtilityMcpAdapterLimits(networkTimeoutMillis = 300)
        val result = adapter(listOf(client), settings, adapterLimits = limits)
            .call("http_client", json("""{"url":"https://api.example.com/a"}"""), "c")
        assertTrue(result.isError)
        assertTrue(result.joined().contains("timed out"))
    }

    @Test
    fun networkResponseSizeIsCapped() {
        val client = http { text("x".repeat(500), mapOf("status" to "200", "headers" to "", "sizeBytes" to "500")) }
        val settings = McpAccessSettings(hostAllowList = listOf("api.example.com"))
        val limits = UtilityMcpAdapterLimits(maxNetworkResponseBytes = 100)
        val result = adapter(listOf(client), settings, adapterLimits = limits)
            .call("http_client", json("""{"url":"https://api.example.com/a"}"""), "c")
        assertTrue(result.isError)
        assertTrue(result.joined().contains("maximum response size"))
    }

    @Test
    fun captureToolsAcceptNoInterceptionArguments() {
        val started = AtomicInteger()
        val handlers = UtilityMcpSpecialHandlers(
            captureStart = { started.incrementAndGet(); "started" },
            captureList = { limit, _ -> "listed $limit" }
        )
        val adapter = adapter(listOf(http { text("ok") }), handlers = handlers)
        for (argument in listOf("interceptHttps", "bindAddress", "bypassList", "exportCa", "includeSecrets")) {
            assertTrue(invalidParams { adapter.call("http_capture_start", json("""{"$argument":true}"""), "c") }.contains(argument))
        }
        assertTrue(invalidParams { adapter.call("http_capture_list", json("""{"includeSecrets":true}"""), "c") }.contains("includeSecrets"))
        assertEquals("started", adapter.call("http_capture_start", json("{}"), "c").content.first().text)
        assertEquals("listed 5", adapter.call("http_capture_list", json("""{"limit":5}"""), "c").content.first().text)
        assertTrue(adapter.call("http_capture_stop", json("{}"), "c").isError)
    }

    @Test
    fun postmanImportAcceptsBase64AndAllowListedPath() {
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val file = Files.writeString(allowed.resolve("c.json"), "{\"info\":1}")
        val handlers = UtilityMcpSpecialHandlers(importPostman = { "imported ${it.size}" })
        val adapter = adapter(
            listOf(http { text("ok") }), McpAccessSettings(fileAllowList = listOf(allowed.toString())), handlers
        )
        assertEquals("imported 10", adapter.call("http_import_postman", json("""{"inputPath":${quote(file)}}"""), "c").content.first().text)
        val base64 = b64("{}".toByteArray())
        assertEquals("imported 2", adapter.call("http_import_postman", json("""{"inputBase64":"$base64"}"""), "c").content.first().text)
        assertTrue(invalidParams { adapter.call("http_import_postman", json("""{"inputPath":${quote(root.resolve("x.json"))}}"""), "c") }.contains("'inputPath'"))
    }

    @Test
    fun clearedActionGroupIsRejectedAsDisabled() {
        val suite = TextSuiteUtility()
        val registry = UtilityRegistry(listOf(suite))
        val tool = UtilityMcpToolCatalog.build(registry).first { it.name == "text_transform" }
        val (group, ids) = tool.actionGroups.entries.first { it.value.isNotEmpty() }
        val executor = UtilityExecutor(workerCount = 1).also { executors += it }
        val adapter = UtilityMcpToolAdapter(
            registry, executor, UtilityMcpToolCatalog.build(registry), { McpAccessSettings() },
            disabledActionGroups = { setOf(group) }
        )
        val failure = assertFailsWith<McpToolCallException> {
            adapter.call("text_transform", json("""{"input":"a","action":"${ids.first()}"}"""), "c")
        }
        assertTrue(failure.error.message.contains("disabled"))
        val listed = adapter.call("text_list_actions", json("{}"), "c").joined()
        assertFalse(listed.lines().any { it.split(" | ").getOrNull(2) == group })
        assertTrue(listed.isNotBlank())
    }

    @Test
    fun accessSettingsComeFromThePersistedSelectorStore() {
        val location = StorageDirectory.locationIn(root.resolve("store"))
        val opened = DatabaseBootstrap(appVersion = "test").open(location)
        opened.connection.use { connection ->
            val store = McpToolSelectorStore(connection)
            store.saveFileAllowList(listOf(root.toString()))
            store.saveHostAllowList(listOf("*.example.com"))
            store.saveMaxResultBytes(4096)
            store.saveAllowPrivateAddresses(true)
            val settings = McpAccessSettings.provider(store)()
            assertEquals(listOf(root.toString()), settings.fileAllowList)
            assertEquals(listOf("*.example.com"), settings.hostAllowList)
            assertEquals(4096L, settings.maxResultBytes)
            assertTrue(settings.allowPrivateAddresses)
            assertEquals(settings, McpAccessSettings.of(store.load()))
        }
    }
}
