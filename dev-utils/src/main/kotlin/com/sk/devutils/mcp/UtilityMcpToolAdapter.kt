package com.sk.devutils.mcp

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.mcp.JsonRpcError
import com.sk.cryptoutils.mcp.JsonRpcErrorCode
import com.sk.cryptoutils.mcp.McpExternalCaller
import com.sk.cryptoutils.mcp.McpToolCallException
import com.sk.cryptoutils.mcp.McpToolContent
import com.sk.cryptoutils.mcp.McpToolRegistry
import com.sk.cryptoutils.mcp.McpToolResult
import com.sk.devutils.app.UtilityExecutor
import com.sk.devutils.app.UtilityOutcome
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.http.HttpClientUtility
import com.sk.devutils.util.http.PrivateAddressGuard
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.jwks.JwksConverterUtility
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.text.TextSuiteUtility
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

data class UtilityMcpAdapterLimits(
    val networkTimeoutMillis: Long = DEFAULT_NETWORK_TIMEOUT_MILLIS,
    val maxNetworkResponseBytes: Long = DEFAULT_MAX_NETWORK_RESPONSE_BYTES,
    val maxRedirects: Int = DEFAULT_MAX_REDIRECTS
) {

    init {
        require(networkTimeoutMillis > 0) { "networkTimeoutMillis must be positive" }
        require(maxNetworkResponseBytes > 0) { "maxNetworkResponseBytes must be positive" }
        require(maxRedirects >= 0) { "maxRedirects must not be negative" }
    }

    companion object {
        const val DEFAULT_NETWORK_TIMEOUT_MILLIS: Long = 60_000L
        const val DEFAULT_MAX_NETWORK_RESPONSE_BYTES: Long = 10L * 1024 * 1024
        const val DEFAULT_MAX_REDIRECTS: Int = 10
    }
}

class UtilityMcpSpecialHandlers(
    val importPostman: ((ByteArray) -> String)? = null,
    val captureStart: (() -> String)? = null,
    val captureStop: (() -> String)? = null,
    val captureList: ((limit: Int, filter: String?) -> String)? = null
)

