package com.sk.devutils.util.pdf

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sun.net.httpserver.HttpServer
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CRLReason
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cert.ocsp.CertificateStatus
import org.bouncycastle.cert.ocsp.OCSPReq
import org.bouncycastle.cert.ocsp.OCSPRespBuilder
import org.bouncycastle.cert.ocsp.RevokedStatus
import org.bouncycastle.cert.ocsp.jcajce.JcaBasicOCSPRespBuilder
import org.bouncycastle.cert.ocsp.RespID
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampResponseGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfPadesTest {

    private val tool = PdfSecurityTool()
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val port get() = server.address.port
    private val ocspCalls = AtomicInteger()
    private var ocspRevoked = false
    private lateinit var ca: Pair<KeyPair, X509Certificate>

    @AfterTest
    fun stop() = server.stop(0)

    private fun keys(): KeyPair = KeyPairGenerator.getInstance("RSA").also { it.initialize(2048) }.generateKeyPair()

    private fun certificate(
        subject: String,
        key: KeyPair,
        issuer: X500Name,
        issuerKey: KeyPair,
        serial: Long,
        extend: (JcaX509v3CertificateBuilder) -> Unit = {}
    ): X509Certificate {
        val builder = JcaX509v3CertificateBuilder(
            issuer, BigInteger.valueOf(serial), Date(System.currentTimeMillis() - 3_600_000), Date(System.currentTimeMillis() + 86_400_000L),
            X500Name(subject), key.public
        )
        extend(builder)
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withRSA").build(issuerKey.private)))
    }

    private fun pkcs12(key: KeyPair, vararg chain: X509Certificate): ByteArray {
        val store = KeyStore.getInstance("PKCS12").also { it.load(null, null) }
        store.setKeyEntry("k", key.private, "pw".toCharArray(), chain)
        return ByteArrayOutputStream().also { store.store(it, "pw".toCharArray()) }.toByteArray()
    }

    private fun selfSigned(subject: String, extend: (JcaX509v3CertificateBuilder) -> Unit = {}): Pair<KeyPair, X509Certificate> {
        val pair = keys()
        return pair to certificate(subject, pair, X500Name(subject), pair, 1, extend)
    }

    private fun startServer() {
        val tsa = selfSigned("CN=Test TSA") {
            it.addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
        }
        server.createContext("/tsa") { exchange ->
            val request = TimeStampRequest(exchange.requestBody.readAllBytes())
            val signerInfo = JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withRSA", tsa.first.private, tsa.second)
            val generator = TimeStampTokenGenerator(
                signerInfo,
                JcaDigestCalculatorProviderBuilder().build().get(AlgorithmIdentifier(OIWObjectIdentifiers.idSHA1)),
                ASN1ObjectIdentifier("1.2.3.4.5")
            )
            generator.addCertificates(JcaCertStore(listOf(tsa.second)))
            val body = TimeStampResponseGenerator(generator, TSPAlgorithms.ALLOWED)
                .generate(request, BigInteger.valueOf(System.nanoTime()), Date()).encoded
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/ocsp") { exchange ->
            ocspCalls.incrementAndGet()
            val request = OCSPReq(exchange.requestBody.readAllBytes())
            val builder = JcaBasicOCSPRespBuilder(ca.second.publicKey, JcaDigestCalculatorProviderBuilder().build().get(RespID.HASH_SHA1))
            request.requestList.forEach {
                val status = if (ocspRevoked) RevokedStatus(Date(System.currentTimeMillis() - 7_200_000), CRLReason.keyCompromise) else CertificateStatus.GOOD
                builder.addResponse(it.certID, status, Date(), Date(System.currentTimeMillis() + 3_600_000))
            }
            val basic = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(ca.first.private), emptyArray(), Date())
            val body = OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL, basic).encoded
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    private fun blank(): ByteArray =
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }

    private fun request(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>) =
        UtilityRequest(input, secondary, mapOf(*options), Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)

    private fun run(input: ByteArray, secondary: ByteArray?, vararg options: Pair<String, String>): UtilityResult =
        tool.run(request(input, secondary, *options))

    private val allowLocal = arrayOf("confirmPlainHttp" to "true", "confirmPrivateAddress" to "true")

    @Test
    fun checkerReadsOcspCachesUntilNextUpdateAndReportsRevoked() {
        ca = selfSigned("CN=Test CA") { it.addExtension(Extension.basicConstraints, true, BasicConstraints(true)) }
        startServer()
        val leafKey = keys()
        val leaf = certificate("CN=Test Leaf", leafKey, X500Name("CN=Test CA"), ca.first, 7) {
            it.addExtension(
                Extension.authorityInfoAccess, false,
                AuthorityInformationAccess(AccessDescription.id_ad_ocsp, GeneralName(GeneralName.uniformResourceIdentifier, "http://127.0.0.1:$port/ocsp"))
            )
        }
        val cache = RevocationCache()
        val checker = PdfRevocationChecker(PdfNetwork.client(5), HttpSafetyHook.ALLOW, cache)
        val first = checker.check(listOf(leaf, ca.second)).single()
        assertEquals(RevocationStatus.GOOD, first.status)
        assertEquals("OCSP", first.source)
        assertNotNull(first.ocsp)
        val second = checker.check(listOf(leaf, ca.second)).single()
        assertEquals("Revocation_Cache", second.source)
        assertEquals(1, ocspCalls.get())
        cache.clear()
        ocspRevoked = true
        val revoked = checker.check(listOf(leaf, ca.second)).single()
        assertEquals(RevocationStatus.REVOKED, revoked.status)
        assertEquals("keyCompromise", revoked.reason)
        val offline = PdfRevocationChecker(null, HttpSafetyHook.DENY, RevocationCache()).check(listOf(leaf, ca.second)).single()
        assertEquals(RevocationStatus.UNKNOWN, offline.status)
        assertContains(offline.cause.orEmpty(), "offline")
        val embedded = PdfRevocationChecker(null, HttpSafetyHook.DENY, RevocationCache(), ValidationData(ocsps = listOf(revoked.ocsp!!)))
            .check(listOf(leaf, ca.second)).single()
        assertEquals("embedded DSS", embedded.source)
    }

    @Test
    fun plainHttpAndInternalAddressNeedConfirmation() {
        ca = selfSigned("CN=Test CA") { it.addExtension(Extension.basicConstraints, true, BasicConstraints(true)) }
        startServer()
        val leaf = certificate("CN=Test Leaf", keys(), X500Name("CN=Test CA"), ca.first, 8) {
            it.addExtension(
                Extension.authorityInfoAccess, false,
                AuthorityInformationAccess(AccessDescription.id_ad_ocsp, GeneralName(GeneralName.uniformResourceIdentifier, "http://127.0.0.1:$port/ocsp"))
            )
        }
        val denied = PdfRevocationChecker(PdfNetwork.client(5), HttpSafetyHook.DENY, RevocationCache()).check(listOf(leaf, ca.second)).single()
        assertEquals(RevocationStatus.UNKNOWN, denied.status)
        assertContains(denied.cause.orEmpty(), "not confirmed")
        assertEquals(0, ocspCalls.get())
    }

    @Test
    fun timestampProfilesRefuseWithoutAuthorityUrl() {
        val signer = selfSigned("CN=Test Signer")
        val findings = tool.validate(request(blank(), pkcs12(signer.first, signer.second), "action" to "sign", "keystorePassword" to "pw", "profile" to "PAdES B-T"))
        assertEquals("tsaUrl", findings.single().optionKey)
    }

    @Test
    fun signsPadesLtaAndVerifiesEachProfileLevel() {
        ca = selfSigned("CN=Test CA")
        startServer()
        val signer = selfSigned("CN=Test Signer")
        val p12 = pkcs12(signer.first, signer.second)
        val tsa = "tsaUrl" to "http://127.0.0.1:$port/tsa"
        val results = listOf("PAdES B-B", "PAdES B-T", "PAdES B-LT", "PAdES B-LTA").associateWith { profile ->
            run(blank(), p12, "action" to "sign", "keystorePassword" to "pw", "profile" to profile, tsa, *allowLocal)
        }
        assertEquals("PAdES B-B", results.getValue("PAdES B-B").details["profile"])
        assertEquals("PAdES B-T", results.getValue("PAdES B-T").details["profile"])
        assertEquals("PAdES B-LT", results.getValue("PAdES B-LT").details["profile"])
        val lta = results.getValue("PAdES B-LTA")
        assertEquals("PAdES B-LTA", lta.details["profile"])
        Loader.loadPDF(lta.output).use { assertTrue(PdfDss.present(it)) }
        results.forEach { (profile, result) ->
            val verified = run(result.output, null, "action" to "verify")
            assertEquals(profile, verified.details["signature.1.profile"], String(verified.output))
            assertEquals("true", verified.details["signature.1.digest"])
            assertEquals(true, verified.verdict?.valid, String(verified.output))
        }
        assertContains(String(run(lta.output, null, "action" to "verify").output), "Document timestamp: valid")
        assertContains(String(run(results.getValue("PAdES B-B").output, null, "action" to "verify").output), "signature timestamp (TSA token) is missing")
    }

    @Test
    fun missingValidationDataFollowsRevocationPolicy() {
        ca = selfSigned("CN=Test CA") { it.addExtension(Extension.basicConstraints, true, BasicConstraints(true)) }
        startServer()
        val leafKey = keys()
        val leaf = certificate("CN=Test Leaf", leafKey, X500Name("CN=Test CA"), ca.first, 9)
        val p12 = pkcs12(leafKey, leaf, ca.second)
        val common = arrayOf("action" to "sign", "keystorePassword" to "pw", "profile" to "PAdES B-LTA", "tsaUrl" to "http://127.0.0.1:$port/tsa", *allowLocal)
        val soft = run(blank(), p12, *common, "revocationPolicy" to "soft-fail")
        assertEquals("PAdES B-T", soft.details["profile"])
        assertContains(soft.warnings.joinToString(), "revocation information for Test Leaf")
        val hard = assertFailsWith<IllegalArgumentException> { run(blank(), p12, *common, "revocationPolicy" to "hard-fail") }
        assertContains(hard.message.orEmpty(), "Test Leaf")
        val added = run(soft.output, null, "action" to "addValidationData", "revocationPolicy" to "soft-fail", "documentTimestamp" to "true", "tsaUrl" to "http://127.0.0.1:$port/tsa", *allowLocal)
        assertContains(added.warnings.joinToString(), "Test Leaf")
        assertEquals("true", run(added.output, null, "action" to "verify").details["signature.1.digest"])
    }

    @Test
    fun verifyShowsRevocationStatusAndSourceWhenChecked() {
        ca = selfSigned("CN=Test CA") { it.addExtension(Extension.basicConstraints, true, BasicConstraints(true)) }
        startServer()
        val leafKey = keys()
        val leaf = certificate("CN=Test Leaf", leafKey, X500Name("CN=Test CA"), ca.first, 10) {
            it.addExtension(
                Extension.authorityInfoAccess, false,
                AuthorityInformationAccess(AccessDescription.id_ad_ocsp, GeneralName(GeneralName.uniformResourceIdentifier, "http://127.0.0.1:$port/ocsp"))
            )
        }
        val p12 = pkcs12(leafKey, leaf, ca.second)
        val signed = run(blank(), p12, "action" to "sign", "keystorePassword" to "pw", "profile" to "PAdES B-B").output
        RevocationCache.SHARED.clear()
        assertContains(String(run(signed, null, "action" to "verify").output), "Revocation: not checked")
        val good = run(signed, null, "action" to "verify", "checkRevocation" to "true", *allowLocal)
        assertContains(String(good.output), "Test Leaf: good (source: OCSP)")
        ocspRevoked = true
        RevocationCache.SHARED.clear()
        val revoked = run(signed, null, "action" to "verify", "checkRevocation" to "true", *allowLocal)
        assertContains(String(revoked.output), "revoked (source: OCSP) at")
        assertContains(String(revoked.output), "before the signing time")
        assertEquals(false, revoked.verdict?.valid)
        RevocationCache.SHARED.clear()
        val hardFail = run(signed, null, "action" to "verify", "checkRevocation" to "true", "offline" to "true", "revocationPolicy" to "hard-fail")
        assertEquals(false, hardFail.verdict?.valid)
        val soft = run(signed, null, "action" to "verify", "checkRevocation" to "true", "offline" to "true")
        assertContains(String(soft.output), "Test Leaf: unknown")
        assertEquals("unknown", soft.details["signature.1.revocation"])
    }
}
