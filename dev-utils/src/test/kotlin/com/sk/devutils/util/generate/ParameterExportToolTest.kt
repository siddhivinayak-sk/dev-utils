package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityRequest
import java.io.StringReader
import java.math.BigInteger
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import javax.swing.JComboBox
import javax.swing.SwingUtilities
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.pkcs.DHParameter
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.crypto.agreement.DHStandardGroups
import org.bouncycastle.util.io.pem.PemReader

class ParameterExportToolTest {
    private val tool = ParameterExportTool()

    private fun request(options: Map<String, String> = emptyMap(), cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `exports all standard DH groups as equivalent PEM and DER`() {
        val groups = mapOf(
            "ffdhe2048" to DHStandardGroups.rfc7919_ffdhe2048,
            "ffdhe3072" to DHStandardGroups.rfc7919_ffdhe3072,
            "ffdhe4096" to DHStandardGroups.rfc7919_ffdhe4096,
            "ffdhe6144" to DHStandardGroups.rfc7919_ffdhe6144,
            "ffdhe8192" to DHStandardGroups.rfc7919_ffdhe8192
        )
        for ((name, group) in groups) {
            val options = mapOf("kind" to "DH", "group" to name)
            val pem = tool.run(request(options))
            val der = tool.run(request(options + ("format" to "DER")))
            assertEquals(OutputKind.TEXT, pem.outputKind)
            assertEquals(OutputKind.BINARY, der.outputKind)
            val block = PemReader(StringReader(pem.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
            assertEquals("DH PARAMETERS", block.type)
            assertContentEquals(der.output, block.content)
            val parsed = DHParameter.getInstance(der.output)
            assertEquals(group.p, parsed.p)
            assertEquals(group.g, parsed.g)
            assertTrue(pem.warnings.isNotEmpty())
        }
    }

    @Test
    fun `exports named EC curve object identifiers`() {
        val curves = mapOf("P-256" to "1.2.840.10045.3.1.7", "P-384" to "1.3.132.0.34", "P-521" to "1.3.132.0.35")
        for ((name, oid) in curves) {
            val result = tool.run(request(mapOf("kind" to "EC", "curve" to name)))
            val block = PemReader(StringReader(result.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
            assertEquals("EC PARAMETERS", block.type)
            assertEquals(oid, ASN1ObjectIdentifier.getInstance(block.content).id)
        }
    }

    @Test
    fun `DSA selection hides unrelated parameter controls`() {
        SwingUtilities.invokeAndWait {
            val state = OptionFormState(tool.descriptor.options, emptyMap())
            val form = OptionFormBuilder.build(state, tool.descriptor.id)
            val kind = form.componentFor("kind") as JComboBox<*>
            kind.selectedItem = "DSA"
            assertEquals("DSA", state.requestValues["kind"])
            assertFalse(state.isVisible("group"))
            assertFalse(state.isVisible("curve"))
            assertTrue(state.isVisible("format"))
            kind.selectedItem = "DH"
            assertTrue(state.isVisible("group"))
        }
    }

    @Test
    fun `generates standalone DSA parameters in PEM and DER`() {
        for (format in listOf("PEM", "DER")) {
            val result = tool.run(request(mapOf("kind" to "DSA", "format" to format)))
            val bytes = if (format == "PEM") {
                assertEquals(OutputKind.TEXT, result.outputKind)
                val block = PemReader(StringReader(result.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
                assertEquals("DSA PARAMETERS", block.type)
                block.content
            } else {
                assertEquals(OutputKind.BINARY, result.outputKind)
                result.output
            }
            val params = DSAParameter.getInstance(bytes)
            assertEquals(2048, params.p.bitLength())
            assertEquals(256, params.q.bitLength())
            assertTrue(params.p.isProbablePrime(80))
            assertTrue(params.q.isProbablePrime(80))
            assertEquals(BigInteger.ZERO, params.p.subtract(BigInteger.ONE).mod(params.q))
            assertTrue(params.g > BigInteger.ONE && params.g < params.p)
            assertEquals(BigInteger.ONE, params.g.modPow(params.q, params.p))
            assertTrue(result.warnings.any { it.contains("legacy") })
        }
    }

    @Test
    fun `rejects invalid options and honors cancellation`() {
        for (options in listOf(
            mapOf("kind" to "unknown"), mapOf("group" to "custom"), mapOf("curve" to "unknown"), mapOf("format" to "bad")
        )) {
            assertTrue(tool.validate(request(options)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request(options)) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(cancellation = cancelled)) }
        assertFailsWith<CancellationException> { tool.run(request(mapOf("kind" to "DSA"), cancelled)) }
    }
}
