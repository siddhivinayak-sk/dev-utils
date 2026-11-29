package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

class CertificateDecoderBareBase64Test {

    private val tool = CertificateDecoderTool(Clock.fixed(Instant.parse("2024-06-01T12:00:00Z"), ZoneOffset.UTC))
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val first: X509Certificate = CertificateDecoderCasesTest.certificate("CN=First Bare", keys)
    private val second: X509Certificate = CertificateDecoderCasesTest.certificate("CN=Second Bare", keys)

    @Test
    fun severalBareCertificatesSeparatedByBlankLinesAreAllDecoded() {
        val result = run(bare(first) + "\n\n" + bare(second) + "\n")
        assertEquals(CertificateDecoderTool.FORMAT_BASE64, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals(listOf("CN=First Bare", "CN=Second Bare"), subjects(result))
    }

    @Test
    fun bareCertificatesNextToPemBlocksAreDecodedInOrder() {
        val result = run(bare(first) + "\n\n" + CertificateDecoderCasesTest.pem(second))
        assertEquals(CertificateDecoderTool.FORMAT_PEM, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals(listOf("CN=First Bare", "CN=Second Bare"), subjects(result))
        val after = run(CertificateDecoderCasesTest.pem(second) + "\n" + bare(first, wrap = false) + "\n")
        assertEquals(listOf("CN=Second Bare", "CN=First Bare"), subjects(after))
    }

    @Test
    fun descriptiveTextOutsidePemBlocksIsStillIgnored() {
        val text = "Bag Attributes\n    friendlyName: probe\nsubject=/CN=First Bare\n\n" + CertificateDecoderCasesTest.pem(first)
        assertEquals(listOf("CN=First Bare"), subjects(run(text)))
    }

    private fun run(text: String): UtilityResult = tool.run(
        UtilityRequest(text.toByteArray(Charsets.UTF_8), null, emptyMap(), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
    )

    private fun subjects(result: UtilityResult): List<String> {
        val count = result.details.getValue(CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT).toInt()
        return (1..count).map { number ->
            result.details.getValue(CertificateDecoderTool.certificateDetailKey(number, CertificateDecoderTool.FIELD_SUBJECT))
        }
    }

    private fun bare(certificate: X509Certificate, wrap: Boolean = true): String =
        if (wrap) Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded)
        else Base64.getEncoder().encodeToString(certificate.encoded)
}
