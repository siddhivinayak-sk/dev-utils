package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.security.Security
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class JvmSecurityAuditToolTest {
    @Test
    fun `reports actual current JVM security values and default TLS parameters`() {
        val result = JvmSecurityAuditTool().run(request())
        val json = mapper.readTree(result.output)
        assertEquals(SSLContext.getDefault().provider.name, json.get("tls").get("provider").asString())
        val protocols = ArrayList<String>()
        for (node in json.get("tls").get("defaultProtocols")) protocols.add(node.asString())
        assertEquals(SSLContext.getDefault().defaultSSLParameters.protocols.toList(), protocols)
        val policy = Security.getProperty("jdk.tls.disabledAlgorithms")
        val reported = json.get("securityProperties").get("jdk.tls.disabledAlgorithms")
        if (policy == null) assertTrue(reported.isNull) else assertEquals(policy, reported.asString())
        assertFalse(json.get("tls").has("supportedProtocols"))
    }

    @Test
    fun `reports weak defaults and missing policies without mistaking supported algorithms as enabled`() {
        val state = snapshot(
            protocols = listOf("TLSv1", "TLSv1.3", "SSLv2Hello"),
            ciphers = listOf("TLS_RSA_WITH_RC4_128_MD5", "TLS_AES_128_GCM_SHA256"),
            policies = mapOf("jdk.tls.disabledAlgorithms" to null, "jdk.certpath.disabledAlgorithms" to "",
                "jdk.security.legacyAlgorithms" to "SHA1")
        )
        val result = JvmSecurityAuditTool { state }.run(request(mapOf("includeSupported" to "true")))
        val json = mapper.readTree(result.output)
        assertTrue(json.get("securityProperties").get("jdk.tls.disabledAlgorithms").isNull)
        assertEquals("SSLv3", json.get("tls").get("supportedProtocols")[0].asString())
        val warnings = result.warnings.joinToString("\n")
        assertTrue(warnings.contains("TLSv1"))
        assertTrue(warnings.contains("TLS_RSA_WITH_RC4_128_MD5"))
        assertTrue(warnings.contains("jdk.tls.disabledAlgorithms"))
        assertTrue(warnings.contains("jdk.certpath.disabledAlgorithms"))
        assertTrue(warnings.contains("jdk.security.legacyAlgorithms"))
        assertFalse(warnings.contains("SSLv3"))
        assertFalse(warnings.contains("SSLv2Hello"))
        assertFalse(warnings.contains("TLS_AES_128_GCM_SHA256"))
    }

    @Test
    fun `validates options and checks cancellation before gathering state`() {
        var invoked = false
        val tool = JvmSecurityAuditTool { invoked = true; snapshot() }
        val invalid = request(mapOf("includeSupported" to "yes"))
        assertEquals("includeSupported", tool.validate(invalid).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(invalid) }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(cancellation = cancelled)) }
        assertFalse(invoked)
    }

    private fun request(options: Map<String, String> = emptyMap(), cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(byteArrayOf(), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    private fun snapshot(
        protocols: List<String> = listOf("TLSv1.3"),
        ciphers: List<String> = listOf("TLS_AES_128_GCM_SHA256"),
        policies: Map<String, String?> = emptyMap()
    ) = JvmSecuritySnapshot("TestProvider", "Default", protocols, ciphers, listOf("SSLv3"),
        listOf("TLS_RSA_WITH_NULL_MD5"), policies, mapOf("https.protocols" to null))

    companion object {
        private val mapper = JsonMapper()
    }
}
