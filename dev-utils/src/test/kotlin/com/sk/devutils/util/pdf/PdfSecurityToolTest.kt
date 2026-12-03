package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfSecurityToolTest {

    private val tool = PdfSecurityTool()

    private fun request(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
        UtilityRequest(input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, vararg options: Pair<String, String>, secondary: ByteArray? = null): UtilityResult =
        tool.run(request(input, secondary, *options))

    private fun blank(): ByteArray =
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private class Identity(val p12: ByteArray, val pem: ByteArray, val certPem: String)

    private fun identity(): Identity {
        val pair = KeyPairGenerator.getInstance("RSA").also { it.initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Test Signer")
        val builder = JcaX509v3CertificateBuilder(
            name, BigInteger.ONE, Date(System.currentTimeMillis() - 60_000), Date(System.currentTimeMillis() + 86_400_000L), name, pair.public
        )
        val certificate: X509Certificate = JcaX509CertificateConverter().getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
        )
        val store = KeyStore.getInstance("PKCS12").also { it.load(null, null) }
        store.setKeyEntry("k", pair.private, "pw".toCharArray(), arrayOf(certificate))
        val p12 = ByteArrayOutputStream().also { store.store(it, "pw".toCharArray()) }.toByteArray()
        fun pem(vararg objects: Any): String = StringWriter().also { w -> JcaPEMWriter(w).use { p -> objects.forEach { p.writeObject(it) } } }.toString()
        return Identity(p12, pem(certificate, pair.private).toByteArray(), pem(certificate))
    }

    @Test
    fun encryptThenWrongPasswordFailsAndDecryptRestores() {
        val encrypted = run(blank(), "action" to "encrypt", "newUserPassword" to "u", "newOwnerPassword" to "o", "strength" to "AES-256", "permissions" to "print")
        assertTrue(encrypted.output.isNotEmpty())
        Loader.loadPDF(encrypted.output, "u").use { assertTrue(it.isEncrypted); assertFalse(it.currentAccessPermission.canModify()) }
        val wrong = tool.validate(request(encrypted.output, null, "action" to "decrypt", "password" to "bad"))
        assertEquals("password", wrong.single().optionKey)
        val decrypted = run(encrypted.output, "action" to "decrypt", "password" to "o")
        Loader.loadPDF(decrypted.output).use { assertFalse(it.isEncrypted) }
    }

    @Test
    fun permissionsReportsDeniedOperationsAndChangePasswordsReplacesPassword() {
        val encrypted = run(blank(), "action" to "encrypt", "newUserPassword" to "u", "newOwnerPassword" to "o", "strength" to "AES-128", "permissions" to "print,copy").output
        val report = run(encrypted, "action" to "permissions", "password" to "u")
        assertEquals("denied", report.details["permission.modify"]?.let { if (it == "false") "denied" else "allowed" })
        val changed = run(encrypted, "action" to "changePasswords", "password" to "o", "newUserPassword" to "n", "newOwnerPassword" to "o2").output
        Loader.loadPDF(changed, "n").use { assertTrue(it.isEncrypted) }
        assertFailsWith<Exception> { Loader.loadPDF(changed, "u").close() }
    }

    @Test
    fun signVerifyDetectsChangeAndListsRevisions() {
        val id = identity()
        val first = run(
            blank(), "action" to "sign", "keystorePassword" to "pw", "reason" to "test", "visible" to "true",
            "page" to "1", "rect" to "50,50,200,60", secondary = id.p12
        ).output
        val second = run(first, "action" to "sign", "keystorePassword" to "pw", secondary = id.pem).output
        val verified = run(second, "action" to "verify", "trustedRoots" to id.certPem)
        assertEquals("2", verified.details["signatures"])
        val text = String(verified.output)
        assertTrue(text.contains("Revision: 1 of 2") && text.contains("Revision: 2 of 2"), text)
        assertTrue(text.contains("Certificate chain: trusted"), text)
        assertEquals(true, verified.verdict?.valid, text)

        val tampered = second + "\n% appended".toByteArray()
        val changed = run(tampered, "action" to "verify")
        assertTrue(String(changed.output).contains("document changed after signing"))
        assertEquals(false, changed.verdict?.valid)
    }

    @Test
    fun wrongKeystorePasswordIsRejected() {
        val id = identity()
        val findings = tool.validate(request(blank(), id.p12, "action" to "sign", "keystorePassword" to "nope"))
        assertEquals("keystorePassword", findings.single().optionKey)
    }

    @Test
    fun oversizedInputNamesLimit() {
        val small = PdfSecurityTool(PdfDocumentLimits(maxBytes = 10))
        val findings = small.validate(request(blank(), null, "action" to "permissions"))
        assertTrue(findings.single().reason.contains("limit of 10 bytes"))
    }

    @Test
    fun secretOptionsAreMasked() {
        val secrets = tool.descriptor.options.filterIsInstance<com.sk.devutils.util.spi.UtilityOption.TextField>().filter { it.secret }.map { it.key }
        assertTrue(secrets.containsAll(listOf("password", "newUserPassword", "newOwnerPassword", "keystorePassword")))
    }
}