class UtilityMcpToolAdapter(
    private val utilities: UtilityRegistry,
    private val executor: UtilityExecutor,
    tools: List<UtilityMcpTool>,
    private val settings: () -> McpAccessSettings,
    private val limits: UtilityMcpLimits = UtilityMcpLimits(),
    private val adapterLimits: UtilityMcpAdapterLimits = UtilityMcpAdapterLimits(),
    private val guard: PrivateAddressGuard = PrivateAddressGuard(),
    private val handlers: UtilityMcpSpecialHandlers = UtilityMcpSpecialHandlers(),
    private val disabledActionGroups: () -> Set<String> = { emptySet() }
) {

    private val toolsByName: Map<String, UtilityMcpTool> = tools.associateBy { it.name }

    fun tools(): List<UtilityMcpTool> = toolsByName.values.toList()

    fun caller(): McpExternalCaller = { name, arguments, clientAddress -> call(name, arguments, clientAddress) }

    fun registerWith(registry: McpToolRegistry) {
        registry.registerExternal(toolsByName.values.map { it.toMcpTool() }, caller())
    }

    fun activityDetail(toolName: String, arguments: JsonNode?): String {
        val tool = toolsByName[toolName]
        val names = arguments?.takeIf { it.isObject }?.properties()?.map { (key, _) ->
            if (tool != null && key in tool.secretArguments) "$key=***" else key
        }.orEmpty()
        return if (names.isEmpty()) toolName else "$toolName ${names.joinToString(" ")}"
    }

    @Suppress("UNUSED_PARAMETER")
    fun call(name: String, arguments: JsonNode?, clientAddress: String): McpToolResult {
        val tool = toolsByName[name]
            ?: throw McpToolCallException(JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "no MCP tool named '$name'"))
        val args = UtilityMcpArgumentValidator.validate(tool, arguments)
        val secrets = secretValues(tool, args)
        return try {
            when (tool.role) {
                UtilityMcpToolRole.RUN_UTILITY -> runUtility(tool, args, secrets)
                UtilityMcpToolRole.CA_SIDE_EFFECT -> runUtility(tool, args, secrets)
                UtilityMcpToolRole.LIST_TEXT_ACTIONS -> listTextActions(tool, args)
                UtilityMcpToolRole.HTTP_IMPORT_POSTMAN -> importPostman(tool, args)
                UtilityMcpToolRole.HTTP_CAPTURE_START -> special(tool, handlers.captureStart)
                UtilityMcpToolRole.HTTP_CAPTURE_STOP -> special(tool, handlers.captureStop)
                UtilityMcpToolRole.HTTP_CAPTURE_LIST -> captureList(tool, args)
            }
        } catch (failure: McpToolCallException) {
            throw failure
        } catch (failure: Exception) {
            toolError("tool '${tool.name}' failed: ${scrub(summary(failure), secrets)}")
        }
    }

    private fun runUtility(tool: UtilityMcpTool, args: ObjectNode, secrets: List<String>): McpToolResult {
        val utility = utilities.find(tool.utilityId)
            ?: return toolError("tool '${tool.name}' is unavailable: utility '${tool.utilityId}' is not registered")
        val readiness = utility.readiness()
        if (readiness is UtilityReadiness.Unavailable) {
            return toolError("tool '${tool.name}' is unavailable: ${readiness.reason}. ${readiness.remediation}")
        }
        checkActionGroup(tool, args)
        val access = settings()
        val files = FileAllowList(access.fileAllowList)
        val network = utility.descriptor.id == HTTP_CLIENT_ID || utility.descriptor.id == JWKS_ID
        val inputLimit = minOf(executor.limitsFor(utility).maxInputBytes, limits.maxBinaryInputBytes.coerceAtLeast(1))
        val inputs = readInputs(tool, args, files, inputLimit, secondary = true)
        val outputPath = resolveOutput(tool, args, files, inputs.path)
        val options = buildOptions(tool, utility, args)
        if (utility.descriptor.id == CertificateDecoderTool.ID &&
            options[CertificateDecoderTool.DOCUMENT_TYPE] in setOf(
                CertificateDecoderTool.HASH_REHASH,
                CertificateDecoderTool.HASH_REHASH_RECOVER
            )
        ) {
            return toolError("Certificate hash-directory mutation and recovery are available only in the desktop utility")
        }
        val caWriteModes = setOf(
            CertificateDecoderTool.SIGN_CSR_RECORDED,
            CertificateDecoderTool.CA_REVOKE,
            CertificateDecoderTool.CA_CRL_CREATE
        )
        val caWriteMode = options[CertificateDecoderTool.DOCUMENT_TYPE]
        if (tool.role == UtilityMcpToolRole.CA_SIDE_EFFECT &&
            (tool.utilityId != CertificateDecoderTool.ID ||
                tool.fixedOptions[CertificateDecoderTool.DOCUMENT_TYPE] !in caWriteModes ||
                tool.fixedOptions[CertificateDecoderTool.DOCUMENT_TYPE] != caWriteMode)
        ) {
            return toolError("The fixed CA MCP action is invalid")
        }
        if (utility.descriptor.id == CertificateDecoderTool.ID && caWriteMode in caWriteModes &&
            tool.role != UtilityMcpToolRole.CA_SIDE_EFFECT
        ) {
            return toolError("Recorded certificate issuance, local revocation and CRL creation are not available through MCP's general action; use their dedicated MCP tools")
        }
        val hosts = HostAllowList(access.hostAllowList, access.allowPrivateAddresses, guard)
        val follow = enforceNetwork(tool, utility, args, options, inputs, hosts, access)
        val request = UtilityRequest(
            input = inputs.primary,
            secondaryInput = inputs.secondary,
            options = options,
            charset = StandardCharsets.UTF_8,
            cancellation = CancellationToken.NEVER,
            progress = ProgressSink.IGNORED
        )
        val outcome = if (network) runNetwork(utility, request, hosts, follow) else execute(utility, request, false)
        return present(tool, utility, outcome, outputPath, files, access, secrets, network, hosts)
    }

    private fun present(
        tool: UtilityMcpTool,
        utility: Utility,
        outcome: UtilityOutcome,
        outputPath: Path?,
        files: FileAllowList,
        access: McpAccessSettings,
        secrets: List<String>,
        network: Boolean,
        hosts: HostAllowList
    ): McpToolResult =
        when (outcome) {
            is UtilityOutcome.Succeeded -> {
                val rejected = if (network) networkRejection(tool, utility, outcome.result, hosts) else null
                rejected?.let { toolError(scrub(it, secrets)) }
                    ?: success(tool, outcome.result, outputPath, files, access, secrets)
            }
            is UtilityOutcome.ValidationFailed -> {
                val keyed = outcome.findings.firstOrNull { it.optionKey != null && toolHasArgument(tool, it.optionKey) }
                if (keyed != null) {
                    val allowed = if (keyed.optionKey in tool.secretArguments || keyed.allowedValues.isEmpty()) {
                        ""
                    } else {
                        " (allowed: ${keyed.allowedValues.joinToString(", ")})"
                    }
                    throw UtilityMcpArgumentValidator.invalidParams(
                        tool.name, keyed.optionKey!!, scrub(keyed.reason, secrets) + allowed
                    )
                }
                toolError("tool '${tool.name}' rejected the input: " + scrub(outcome.findings.joinToString("; ") { it.reason }, secrets))
            }
            is UtilityOutcome.Failed ->
                toolError("tool '${tool.name}' failed: ${scrub(firstLine(outcome.message), secrets)}")
            is UtilityOutcome.Cancelled -> toolError("tool '${tool.name}' was cancelled")
            is UtilityOutcome.TimedOut ->
                toolError("tool '${tool.name}' timed out after ${outcome.timeoutMillis} ms and was cancelled")
            is UtilityOutcome.ResourceLimitExceeded ->
                toolError("tool '${tool.name}' input of ${outcome.inputBytes} bytes exceeds the limit of ${outcome.limitBytes} bytes")
        }

    private fun toolHasArgument(tool: UtilityMcpTool, key: String): Boolean =
        tool.inputSchema.get("properties")?.has(key) == true

    private fun networkRejection(
        tool: UtilityMcpTool,
        utility: Utility,
        result: UtilityResult,
        hosts: HostAllowList
    ): String? {
        val maxResponse = adapterLimits.maxNetworkResponseBytes
        val size = result.details["sizeBytes"]?.toLongOrNull() ?: result.output.size.toLong()
        if (size > maxResponse || result.output.size.toLong() > maxResponse) {
            return "tool '${tool.name}' response exceeds the maximum response size of $maxResponse bytes"
        }
        if (utility.descriptor.id == JWKS_ID) {
            for (key in listOf("resolvedUrl", "discoveryUrl")) {
                val url = result.details[key] ?: continue
                val access = hosts.check(url)
                if (access is HostAccess.Refused) {
                    return "tool '${tool.name}' was redirected to a host that is refused: ${access.reason}"
                }
            }
        }
        return null
    }

    private fun enforceNetwork(
        tool: UtilityMcpTool,
        utility: Utility,
        args: ObjectNode,
        options: MutableMap<String, String>,
        inputs: Inputs,
        hosts: HostAllowList,
        access: McpAccessSettings
    ): Boolean {
        when (utility.descriptor.id) {
            HTTP_CLIENT_ID -> {
                val url = options[HttpClientUtility.OPTION_URL].orEmpty().trim()
                if (url.contains("{{")) {
                    throw UtilityMcpArgumentValidator.invalidParams(tool.name, "url", "must not contain variable references")
                }
                val check = hosts.check(url)
                if (check is HostAccess.Refused) {
                    throw UtilityMcpArgumentValidator.invalidParams(tool.name, "url", check.reason)
                }
                options[HttpClientUtility.OPTION_ALLOW_PRIVATE] = access.allowPrivateAddresses.toString()
                val seconds = (adapterLimits.networkTimeoutMillis / 1000).coerceAtLeast(1)
                val requested = options[HttpClientUtility.OPTION_TIMEOUT]?.toLongOrNull() ?: seconds
                options[HttpClientUtility.OPTION_TIMEOUT] = minOf(requested, seconds).toString()
                val follow = args.get(HttpClientUtility.OPTION_FOLLOW_REDIRECTS)?.let { it.isBoolean && it.booleanValue() }
                    ?: (options[HttpClientUtility.OPTION_FOLLOW_REDIRECTS] != "false")
                options[HttpClientUtility.OPTION_FOLLOW_REDIRECTS] = "false"
                return follow
            }
            JWKS_ID -> {
                options[JwksConverterUtility.OPTION_CONFIRM_PRIVATE] = access.allowPrivateAddresses.toString()
                val text = String(inputs.primary, StandardCharsets.UTF_8).trim().removePrefix("\uFEFF").trim()
                val looksLikeJson = text.startsWith("{") || text.startsWith("[")
                if (text.isNotEmpty() && !looksLikeJson) {
                    val check = hosts.check(text)
                    if (check is HostAccess.Refused && check.reason != HostAllowList.INVALID_URL) {
                        throw UtilityMcpArgumentValidator.invalidParams(tool.name, "input", check.reason)
                    }
                }
                return false
            }
        }
        return false
    }

    private fun runNetwork(utility: Utility, base: UtilityRequest, hosts: HostAllowList, follow: Boolean): UtilityOutcome {
        var request = base
        var hops = 0
        while (true) {
            val outcome = execute(utility, request, true)
            if (!follow || outcome !is UtilityOutcome.Succeeded || utility.descriptor.id != HTTP_CLIENT_ID) return outcome
            val status = outcome.result.details["status"]?.toIntOrNull() ?: return outcome
            if (status !in REDIRECT_STATUSES) return outcome
            val location = locationOf(outcome.result.details["headers"]) ?: return outcome
            val current = request.options.getValue(HttpClientUtility.OPTION_URL).trim()
            val next = try {
                URI(current).resolve(location.trim())
            } catch (_: URISyntaxException) {
                return failed(utility, outcome, "redirect location is not a valid URL")
            } catch (_: IllegalArgumentException) {
                return failed(utility, outcome, "redirect location is not a valid URL")
            }
            val access = hosts.check(next.toString())
            if (access is HostAccess.Refused) {
                return failed(utility, outcome, "redirect to host '${next.host}' refused: ${access.reason}")
            }
            hops++
            if (hops > adapterLimits.maxRedirects) {
                return failed(utility, outcome, "more than ${adapterLimits.maxRedirects} redirects")
            }
            request = redirected(request, current, next, status)
        }
    }

    private fun failed(utility: Utility, outcome: UtilityOutcome, message: String): UtilityOutcome =
        UtilityOutcome.Failed(
            utilityId = utility.descriptor.id,
            elapsedMillis = outcome.elapsedMillis,
            exceptionType = IllegalStateException::class.java.name,
            message = message
        )

    private fun redirected(request: UtilityRequest, current: String, next: URI, status: Int): UtilityRequest {
        val options = request.options.toMutableMap()
        options[HttpClientUtility.OPTION_URL] = next.toString()
        var primary = request.input
        var secondary = request.secondaryInput
        val method = options[HttpClientUtility.OPTION_METHOD]?.uppercase(Locale.ROOT) ?: "GET"
        val dropBody = (status == 303 && method != "GET" && method != "HEAD") ||
            ((status == 301 || status == 302) && method == "POST")
        if (dropBody) {
            options[HttpClientUtility.OPTION_METHOD] = "GET"
            options[HttpClientUtility.OPTION_CONTENT_TYPE] = ""
            primary = ByteArray(0)
        }
        val previousHost = hostOf(current)
        if (previousHost == null || !previousHost.equals(next.host, ignoreCase = true)) {
            options[HttpClientUtility.OPTION_BEARER] = ""
            secondary = null
        }
        return request.copy(input = primary, secondaryInput = secondary, options = options)
    }

    private fun hostOf(url: String): String? =
        try {
            URI(url).host
        } catch (_: URISyntaxException) {
            null
        }

    private fun locationOf(headers: String?): String? =
        headers?.lineSequence()
            ?.firstOrNull { it.startsWith("Location:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun execute(utility: Utility, request: UtilityRequest, network: Boolean): UtilityOutcome {
        val execution = executor.submit(utility, request)
        if (!network) return execution.outcome.join()
        val timeout = adapterLimits.networkTimeoutMillis
        return try {
            execution.outcome.get(timeout, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            execution.cancel()
            UtilityOutcome.TimedOut(utility.descriptor.id, timeout, timeout)
        } catch (_: InterruptedException) {
            execution.cancel()
            Thread.currentThread().interrupt()
            UtilityOutcome.Cancelled(utility.descriptor.id, 0L)
        }
    }

    private fun checkActionGroup(tool: UtilityMcpTool, args: ObjectNode) {
        if (tool.actionGroups.isEmpty()) return
        val action = args.get("action")?.stringValue() ?: return
        val disabled = disabledActionGroups()
        val group = tool.actionGroups.entries.firstOrNull { action in it.value }?.key ?: return
        if (group in disabled) {
            throw McpToolCallException(
                JsonRpcError(JsonRpcErrorCode.METHOD_NOT_FOUND, "MCP tool '${tool.name}' is disabled for action group '$group'")
            )
        }
    }

    private fun buildOptions(tool: UtilityMcpTool, utility: Utility, args: ObjectNode): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        for (option in utility.descriptor.options) {
            if (option.key in tool.fixedOptions) continue
            val given = args.get(option.key)
            val value = if (given != null) valueText(given) else defaultOf(option)
            if (value != null) map[option.key] = value
        }
        map.putAll(tool.fixedOptions)
        return map
    }

    private fun valueText(node: JsonNode): String =
        when {
            node.isString -> node.stringValue()
            node.isArray -> node.joinToString(",") { it.asString() }
            else -> node.asString()
        }

    private fun defaultOf(option: UtilityOption): String? =
        when (option) {
            is UtilityOption.Choice -> option.default
            is UtilityOption.MultiChoice -> option.defaultValue
            is UtilityOption.Toggle -> option.default.toString()
            is UtilityOption.IntRange -> option.default.toString()
            is UtilityOption.TextField -> option.default
            is UtilityOption.Charset -> option.default
        }

    private class Inputs(val primary: ByteArray, val secondary: ByteArray?, val path: Path?)

    private fun readInputs(
        tool: UtilityMcpTool,
        args: ObjectNode,
        files: FileAllowList,
        maxBytes: Long,
        secondary: Boolean
    ): Inputs {
        val provided = listOf(UtilityMcpToolSchema.INPUT, UtilityMcpToolSchema.INPUT_BASE64, UtilityMcpToolSchema.INPUT_PATH)
            .filter { args.has(it) }
        if (provided.size > 1) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, provided[1], "cannot be combined with '${provided[0]}'")
        }
        var path: Path? = null
        val primary: ByteArray = when {
            args.has(UtilityMcpToolSchema.INPUT_PATH) -> {
                val resolved = resolveInputFile(tool, UtilityMcpToolSchema.INPUT_PATH, args, files, maxBytes)
                path = resolved
                try {
                    Files.readAllBytes(resolved)
                } catch (_: IOException) {
                    throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.INPUT_PATH, "could not be read")
                }
            }
            args.has(UtilityMcpToolSchema.INPUT_BASE64) -> decodeBase64(tool, args, maxBytes)
            args.has(UtilityMcpToolSchema.INPUT) -> args.get(UtilityMcpToolSchema.INPUT).stringValue().toByteArray(StandardCharsets.UTF_8)
            else -> ByteArray(0)
        }
        val second = if (secondary) {
            args.get(UtilityMcpToolSchema.SECONDARY_INPUT)?.stringValue()?.toByteArray(StandardCharsets.UTF_8)
        } else {
            null
        }
        return Inputs(primary, second, path)
    }

    private fun resolveInputFile(
        tool: UtilityMcpTool,
        argument: String,
        args: ObjectNode,
        files: FileAllowList,
        maxBytes: Long
    ): Path {
        val access = files.resolveRead(args.get(argument).stringValue())
        if (access is FileAccess.Refused) throw UtilityMcpArgumentValidator.invalidParams(tool.name, argument, access.reason)
        val path = (access as FileAccess.Allowed).path
        if (!Files.isRegularFile(path)) throw UtilityMcpArgumentValidator.invalidParams(tool.name, argument, FileAllowList.MISSING)
        val size = try {
            Files.size(path)
        } catch (_: IOException) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, argument, "could not be read")
        }
        if (size > maxBytes) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, argument, "names a file larger than $maxBytes bytes")
        }
        return path
    }

    private fun decodeBase64(tool: UtilityMcpTool, args: ObjectNode, maxBytes: Long): ByteArray {
        val text = args.get(UtilityMcpToolSchema.INPUT_BASE64).stringValue().filterNot { it.isWhitespace() }
        val bytes = try {
            Base64.getDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.INPUT_BASE64, "is not valid Base64")
        }
        if (bytes.size > maxBytes) {
            throw UtilityMcpArgumentValidator.invalidParams(
                tool.name, UtilityMcpToolSchema.INPUT_BASE64, "decodes to more than $maxBytes bytes"
            )
        }
        return bytes
    }

    private fun resolveOutput(tool: UtilityMcpTool, args: ObjectNode, files: FileAllowList, input: Path?): Path? {
        val raw = args.get(UtilityMcpToolSchema.OUTPUT_PATH)?.stringValue() ?: return null
        val access = files.resolveWrite(raw)
        if (access is FileAccess.Refused) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.OUTPUT_PATH, access.reason)
        }
        val path = (access as FileAccess.Allowed).path
        val exists = Files.exists(path)
        val sameAsInput = input != null && (path == input || (exists && Files.isSameFile(path, input)))
        if (sameAsInput) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.OUTPUT_PATH, "must differ from inputPath")
        }
        if (tool.requiresOutputPath && exists) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.OUTPUT_PATH, "must name a new file")
        }
        return path
    }

    private fun success(
        tool: UtilityMcpTool,
        result: UtilityResult,
        outputPath: Path?,
        files: FileAllowList,
        access: McpAccessSettings,
        secrets: List<String>
    ): McpToolResult {
        val report = nodes.objectNode()
        result.verdict?.let { verdict ->
            val node = nodes.objectNode()
            node.put("valid", verdict.valid)
            verdict.reason?.let { node.put("reason", scrub(it, secrets)) }
            report.set("verdict", node)
        }
        if (result.details.isNotEmpty()) {
            val node = nodes.objectNode()
            result.details.forEach { (key, value) -> node.put(key, scrub(value, secrets)) }
            report.set("details", node)
        }
        if (result.warnings.isNotEmpty()) {
            val node = nodes.arrayNode()
            result.warnings.forEach { node.add(nodes.stringNode(scrub(it, secrets))) }
            report.set("warnings", node)
        }
        val max = access.maxResultBytes.coerceAtLeast(MIN_RESULT_BYTES)
        val primary: String
        if (outputPath != null) {
            val written = writeOutput(tool, outputPath, result.output) ?: return toolError("tool '${tool.name}' could not write the output file")
            primary = "Wrote ${result.output.size} bytes to $written"
            report.put("outputPath", written.toString())
            report.put("outputBytes", result.output.size.toLong())
        } else if (result.outputKind == OutputKind.BINARY) {
            val encodedLength = (result.output.size.toLong() + 2) / 3 * 4
            report.put("outputEncoding", "base64")
            report.put("outputBytes", result.output.size.toLong())
            result.mediaType?.let { report.put("mediaType", it) }
            if (encodedLength + reportBytes(report) <= max) {
                primary = Base64.getEncoder().encodeToString(result.output)
            } else {
                val root = files.firstWriteRoot()
                    ?: return toolError(
                        "tool '${tool.name}' result of ${result.output.size} bytes exceeds the maximum result size of $max bytes " +
                            "and no directory is in the file allow-list to receive it"
                    )
                val target = root.resolve("${tool.name}-${UUID.randomUUID()}.${extensionOf(result.fileExtension)}")
                val written = writeOutput(tool, target, result.output, exclusive = true)
                    ?: return toolError("tool '${tool.name}' could not write the output file")
                report.remove("outputEncoding")
                report.put("outputPath", written.toString())
                primary = "Result of ${result.output.size} bytes exceeds the maximum result size of $max bytes " +
                    "and was written to $written"
            }
        } else {
            primary = String(result.output, StandardCharsets.UTF_8)
        }
        return assemble(primary, report, max)
    }

    private fun assemble(primary: String, report: ObjectNode, max: Long): McpToolResult {
        var reportText = if (report.size() == 0) "" else report.toString()
        if (reportBytesOf(reportText) > max / 2) {
            report.remove("details")
            report.put("detailsOmitted", true)
            reportText = report.toString()
        }
        val budget = (max - reportBytesOf(reportText)).coerceAtLeast(0)
        val capped = capText(primary, budget)
        val content = ArrayList<McpToolContent>()
        content += McpToolContent.text(capped)
        if (reportText.isNotEmpty()) content += McpToolContent.text(reportText)
        return McpToolResult(content, false)
    }

    private fun reportBytes(report: ObjectNode): Long = reportBytesOf(report.toString())

    private fun reportBytesOf(text: String): Long = text.toByteArray(StandardCharsets.UTF_8).size.toLong()

    private fun capText(text: String, budget: Long): String {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= budget) return text
        val keep = (budget - NOTICE_RESERVE).coerceAtLeast(0).toInt().coerceAtMost(bytes.size)
        val head = String(bytes, 0, keep, StandardCharsets.UTF_8).trimEnd('\uFFFD')
        return head + "\n[truncated: showing ${head.toByteArray(StandardCharsets.UTF_8).size} of ${bytes.size} bytes]"
    }

    private fun writeOutput(tool: UtilityMcpTool, path: Path, bytes: ByteArray, exclusive: Boolean = false): Path? =
        try {
            val options = if (exclusive || tool.requiresOutputPath) {
                arrayOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            } else {
                arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
            }
            Files.write(path, bytes, *options, LinkOption.NOFOLLOW_LINKS)
            path
        } catch (_: IOException) {
            null
        }

    private fun extensionOf(extension: String?): String {
        val clean = extension.orEmpty().lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.take(10)
        return clean.ifEmpty { "bin" }
    }

    private fun listTextActions(tool: UtilityMcpTool, args: ObjectNode): McpToolResult {
        val utility = utilities.find(TextSuiteUtility.ID) as? TextSuiteUtility
            ?: return toolError("tool '${tool.name}' is unavailable: the text utility is not registered")
        val disabled = disabledActionGroups()
        val query = args.get("query")?.stringValue().orEmpty()
        val group = args.get("group")?.stringValue()
        if (group != null && group in disabled) return McpToolResult(listOf(McpToolContent.text("")), false)
        val lines = utility.listActions(query, group)
            .filter { it.group !in disabled }
            .joinToString("\n") { "${it.id} | ${it.name} | ${it.group} | ${it.description}" }
        return McpToolResult(listOf(McpToolContent.text(capText(lines, settings().maxResultBytes))), false)
    }

    private fun importPostman(tool: UtilityMcpTool, args: ObjectNode): McpToolResult {
        val handler = handlers.importPostman ?: return unavailable(tool)
        val files = FileAllowList(settings().fileAllowList)
        val inputs = readInputs(tool, args, files, limits.maxBinaryInputBytes, secondary = false)
        if (inputs.primary.isEmpty()) {
            throw UtilityMcpArgumentValidator.invalidParams(tool.name, UtilityMcpToolSchema.INPUT, "must not be empty")
        }
        val report = handler(inputs.primary)
        return McpToolResult(listOf(McpToolContent.text(capText(report, settings().maxResultBytes))), false)
    }

    private fun captureList(tool: UtilityMcpTool, args: ObjectNode): McpToolResult {
        val handler = handlers.captureList ?: return unavailable(tool)
        val limit = args.get("limit")?.asLong()?.toInt() ?: DEFAULT_CAPTURE_LIMIT
        val filter = args.get("filter")?.stringValue()?.takeIf { it.isNotEmpty() }
        val text = handler(limit, filter)
        return McpToolResult(listOf(McpToolContent.text(capText(text, settings().maxResultBytes))), false)
    }

    private fun special(tool: UtilityMcpTool, action: (() -> String)?): McpToolResult {
        val run = action ?: return unavailable(tool)
        return McpToolResult(listOf(McpToolContent.text(capText(run(), settings().maxResultBytes))), false)
    }

    private fun unavailable(tool: UtilityMcpTool): McpToolResult =
        toolError("tool '${tool.name}' is unavailable: the feature is not active in this session")

    private fun secretValues(tool: UtilityMcpTool, args: ObjectNode): List<String> =
        tool.secretArguments
            .filter { it != UtilityMcpToolSchema.INPUT_BASE64 }
            .mapNotNull { args.get(it) }
            .filter { it.isString }
            .map { it.stringValue() }
            .filter { it.length >= MIN_SECRET_LENGTH }

    private fun scrub(text: String, secrets: List<String>): String {
        var clean = text
        for (secret in secrets) {
            if (clean.contains(secret)) clean = clean.replace(secret, "***")
        }
        return clean
    }

    private fun summary(failure: Exception): String =
        firstLine(failure.message ?: failure.javaClass.simpleName)

    private fun firstLine(text: String): String {
        val line = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifEmpty { "failed" }
        return if (line.length > MAX_MESSAGE) line.take(MAX_MESSAGE) + "..." else line
    }

    private fun toolError(message: String): McpToolResult =
        McpToolResult(listOf(McpToolContent.text(message)), true)

    companion object {
        private const val HTTP_CLIENT_ID = HttpClientUtility.ID
        private const val JWKS_ID = JwksConverterUtility.ID
        private const val MIN_RESULT_BYTES = 1024L
        private const val NOTICE_RESERVE = 64L
        private const val MIN_SECRET_LENGTH = 3
        private const val MAX_MESSAGE = 300
        private const val DEFAULT_CAPTURE_LIMIT = 100
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val nodes: JsonNodeFactory = JsonNodeFactory.instance
    }
}
