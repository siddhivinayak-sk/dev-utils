package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.Security
import java.util.Locale
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLContext
import tools.jackson.databind.json.JsonMapper

internal data class JvmSecuritySnapshot(
    val provider: String,
    val protocol: String,
    val defaultProtocols: List<String>,
    val defaultCipherSuites: List<String>,
    val supportedProtocols: List<String>,
    val supportedCipherSuites: List<String>,
    val securityProperties: Map<String, String?>,
    val systemProperties: Map<String, String?>
)

class JvmSecurityAuditTool internal constructor(private val snapshot: () -> JvmSecuritySnapshot) : Utility {
    constructor() : this(::currentSnapshot)

    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.INSPECTION,
        summary = text("summary"),
        inputKind = InputKind.NONE,
        options = listOf(UtilityOption.Toggle(INCLUDE_SUPPORTED, text("option.includeSupported"), false)),
        syntaxStyle = SyntaxStyle.JSON,
        isSecurityTool = false,
        keywords = listOf("java.security", "tls", "ssl", "jsse", "disabled algorithms", "cipher suites", "security policy"),
        examples = listOf(UtilityExample("defaults", "utility.jvm-security-audit.example.defaults.title", "", null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val value = request.options[INCLUDE_SUPPORTED]
        return if (value == null || value in listOf("true", "false")) emptyList()
        else listOf(UtilityFinding(INCLUDE_SUPPORTED, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        checkCancelled(request)
        val state = snapshot()
        checkCancelled(request)
        val warnings = warnings(state)
        val tls = linkedMapOf<String, Any>(
            "provider" to state.provider,
            "contextProtocol" to state.protocol,
            "defaultProtocols" to state.defaultProtocols,
            "defaultCipherSuites" to state.defaultCipherSuites
        )
        if (request.options[INCLUDE_SUPPORTED] == "true") {
            tls["supportedProtocols"] = state.supportedProtocols
            tls["supportedCipherSuites"] = state.supportedCipherSuites
        }
        val report = linkedMapOf(
            "scope" to "current JVM default SSLContext",
            "tls" to tls,
            "securityProperties" to state.securityProperties,
            "systemProperties" to state.systemProperties,
            "warnings" to warnings
        )
        val output = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(report)
        val groups = linkedMapOf(
            text("group.tls") to listOf(
                "${text("row.provider")}: ${state.provider}",
                "${text("row.protocols")}: ${state.defaultProtocols.joinToString(", ")}",
                "${text("row.ciphers")}: ${state.defaultCipherSuites.size}"
            ),
            text("group.warnings") to warnings
        )
        return UtilityResult(output.toByteArray(request.charset), SyntaxStyle.JSON,
            mapOf("provider" to state.provider, "defaultProtocols" to state.defaultProtocols.joinToString(", "),
                "defaultCipherSuites" to state.defaultCipherSuites.size.toString()),
            warnings, PreviewModel.GroupedLists(groups))
    }

    override fun supportsStreaming(): Boolean = false

    private fun warnings(state: JvmSecuritySnapshot): List<String> {
        val warnings = mutableListOf(text("warning.scope"))
        val protocols = state.defaultProtocols.filter { it.uppercase(Locale.ROOT) in WEAK_PROTOCOLS }
        if (protocols.isNotEmpty()) warnings += text("warning.protocols", protocols.joinToString(", "))
        val ciphers = state.defaultCipherSuites.filter { suite ->
            val name = suite.uppercase(Locale.ROOT)
            WEAK_CIPHER_MARKERS.any { it in name }
        }
        if (ciphers.isNotEmpty()) warnings += text("warning.ciphers", ciphers.joinToString(", "))
        listOf("jdk.tls.disabledAlgorithms", "jdk.certpath.disabledAlgorithms").forEach { property ->
            if (state.securityProperties[property].isNullOrBlank()) warnings += text("warning.missingPolicy", property)
        }
        if (!state.securityProperties["jdk.security.legacyAlgorithms"].isNullOrBlank()) {
            warnings += text("warning.legacyPolicy")
        }
        return warnings
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "jvm-security-audit"
        const val INCLUDE_SUPPORTED = "includeSupported"
        private val mapper = JsonMapper()
        private val WEAK_PROTOCOLS = setOf("SSLV2", "SSLV3", "TLSV1", "TLSV1.1")
        private val WEAK_CIPHER_MARKERS = listOf("_NULL_", "_ANON_", "_RC4_", "_DES_", "_3DES_", "_MD5")
        private val SECURITY_PROPERTIES = listOf(
            "jdk.tls.disabledAlgorithms", "jdk.tls.legacyAlgorithms", "jdk.certpath.disabledAlgorithms",
            "jdk.jar.disabledAlgorithms", "jdk.security.legacyAlgorithms", "jdk.disabled.namedCurves",
            "jdk.security.caDistrustPolicies"
        )
        private val SYSTEM_PROPERTIES = listOf(
            "jdk.tls.client.protocols", "jdk.tls.client.cipherSuites", "jdk.tls.server.protocols",
            "jdk.tls.server.cipherSuites", "https.protocols", "https.cipherSuites"
        )

        private fun currentSnapshot(): JvmSecuritySnapshot {
            val context = SSLContext.getDefault()
            val defaults = context.defaultSSLParameters
            val supported = context.supportedSSLParameters
            return JvmSecuritySnapshot(
                context.provider.name, context.protocol, defaults.protocols.toList(), defaults.cipherSuites.toList(),
                supported.protocols.toList(), supported.cipherSuites.toList(),
                SECURITY_PROPERTIES.associateWith { Security.getProperty(it) },
                SYSTEM_PROPERTIES.associateWith { System.getProperty(it) }
            )
        }

        private fun text(key: String, vararg args: String): String = Messages.text("utility.$ID.$key", *args)
    }
}
