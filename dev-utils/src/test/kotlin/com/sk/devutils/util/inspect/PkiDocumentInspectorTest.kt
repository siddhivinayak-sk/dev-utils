package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.examples.ExampleSamples
import com.sk.devutils.util.generate.ParameterExportTool
import com.sk.devutils.ui.tab.OptionFormBuilder
import com.sk.devutils.ui.tab.OptionFormState
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.CaRevocationReason
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.OneShotOptions
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.DSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.Clock
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import javax.security.auth.x500.X500Principal
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.DHParameter
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.crypto.agreement.DHStandardGroups
import org.bouncycastle.asn1.DERT61String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.asn1.x9.DomainParameters
import org.bouncycastle.asn1.x500.RDN
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.CRLReason
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.ExtensionsGenerator
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPRespBuilder
import org.bouncycastle.cert.ocsp.OCSPReq
import org.bouncycastle.cert.ocsp.RevokedStatus
import org.bouncycastle.cert.ocsp.UnknownStatus
import org.bouncycastle.cert.ocsp.jcajce.JcaBasicOCSPRespBuilder
import org.bouncycastle.cms.CMSAbsentContent
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.util.io.pem.PemReader
import java.io.StringReader
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.openssl.PKCS8Generator
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import tools.jackson.databind.json.JsonMapper

class PkiDocumentInspectorTest {
    private val tool = CertificateDecoderTool()

    @Test
    fun `inspects keytool fixtures independently verified by OpenSSL`() {
        val csr = tool.run(request(ExampleSamples.CSR.toByteArray(), CertificateDecoderTool.CSR))
        assertEquals("true", csr.details["signatureValid"])
        assertContains(String(csr.output), "CN=Dev Utils Test CA")
        val crl = tool.run(request(ExampleSamples.CRL.toByteArray(), CertificateDecoderTool.CRL))
        assertEquals("1", crl.details["revokedCount"])
        assertContains(String(crl.output), "Serial 2A;")
        assertContains(String(crl.output), "KEY_COMPROMISE")
        assertContains(String(crl.output), "have not been verified")
    }

    @Test
    fun `inspects CSR in PEM and DER and distinguishes invalid signatures`() {
        val csr = csr()
        for (input in listOf(csr, pem("CERTIFICATE REQUEST", csr), pem("NEW CERTIFICATE REQUEST", csr))) {
            val result = tool.run(request(input, CertificateDecoderTool.CSR))
            assertEquals("true", result.details["signatureValid"])
            assertContains(String(result.output), "CN=request.example")
            assertContains(String(result.output), "2.5.29.17")
            assertTrue(result.warnings.any { it.contains("does not establish") })
        }
        val modified = csr.copyOf()
        modified[modified.lastIndex] = (modified.last().toInt() xor 1).toByte()
        val result = tool.run(request(modified, CertificateDecoderTool.CSR))
        assertEquals("false", result.details["signatureValid"])
        assertTrue(result.warnings.any { it.contains("invalid") })
    }

    @Test
    fun `inspects CRL entries in PEM and DER without claiming trust`() {
        val crl = crl(2)
        for (input in listOf(crl, pem("X509 CRL", crl))) {
            val result = tool.run(request(input, CertificateDecoderTool.CRL))
            assertEquals("2", result.details["revokedCount"])
            assertEquals("2", result.details["displayedCount"])
            assertContains(String(result.output), "CN=Example CA")
            assertContains(String(result.output), "Serial 1;")
            assertContains(String(result.output), "KEY_COMPROMISE")
            assertTrue(result.warnings.any { it.contains("have not been verified") })
        }
    }

    @Test
    fun `inspects OCSP assertions in PEM and DER without claiming verification`() {
        val response = ocsp(3)
        for (input in listOf(response, pem("OCSP RESPONSE", response))) {
            val result = tool.run(request(input, CertificateDecoderTool.OCSP_RESPONSE))
            assertEquals("0", result.details["responseStatus"])
            assertEquals("3", result.details["assertionCount"])
            assertContains(String(result.output), "asserted status good")
            assertContains(String(result.output), "asserted status revoked")
            assertContains(String(result.output), "asserted status unknown")
            assertTrue(result.warnings.any { it.contains("not a revocation verdict") })
        }
    }

    @Test
    fun `reports unsuccessful OCSP response and limits assertions`() {
        val unsuccessful = OCSPRespBuilder().build(OCSPRespBuilder.TRY_LATER, null).encoded
        val report = tool.run(request(unsuccessful, CertificateDecoderTool.OCSP_RESPONSE))
        assertEquals("3", report.details["responseStatus"])
        assertContains(String(report.output), "try later")
        val limited = tool.run(request(ocsp(101), CertificateDecoderTool.OCSP_RESPONSE))
        assertEquals("101", limited.details["assertionCount"])
        assertEquals("100", limited.details["displayedCount"])
        assertTrue(limited.warnings.any { it.contains("Only") })
    }

    @Test
    fun `rejects invalid OCSP encoding extra content and honors cancellation`() {
        val response = ocsp(1)
        val invalid = listOf(
            ByteArray(0), response + byteArrayOf(0), pem("X509 CRL", response),
            pem("OCSP RESPONSE", response) + pem("OCSP RESPONSE", response), ByteArray(4 * 1024 * 1024 + 1)
        )
        for (input in invalid) {
            assertTrue(tool.validate(request(input, CertificateDecoderTool.OCSP_RESPONSE)).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request(input, CertificateDecoderTool.OCSP_RESPONSE)) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(response, CertificateDecoderTool.OCSP_RESPONSE).copy(cancellation = cancelled)) }
    }

    @Test
    fun `queries a responder with the expected certificate identifier and clear warnings`() {
        val received = AtomicReference<ByteArray>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ocsp") { exchange ->
            assertEquals("POST", exchange.requestMethod)
            assertEquals("application/ocsp-request", exchange.requestHeaders.getFirst("Content-Type"))
            received.set(exchange.requestBody.readBytes())
            val response = ocsp(1)
            exchange.responseHeaders.add("Content-Type", "application/ocsp-response")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val certificate = caCertificate()
            val request = queryRequest(certificate, "http://127.0.0.1:${server.address.port}/ocsp")
            assertTrue(tool.validate(request).isEmpty())
            val result = tool.run(request)
            val ocspRequest = OCSPReq(received.get())
            assertEquals(1, ocspRequest.requestList.size)
            assertFalse(ocspRequest.hasExtensions())
            val id = ocspRequest.requestList.single().certID
            assertEquals(BigInteger.ONE, id.serialNumber)
            assertTrue(id.matchesIssuer(X509CertificateHolder(certificate), JcaDigestCalculatorProviderBuilder().build()))
            assertEquals("OCSP_QUERY", result.details["documentType"])
            assertContains(String(result.output), "not a revocation verdict")
            assertContains(String(result.output), "HTTP traffic can be observed")
            assertTrue(result.warnings.any { it.contains("No nonce") })
            assertEquals("false", OneShotOptions.reset(tool.descriptor, request.options)[CertificateDecoderTool.OCSP_CONFIRM])
            assertFalse(CertificateDecoderTool.OCSP_CONFIRM in SecretOptions.persistable(tool.descriptor, request.options, ""))
            assertFalse(tool.descriptor.autoRunWhen!!.evaluate(request.options))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `verifies only fresh issuer-signed matching OCSP assertions`() {
        val issuerBytes = caCertificate(canSignOcsp = true)
        val issuer = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(issuerBytes)) as java.security.cert.X509Certificate
        val id = CertificateID(JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1),
            X509CertificateHolder(issuerBytes), BigInteger.ONE)
        val now = Instant.parse("2026-06-01T12:00:00Z")
        val valid = issuerOcsp(id, now)
        assertEquals(id, OcspIssuerVerifier.verify(valid, issuer, id, now).id)
        val signingNotAllowed = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(caCertificate())) as java.security.cert.X509Certificate
        assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(valid, signingNotAllowed, id, now) }
        assertEquals(id, OcspIssuerVerifier.verify(issuerOcsp(id, now, byKey = true), issuer, id, now).id)
        val wrongId = CertificateID(JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1),
            X509CertificateHolder(issuerBytes), BigInteger.TWO)
        assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(valid, issuer, wrongId, now) }
        val wrongKey = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val invalidSignature = issuerOcsp(id, now, signingKey = wrongKey.private)
        assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(invalidSignature, issuer, id, now) }
        val wrongResponder = issuerOcsp(id, now, responder = X500Principal("CN=Someone else"))
        assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(wrongResponder, issuer, id, now) }
        for (invalid in listOf(
            issuerOcsp(id, now, thisUpdate = now.minusSeconds(25 * 3600)),
            issuerOcsp(id, now, thisUpdate = now.plusSeconds(301)),
            issuerOcsp(id, now, nextUpdate = null),
            issuerOcsp(id, now, nextUpdate = now.minusSeconds(301)),
            issuerOcsp(id, now, duplicate = true),
            issuerOcsp(id, now, critical = true),
            issuerOcsp(id, now, singleCritical = true),
            issuerOcsp(id, now, signatureAlgorithm = "SHA1withECDSA"),
            issuerOcsp(id, now.plusSeconds(301), thisUpdate = now.minusSeconds(60)),
            OCSPRespBuilder().build(OCSPRespBuilder.TRY_LATER, null).encoded,
            valid + byteArrayOf(0)
        )) {
            assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(invalid, issuer, id, now) }
        }
    }

    @Test
    fun `delegated OCSP responses require explicit permission and authorized no-check certificate`() {
        val issuerBytes = caCertificate()
        val issuer = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(issuerBytes)) as java.security.cert.X509Certificate
        val id = CertificateID(JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1),
            X509CertificateHolder(issuerBytes), BigInteger.ONE)
        val now = Instant.now()
        val responder = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        fun response(
            eku: Boolean = true, noCheck: Boolean = true, digitalSignature: Boolean = true,
            expired: Boolean = false, foreignIssuer: Boolean = false, duplicate: Boolean = false, unknownCritical: Boolean = false,
            malformedNoCheck: Boolean = false, criticalNoCheck: Boolean = false, weakCertSignature: Boolean = false,
            tooMany: Boolean = false, produced: Instant = now
        ): ByteArray {
            val name = X500Name("CN=Delegated responder")
            val start = now.minusSeconds(if (expired) 7200 else 3600)
            val end = now.plusSeconds(if (expired) -3600 else 3600)
            val builder = JcaX509v3CertificateBuilder(X500Name("CN=Example CA"), BigInteger.TWO,
                Date.from(start), Date.from(end), name, responder.public)
            if (eku) builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_OCSPSigning))
            builder.addExtension(Extension.keyUsage, true, KeyUsage(if (digitalSignature) KeyUsage.digitalSignature else KeyUsage.keyEncipherment))
            if (noCheck) builder.addExtension(ASN1ObjectIdentifier("1.3.6.1.5.5.7.48.1.5"), criticalNoCheck,
                if (malformedNoCheck) DEROctetString(byteArrayOf(1)) else DERNull.INSTANCE)
            if (unknownCritical) builder.addExtension(ASN1ObjectIdentifier("1.2.3.4"), true, DERNull.INSTANCE)
            val certKey = if (foreignIssuer) responder.private else keys.private
            val cert = builder.build(JcaContentSignerBuilder(if (weakCertSignature) "SHA1withECDSA" else "SHA256withECDSA").build(certKey))
            val ocsp = JcaBasicOCSPRespBuilder(X500Principal("CN=Delegated responder"))
            ocsp.addResponse(id, null, Date.from(produced.minusSeconds(60)), Date.from(now.plusSeconds(3600)), null)
            val certs = if (tooMany) Array(17) { cert } else if (duplicate) arrayOf(cert, cert) else arrayOf(cert)
            return OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL,
                ocsp.build(JcaContentSignerBuilder("SHA256withECDSA").build(responder.private), certs, Date.from(produced))).encoded
        }
        val valid = response()
        assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(valid, issuer, id, now) }
        val checked = OcspIssuerVerifier.verify(valid, issuer, id, now, allowDelegated = true)
        assertEquals(id, checked.id)
        assertTrue(checked.delegated)
        for (invalid in listOf(
            response(eku = false), response(noCheck = false), response(digitalSignature = false),
            response(expired = true), response(foreignIssuer = true), response(duplicate = true),
            response(unknownCritical = true), response(malformedNoCheck = true), response(criticalNoCheck = true),
            response(weakCertSignature = true), response(tooMany = true), response(produced = now.minusSeconds(7200))
        )) {
            assertFailsWith<IllegalArgumentException> { OcspIssuerVerifier.verify(invalid, issuer, id, now, allowDelegated = true) }
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/ocsp-response")
            exchange.sendResponseHeaders(200, valid.size.toLong())
            exchange.responseBody.use { it.write(valid) }
        }
        server.start()
        try {
            val base = queryRequest(issuerBytes, "http://127.0.0.1:${server.address.port}/")
            val checkedRequest = base.copy(options = base.options + mapOf(
                CertificateDecoderTool.OCSP_VERIFY_ISSUER to "true",
                CertificateDecoderTool.OCSP_ALLOW_DELEGATED to "true"
            ))
            assertTrue(tool.validate(checkedRequest).isEmpty())
            val result = tool.run(checkedRequest)
            assertEquals("true", result.details["delegatedSignatureChecked"])
            assertTrue(result.warnings.any { it.contains("revocation was not checked") })
            assertContains(String(result.output), "delegated signature")
            assertTrue(tool.validate(checkedRequest.copy(options = checkedRequest.options -
                CertificateDecoderTool.OCSP_VERIFY_ISSUER)).isNotEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `opt-in OCSP query marks only the verified issuer assertion`() {
        val certificate = caCertificate(canSignOcsp = true)
        val response = AtomicReference<ByteArray>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val id = OCSPReq(exchange.requestBody.readBytes()).requestList.single().certID
            val body = issuerOcsp(id, Instant.now())
            response.set(body)
            exchange.responseHeaders.add("Content-Type", "application/ocsp-response")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val request = queryRequest(certificate, "http://127.0.0.1:${server.address.port}/")
                .let { it.copy(options = it.options + (CertificateDecoderTool.OCSP_VERIFY_ISSUER to "true")) }
            val result = tool.run(request)
            assertEquals("true", result.details["issuerSignatureChecked"])
            assertContains(String(result.output), "issuer signature, certificate identifier and freshness checked")
            assertTrue(result.warnings.any { it.contains("Issuer trust") })
            assertTrue(result.warnings.any { it.contains("No nonce") })
            val offline = tool.run(this.request(response.get(), CertificateDecoderTool.OCSP_RESPONSE))
            assertTrue(offline.warnings.any { it.contains("unverified") })
        } finally {
            server.stop(0)
        }
    }

    private fun issuerOcsp(
        id: CertificateID,
        now: Instant,
        thisUpdate: Instant = now.minusSeconds(60),
        nextUpdate: Instant? = now.plusSeconds(3600),
        signingKey: PrivateKey = keys.private,
        responder: X500Principal = X500Principal("CN=Example CA"),
        duplicate: Boolean = false,
        critical: Boolean = false,
        singleCritical: Boolean = false,
        byKey: Boolean = false,
        signatureAlgorithm: String = "SHA256withECDSA"
    ): ByteArray {
        val builder = if (byKey) JcaBasicOCSPRespBuilder(keys.public,
            JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)) else JcaBasicOCSPRespBuilder(responder)
        val singleExtensions = if (singleCritical) ExtensionsGenerator().apply {
            addExtension(ASN1ObjectIdentifier("1.2.3.4"), true, DEROctetString(byteArrayOf(1)))
        }.generate() else null
        builder.addResponse(id, null, Date.from(thisUpdate), nextUpdate?.let(Date::from), singleExtensions)
        if (duplicate) builder.addResponse(id, null, Date.from(thisUpdate), nextUpdate?.let(Date::from), null)
        if (critical) {
            val extensions = ExtensionsGenerator()
            extensions.addExtension(ASN1ObjectIdentifier("1.2.3.4"), true, DEROctetString(byteArrayOf(1)))
            builder.setResponseExtensions(extensions.generate())
        }
        val signed = builder.build(JcaContentSignerBuilder(signatureAlgorithm).build(signingKey), null, Date.from(now))
        return OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL, signed).encoded
    }

    @Test
    fun `rejects invalid query input and responder failures without following redirects`() {
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            calls.incrementAndGet()
            when (exchange.requestURI.path) {
                "/redirect" -> {
                    exchange.responseHeaders.add("Location", "/target")
                    exchange.sendResponseHeaders(302, -1)
                }
                "/large" -> {
                    exchange.responseHeaders.add("Content-Type", "application/ocsp-response")
                    exchange.sendResponseHeaders(200, (1024 * 1024 + 1).toLong())
                    try {
                        exchange.responseBody.use { it.write(ByteArray(1024 * 1024 + 1)) }
                    } catch (_: java.io.IOException) {
                        exchange.close()
                    }
                }
                "/wrong-type" -> {
                    exchange.responseHeaders.add("Content-Type", "text/plain")
                    exchange.sendResponseHeaders(200, 1)
                    exchange.responseBody.use { it.write(1) }
                }
                else -> exchange.sendResponseHeaders(503, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            val certificate = caCertificate()
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val valid = queryRequest(certificate, "$baseUrl/redirect")
            val noConfirmation = valid.copy(options = valid.options - CertificateDecoderTool.OCSP_CONFIRM)
            assertTrue(tool.validate(noConfirmation).isNotEmpty())
            for (url in listOf("file:///tmp/ocsp", "http://user:password@localhost/", "http://localhost/#fragment", "http://localhost:99999")) {
                assertTrue(tool.validate(valid.copy(options = valid.options + (CertificateDecoderTool.OCSP_URL to url))).isNotEmpty())
            }
            val other = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(ExampleSamples.CERTIFICATE.toByteArray())).encoded
            assertTrue(tool.validate(valid.copy(options = valid.options +
                (CertificateDecoderTool.OCSP_ISSUER to pem("CERTIFICATE", other).decodeToString()))).isNotEmpty())
            assertTrue(tool.validate(valid.copy(input = certificate + byteArrayOf(0))).isNotEmpty())
            assertEquals(0, calls.get())
            assertContains(assertFailsWith<IllegalArgumentException> { tool.run(valid) }.message.orEmpty(), "302")
            assertEquals(1, calls.get())
            for (path in listOf("large", "wrong-type", "failure")) {
                val request = valid.copy(options = valid.options + (CertificateDecoderTool.OCSP_URL to "$baseUrl/$path"))
                assertFailsWith<IllegalArgumentException> { tool.run(request) }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `cancels a query while waiting for the responder`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            arrived.countDown()
            release.await(5, TimeUnit.SECONDS)
            exchange.close()
        }
        val executor = Executors.newSingleThreadExecutor()
        val cancelled = AtomicBoolean()
        server.start()
        try {
            val token = object : CancellationToken { override val cancelled get() = cancelled.get() }
            val request = queryRequest(caCertificate(), "http://127.0.0.1:${server.address.port}/").copy(cancellation = token)
            val future = executor.submit<Boolean> {
                try {
                    tool.run(request)
                    false
                } catch (_: CancellationException) {
                    true
                }
            }
            assertTrue(arrived.await(5, TimeUnit.SECONDS))
            cancelled.set(true)
            assertTrue(future.get(3, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun `times out when response body stalls after headers`() {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/ocsp-response")
            exchange.sendResponseHeaders(200, 2)
            exchange.responseBody.write(0x30)
            exchange.responseBody.flush()
            release.await(20, TimeUnit.SECONDS)
            exchange.close()
        }
        server.start()
        try {
            val request = queryRequest(caCertificate(), "http://127.0.0.1:${server.address.port}/")
            val start = System.nanoTime()
            val error = assertFailsWith<IllegalArgumentException> { tool.run(request) }
            val elapsed = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)
            assertContains(error.message.orEmpty(), "timed out")
            assertTrue(elapsed < 19)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    private fun queryRequest(certificate: ByteArray, url: String): UtilityRequest =
        request(certificate, CertificateDecoderTool.OCSP_QUERY).copy(options = mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.OCSP_QUERY,
            CertificateDecoderTool.OCSP_ISSUER to pem("CERTIFICATE", certificate).decodeToString(),
            CertificateDecoderTool.OCSP_URL to url,
            CertificateDecoderTool.OCSP_CONFIRM to "true"
        ))

    private fun ocsp(count: Int): ByteArray {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val certificate = X509CertificateHolder(
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(ExampleSamples.CERTIFICATE.toByteArray())).encoded
        )
        val calculator = JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)
        val builder = JcaBasicOCSPRespBuilder(X500Principal("CN=Example responder"))
        val now = Date.from(Instant.parse("2026-01-01T00:00:00Z"))
        repeat(count) { index ->
            val id = CertificateID(calculator, certificate, BigInteger.valueOf(index.toLong() + 1))
            val status = when (index % 3) {
                0 -> null
                1 -> RevokedStatus(now, CRLReason.keyCompromise)
                else -> UnknownStatus()
            }
            builder.addResponse(id, status, now, Date(now.time + 86_400_000))
        }
        val signed = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private), null, now)
        return OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL, signed).encoded
    }

    @Test
    fun `bounds displayed CRL entries without misreporting the total`() {
        val result = tool.run(request(crl(PkiDocumentInspector.MAX_ENTRIES + 1), CertificateDecoderTool.CRL))
        assertEquals("1001", result.details["revokedCount"])
        assertEquals("1000", result.details["displayedCount"])
        assertTrue(result.warnings.any { it.contains("Only 1,000") || it.contains("Only 1000") })
        assertFalse(String(result.output).contains("Serial 3E9;"))
    }

    @Test
    fun `inspects and exports CRLs from PEM DER and BER signed data`() {
        val first = crl(1)
        val second = crl(2)
        val generator = CMSSignedDataGenerator().apply {
            addCRL(X509CRLHolder(first))
            addCRL(X509CRLHolder(second))
        }
        val signed = generator.generate(CMSAbsentContent())
        val der = signed.toASN1Structure().getEncoded(ASN1Encoding.DER)
        val ber = signed.encoded
        val inputs = listOf(der, ber, pem("PKCS7", ber))
        for (input in inputs) {
            val base = request(input, CertificateDecoderTool.PKCS7_CRLS)
            val report = tool.run(base)
            assertEquals("2", report.details["crlCount"])
            assertContains(String(report.output), "CN=Example CA")
            assertTrue(report.warnings.any { it.contains("not verified") })
            assertTrue(report.warnings.any { it.contains("not a revocation decision") })
            val exported = tool.run(base.copy(options = base.options + (CertificateDecoderTool.PKCS7_CRL_OUTPUT to "pem")))
            val parsed = CertificateFactory.getInstance("X.509").generateCRLs(ByteArrayInputStream(exported.output))
            assertEquals(setOf(first.toList(), second.toList()), parsed.map { (it as X509CRL).encoded.toList() }.toSet())
            val derRequest = base.copy(options = base.options + (CertificateDecoderTool.PKCS7_CRL_OUTPUT to "der"))
            assertContains(tool.validate(derRequest).single().reason, "exactly one")
        }
        val one = CMSSignedDataGenerator().apply { addCRL(X509CRLHolder(first)) }.generate(CMSAbsentContent()).encoded
        val base = request(one, CertificateDecoderTool.PKCS7_CRLS)
        val exported = tool.run(base.copy(options = base.options + (CertificateDecoderTool.PKCS7_CRL_OUTPUT to "der")))
        assertEquals(OutputKind.BINARY, exported.outputKind)
        assertTrue(first.contentEquals(exported.output))
    }

    @Test
    fun `rejects unsupported mixed oversized and empty PKCS7 revocation input`() {
        val one = CMSSignedDataGenerator().apply { addCRL(X509CRLHolder(crl(1))) }.generate(CMSAbsentContent()).encoded
        val empty = CMSSignedDataGenerator().generate(CMSAbsentContent()).encoded
        val unsupported = CMSSignedDataGenerator().apply {
            addOtherRevocationInfo(ASN1ObjectIdentifier("1.2.3.4"), DEROctetString(byteArrayOf(1)))
        }.generate(CMSAbsentContent()).encoded
        val excessive = CMSSignedDataGenerator().apply {
            repeat(33) { addCRL(X509CRLHolder(crl(1))) }
        }.generate(CMSAbsentContent()).encoded
        val inputs = listOf(
            empty to "no X.509 CRLs",
            unsupported to "unsupported",
            excessive to "32",
            (one + byteArrayOf(0)) to "valid single",
            (pem("PKCS7", one) + pem("PKCS7", one)) to "one PKCS#7",
            (one + ByteArray(4 * 1024 * 1024)) to "4 MiB"
        )
        for ((bytes, reason) in inputs) {
            val input = request(bytes, CertificateDecoderTool.PKCS7_CRLS)
            assertContains(tool.validate(input).single().reason, reason)
            assertFailsWith<IllegalArgumentException> { tool.run(input) }
        }
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(one, CertificateDecoderTool.PKCS7_CRLS, token)) }
    }

    @Test
    fun `bounds displayed revocations across all CRLs in a container`() {
        val generator = CMSSignedDataGenerator().apply {
            addCRL(X509CRLHolder(crl(1001)))
            addCRL(X509CRLHolder(crl(1001)))
        }
        val result = tool.run(request(generator.generate(CMSAbsentContent()).encoded, CertificateDecoderTool.PKCS7_CRLS))
        assertEquals(1000, Regex("Serial [0-9A-F]+;").findAll(String(result.output)).count())
        assertTrue(result.warnings.any { it.contains("Only") })
    }

    @Test
    fun `packages CRLs with optional certificates in PKCS7 PEM and DER`() {
        val source = crl(2)
        for (certificates in listOf("", ExampleSamples.CERTIFICATE)) {
            for (mode in listOf("pkcs7-pem", "pkcs7-der")) {
                val base = request(source, CertificateDecoderTool.CRL)
                val result = tool.run(base.copy(options = base.options + mapOf(
                    CertificateDecoderTool.CRL_OUTPUT to mode,
                    CertificateDecoderTool.CRL_CERTIFICATES to certificates
                )))
                val data = if (mode == "pkcs7-pem") {
                    PemReader(StringReader(String(result.output))).use { it.readPemObject().content }
                } else {
                    assertEquals(OutputKind.BINARY, result.outputKind)
                    result.output
                }
                val container = CMSSignedData(data)
                assertEquals(if (certificates.isEmpty()) 0 else 1, container.certificates.getMatches(null).size)
                assertTrue(source.contentEquals(container.crLs.getMatches(null).single().encoded))
                assertTrue(container.signerInfos.signers.isEmpty())
                assertEquals(null, container.signedContent)
                assertTrue(result.warnings.any { it.contains("does not verify") })
                val extracted = tool.run(request(data, CertificateDecoderTool.PKCS7_CRLS))
                assertEquals("1", extracted.details["crlCount"])
            }
        }
    }

    @Test
    fun `CRL packaging rejects invalid certificate input and preserves default inspection`() {
        val source = request(crl(1), CertificateDecoderTool.CRL)
        assertContains(String(tool.run(source).output), "Revoked entries")
        val base = source.copy(options = source.options + (CertificateDecoderTool.CRL_OUTPUT to "pkcs7-der"))
        for (text in listOf(
            "not a certificate",
            ExampleSamples.CERTIFICATE + "\n-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----",
            ExampleSamples.CERTIFICATE + " extra",
            "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----",
            List(65) { ExampleSamples.CERTIFICATE }.joinToString("\n")
        )) {
            val invalid = base.copy(options = base.options + (CertificateDecoderTool.CRL_CERTIFICATES to text))
            assertEquals(CertificateDecoderTool.CRL_CERTIFICATES, tool.validate(invalid).single().optionKey)
            assertFailsWith<IllegalArgumentException> { tool.run(invalid) }
        }
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(base.copy(cancellation = token)) }
    }

    @Test
    fun `signs a CSR with a matching CA and copies SAN only when requested`() {
        val now = Instant.parse("2024-06-01T00:00:00Z")
        val signer = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))
        val ca = caCertificate()
        val base = signingRequest(ca, keys.private.encoded)
        for (copySan in listOf(false, true)) {
            val result = signer.run(base.copy(options = base.options + (CertificateDecoderTool.COPY_SAN to copySan.toString())))
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(result.output)) as java.security.cert.X509Certificate
            certificate.verify(keys.public)
            assertEquals(-1, certificate.basicConstraints)
            assertEquals(null, certificate.keyUsage)
            assertEquals(null, certificate.extendedKeyUsage)
            assertEquals(now, certificate.notBefore.toInstant())
            assertEquals(now.plusSeconds(30 * 86400L), certificate.notAfter.toInstant())
            assertEquals("CN=request.example", certificate.subjectX500Principal.name)
            if (copySan) assertEquals("request.example", certificate.subjectAlternativeNames.single()[1])
            else assertEquals(null, certificate.subjectAlternativeNames)
            assertTrue(result.warnings.any { it.contains("Stateless") })
            assertFalse(String(result.output).contains("PRIVATE KEY"))
        }
        val descriptor = signer.descriptor
        assertTrue(CertificateDecoderTool.CA_PRIVATE_KEY in SecretOptions.keys(descriptor))
        assertTrue(CertificateDecoderTool.CA_KEY_PASSWORD in SecretOptions.keys(descriptor))
        val kept = SecretOptions.persistable(descriptor, base.options, "")
        assertFalse(CertificateDecoderTool.CA_PRIVATE_KEY in kept)
        assertFalse(CertificateDecoderTool.CONFIRM_SIGN in kept)
        assertEquals("false", OneShotOptions.reset(descriptor, base.options)[CertificateDecoderTool.CONFIRM_SIGN])
        assertFalse(descriptor.autoRunWhen!!.evaluate(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR)))
    }

    @Test
    fun `signing rejects invalid requests mismatched keys unauthorized CAs and excessive validity`() {
        val now = Instant.parse("2024-06-01T00:00:00Z")
        val signer = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))
        val base = signingRequest(caCertificate(), keys.private.encoded)
        val noConfirmation = base.copy(options = base.options - CertificateDecoderTool.CONFIRM_SIGN)
        assertEquals(CertificateDecoderTool.CONFIRM_SIGN, signer.validate(noConfirmation).single().optionKey)
        val modified = base.input.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertFailsWith<IllegalArgumentException> { signer.run(base.copy(input = modified)) }
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val mismatch = signingRequest(caCertificate(), other.private.encoded)
        assertContains(assertFailsWith<IllegalArgumentException> { signer.run(mismatch) }.message.orEmpty(), "does not match")
        val notCa = signingRequest(caCertificate(isCa = false), keys.private.encoded)
        assertContains(assertFailsWith<IllegalArgumentException> { signer.run(notCa) }.message.orEmpty(), "must be a CA")
        val noSigningUsage = signingRequest(caCertificate(canSign = false), keys.private.encoded)
        assertContains(assertFailsWith<IllegalArgumentException> { signer.run(noSigningUsage) }.message.orEmpty(), "must be a CA")
        val excessive = base.copy(options = base.options + (CertificateDecoderTool.SIGN_VALIDITY_DAYS to "36500"))
        assertContains(assertFailsWith<IllegalArgumentException> { signer.run(excessive) }.message.orEmpty(), "outlive")
        val mixedCa = base.copy(options = base.options + (CertificateDecoderTool.CA_CERTIFICATE to (pem("CERTIFICATE", caCertificate()).decodeToString().repeat(2))))
        assertFailsWith<IllegalArgumentException> { signer.run(mixedCa) }
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { signer.run(base.copy(cancellation = token)) }
    }

    @Test
    fun `stateful issuance binds policy and CSR to a recoverable operation`() {
        val now = Instant.parse("2024-06-01T00:00:00Z")
        val request = signingRequest(caCertificate(), keys.private.encoded)
        val location = StoreTestDatabase.newLocation()
        val operation = UUID.randomUUID()
        val first = StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val issuer = StatefulCertificateIssuer(CertificateRequestSigner(Clock.fixed(now, ZoneOffset.UTC)), ledger)
            val issued = issuer.issue(request, operation)
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(issued.certificate)) as java.security.cert.X509Certificate
            assertEquals(BigInteger.ONE, certificate.serialNumber)
            certificate.verify(keys.public)
            assertFailsWith<IllegalArgumentException> {
                issuer.issue(request.copy(options = request.options + (CertificateDecoderTool.COPY_SAN to "true")), operation)
            }
            assertFailsWith<IllegalArgumentException> { issuer.issue(request.copy(input = csr("CN=other")), operation) }
            issued
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val issuer = StatefulCertificateIssuer(CertificateRequestSigner(Clock.fixed(now, ZoneOffset.UTC)), ledger)
            assertTrue(first.certificate.contentEquals(issuer.issue(request, operation).certificate))
            assertTrue(first.certificate.contentEquals(ledger.find(operation)!!.certificate))
            val invalid = request.input.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
            val failedId = UUID.randomUUID()
            assertFailsWith<IllegalArgumentException> { issuer.issue(request.copy(input = invalid), failedId) }
            assertEquals(null, ledger.find(failedId))
            val next = issuer.issue(request.copy(charset = Charsets.UTF_16), UUID.randomUUID())
            assertEquals(2L, next.serial)
        }
    }

    @Test
    fun `recorded signing requires consent and recovers after reopening without the key`() {
        val now = Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC)
        val location = StoreTestDatabase.newLocation()
        val operation = UUID.randomUUID().toString()
        val base = signingRequest(caCertificate(), keys.private.encoded)
        val request = base.copy(options = base.options + mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR_RECORDED,
            CertificateDecoderTool.CA_OPERATION_ID to operation,
            CertificateDecoderTool.CA_CONFIRM_RECORDING to "true"
        ))
        assertTrue(CertificateDecoderTool(now).validate(request).single().reason.contains("unavailable"))
        val issued = StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val signer = CertificateDecoderTool(now) { ledger }
            val noConsent = request.copy(options = request.options - CertificateDecoderTool.CA_CONFIRM_RECORDING)
            assertEquals(CertificateDecoderTool.CA_CONFIRM_RECORDING, signer.validate(noConsent).single().optionKey)
            val invalidId = request.copy(options = request.options + (CertificateDecoderTool.CA_OPERATION_ID to "1-1-1-1-1"))
            assertEquals(CertificateDecoderTool.CA_OPERATION_ID, signer.validate(invalidId).single().optionKey)
            assertFalse(signer.descriptor.autoRunWhen!!.evaluate(request.options))
            assertEquals("false", OneShotOptions.reset(signer.descriptor, request.options)[CertificateDecoderTool.CA_CONFIRM_RECORDING])
            signer.run(request).output
        }
        StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val signer = CertificateDecoderTool(now) { ledger }
            val recover = request.copy(input = byteArrayOf(), options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_RECOVER,
                CertificateDecoderTool.CA_OPERATION_ID to operation
            ))
            assertTrue(issued.contentEquals(signer.run(recover).output))
        }
        SwingUtilities.invokeAndWait {
            val descriptor = CertificateDecoderTool(now).descriptor
            val state = OptionFormState(descriptor.options, request.options)
            val form = OptionFormBuilder.build(state, descriptor.id)
            assertTrue(state.isVisible(CertificateDecoderTool.CA_OPERATION_ID))
            assertTrue(state.isVisible(CertificateDecoderTool.CA_CONFIRM_RECORDING))
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_RECOVER))
            assertTrue(state.isVisible(CertificateDecoderTool.CA_OPERATION_ID))
            assertFalse(state.isVisible(CertificateDecoderTool.CA_PRIVATE_KEY))
            assertFalse(state.isVisible(CertificateDecoderTool.CA_CONFIRM_RECORDING))
        }
    }

    @Test
    fun `recorded issuance index filters and paginates by issuer and serial`() {
        val now = Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC)
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = CaIssuanceLedger(connection)
            val signer = CertificateDecoderTool(now) { ledger }
            val base = signingRequest(caCertificate(), keys.private.encoded)
            val ids = List(2) { UUID.randomUUID().toString() }
            for (id in ids) {
                signer.run(base.copy(options = base.options + mapOf(
                    CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR_RECORDED,
                    CertificateDecoderTool.CA_OPERATION_ID to id,
                    CertificateDecoderTool.CA_CONFIRM_RECORDING to "true"
                )))
            }
            val index = base.copy(input = byteArrayOf(), options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_INDEX,
                CertificateDecoderTool.CA_CERTIFICATE to base.options.getValue(CertificateDecoderTool.CA_CERTIFICATE),
                CertificateDecoderTool.CA_AFTER_SERIAL to "1"
            ))
            val result = signer.run(index)
            val json = JsonMapper().readTree(result.output)
            assertEquals(1, json["entries"].size())
            assertEquals(ids[1], json["entries"][0]["operationId"].asString())
            assertEquals("2", json["entries"][0]["serialNumberDecimal"].asString())
            assertEquals("not-marked-revoked", json["entries"][0]["localStatus"].asString())
            assertTrue(result.warnings.any { it.contains("revocation status") })
            assertFalse(signer.descriptor.autoRunWhen!!.evaluate(index.options))
            val revoke = index.copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_REVOKE,
                CertificateDecoderTool.CA_CERTIFICATE to base.options.getValue(CertificateDecoderTool.CA_CERTIFICATE),
                CertificateDecoderTool.CA_OPERATION_ID to ids[1],
                CertificateDecoderTool.CA_REVOCATION_REASON to CaRevocationReason.KEY_COMPROMISE.name
            ))
            assertEquals(CertificateDecoderTool.CA_CONFIRM_REVOCATION, signer.validate(revoke).single().optionKey)
            val invalidReason = revoke.copy(options = revoke.options + (CertificateDecoderTool.CA_REVOCATION_REASON to CaRevocationReason.CERTIFICATE_HOLD.name))
            assertEquals(CertificateDecoderTool.CA_REVOCATION_REASON, signer.validate(invalidReason).single().optionKey)
            val confirmed = revoke.copy(options = revoke.options + (CertificateDecoderTool.CA_CONFIRM_REVOCATION to "true"))
            assertTrue(signer.run(confirmed).warnings.any { it.contains("not published") })
            assertEquals("false", OneShotOptions.reset(signer.descriptor, confirmed.options)[CertificateDecoderTool.CA_CONFIRM_REVOCATION])
            assertFalse(signer.descriptor.autoRunWhen!!.evaluate(confirmed.options))
            val updated = JsonMapper().readTree(signer.run(index).output)
            assertEquals("revoked", updated["entries"][0]["localStatus"].asString())
            val recovery = index.copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_RECOVER,
                CertificateDecoderTool.CA_OPERATION_ID to ids[1]
            ))
            assertTrue(signer.run(recovery).warnings.any { it.contains("marked revoked locally") })
            val invalid = index.copy(options = index.options + (CertificateDecoderTool.CA_AFTER_SERIAL to "-1"))
            assertEquals(CertificateDecoderTool.CA_AFTER_SERIAL, signer.validate(invalid).single().optionKey)
            val invalidCa = index.copy(options = index.options + (CertificateDecoderTool.CA_CERTIFICATE to "bad"))
            assertEquals(CertificateDecoderTool.CA_CERTIFICATE, signer.validate(invalidCa).single().optionKey)
        }
        SwingUtilities.invokeAndWait {
            val state = OptionFormState(tool.descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_INDEX))
            assertTrue(state.isVisible(CertificateDecoderTool.CA_CERTIFICATE))
            assertTrue(state.isVisible(CertificateDecoderTool.CA_AFTER_SERIAL))
            assertFalse(state.isVisible(CertificateDecoderTool.CA_PRIVATE_KEY))
            val revokeState = OptionFormState(tool.descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_REVOKE))
            assertTrue(revokeState.isVisible(CertificateDecoderTool.CA_OPERATION_ID))
            assertTrue(revokeState.isVisible(CertificateDecoderTool.CA_CONFIRM_REVOCATION))
            assertFalse(revokeState.isVisible(CertificateDecoderTool.CA_PRIVATE_KEY))
        }
    }

    @Test
    fun `recorded CRL signs local revocations and can be recovered`() {
        val now = Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC)
        val location = StoreTestDatabase.newLocation()
        val crlId = UUID.randomUUID().toString()
        val base = signingRequest(caCertificate(canSignCrl = true), keys.private.encoded)
        val issuedId = UUID.randomUUID()
        val issuedCrl = StoreTestDatabase.open(location).use { connection ->
            val ledger = CaIssuanceLedger(connection, now)
            val tool = CertificateDecoderTool(now) { ledger }
            tool.run(base.copy(options = base.options + mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR_RECORDED,
                CertificateDecoderTool.CA_OPERATION_ID to issuedId.toString(),
                CertificateDecoderTool.CA_CONFIRM_RECORDING to "true"
            )))
            ledger.revoke(CertificateRequestSigner(now).issuer(base), issuedId, CaRevocationReason.KEY_COMPROMISE, CancellationToken.NEVER)
            val create = base.copy(input = byteArrayOf(), options = base.options + mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_CRL_CREATE,
                CertificateDecoderTool.CA_OPERATION_ID to crlId,
                CertificateDecoderTool.CA_CRL_DAYS to "7"
            ))
            assertTrue(tool.validate(create).isEmpty())
            assertFalse(tool.descriptor.autoRunWhen!!.evaluate(create.options))
            val failedId = UUID.randomUUID()
            val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val wrongKey = create.copy(options = create.options + mapOf(
                CertificateDecoderTool.CA_OPERATION_ID to failedId.toString(),
                CertificateDecoderTool.CA_PRIVATE_KEY to pem("PRIVATE KEY", other.private.encoded).decodeToString()
            ))
            assertFailsWith<java.security.SignatureException> { tool.run(wrongKey) }
            assertEquals(null, ledger.findCrl(failedId))
            val noCrlUsage = create.copy(options = create.options + mapOf(
                CertificateDecoderTool.CA_OPERATION_ID to UUID.randomUUID().toString(),
                CertificateDecoderTool.CA_CERTIFICATE to pem("CERTIFICATE", caCertificate()).decodeToString()
            ))
            assertFailsWith<IllegalArgumentException> { tool.run(noCrlUsage) }
            val expired = CertificateDecoderTool(Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)) {
                CaIssuanceLedger(connection, Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC))
            }
            assertFailsWith<IllegalArgumentException> {
                expired.run(create.copy(options = create.options + (CertificateDecoderTool.CA_OPERATION_ID to UUID.randomUUID().toString())))
            }
            val cancelled = object : CancellationToken { override val cancelled = true }
            assertFailsWith<CancellationException> { tool.run(create.copy(cancellation = cancelled)) }
            val result = tool.run(create)
            val crl = CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(result.output))
                as java.security.cert.X509CRL
            crl.verify(keys.public)
            assertEquals(1, crl.revokedCertificates.size)
            assertEquals("1", result.details["crlNumber"])
            assertTrue(result.warnings.any { it.contains("not been published") })
            assertEquals(CertificateDecoderTool.CA_CRL_DAYS,
                tool.validate(create.copy(options = create.options + (CertificateDecoderTool.CA_CRL_DAYS to "0"))).single().optionKey)
            result.output
        }
        StoreTestDatabase.open(location).use { connection ->
            val tool = CertificateDecoderTool(now) { CaIssuanceLedger(connection, now) }
            val recover = base.copy(input = byteArrayOf(), options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_CRL_RECOVER,
                CertificateDecoderTool.CA_OPERATION_ID to crlId
            ))
            assertContentEquals(issuedCrl, tool.run(recover).output)
            val cancelled = object : CancellationToken { override val cancelled = true }
            assertFailsWith<CancellationException> { tool.run(recover.copy(cancellation = cancelled)) }
        }
        SwingUtilities.invokeAndWait {
            val tool = CertificateDecoderTool(now)
            val createState = OptionFormState(tool.descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_CRL_CREATE))
            assertTrue(createState.isVisible(CertificateDecoderTool.CA_PRIVATE_KEY))
            assertTrue(createState.isVisible(CertificateDecoderTool.CA_CRL_DAYS))
            val recoverState = OptionFormState(tool.descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CA_CRL_RECOVER))
            assertTrue(recoverState.isVisible(CertificateDecoderTool.CA_OPERATION_ID))
            assertFalse(recoverState.isVisible(CertificateDecoderTool.CA_PRIVATE_KEY))
        }
    }

    @Test
    fun `TLS profiles add explicit usages and require server alternative names`() {
        val signer = CertificateDecoderTool(Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC))
        val base = signingRequest(caCertificate(), keys.private.encoded)
        val server = base.copy(options = base.options + (CertificateDecoderTool.SIGN_PROFILE to CertificateDecoderTool.PROFILE_TLS_SERVER))
        assertEquals(CertificateDecoderTool.COPY_SAN, signer.validate(server).single().optionKey)
        val serverWithSan = server.copy(options = server.options + (CertificateDecoderTool.COPY_SAN to "true"))
        fun signed(request: UtilityRequest): java.security.cert.X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(signer.run(request).output))
                as java.security.cert.X509Certificate
        val ec = signed(serverWithSan)
        assertTrue(ec.keyUsage[0])
        assertFalse(ec.keyUsage[2])
        assertEquals(listOf("1.3.6.1.5.5.7.3.1"), ec.extendedKeyUsage)
        assertTrue(ec.criticalExtensionOIDs.contains(Extension.keyUsage.id))
        assertEquals("request.example", ec.subjectAlternativeNames.single()[1])
        val clientRequest = base.copy(options = base.options + (CertificateDecoderTool.SIGN_PROFILE to CertificateDecoderTool.PROFILE_TLS_CLIENT))
        val client = signed(clientRequest)
        assertTrue(client.keyUsage[0])
        assertFalse(client.keyUsage[2])
        assertEquals(listOf("1.3.6.1.5.5.7.3.2"), client.extendedKeyUsage)
        assertEquals(null, client.subjectAlternativeNames)
        val warnings = signer.run(clientRequest).warnings.joinToString(" ")
        assertContains(warnings, "No CSR extensions were copied")
        assertFalse(warnings.contains("no inferred key usage"))
        assertContains(warnings, "do not verify names")
        val noSan = JcaPKCS10CertificationRequestBuilder(X500Principal("CN=request.example"), keys.public)
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
        assertFailsWith<IllegalArgumentException> { signer.run(serverWithSan.copy(input = noSan)) }
        fun csrWithName(name: GeneralName): ByteArray {
            val requested = ExtensionsGenerator().apply { addExtension(Extension.subjectAlternativeName, false, GeneralNames(name)) }
            return JcaPKCS10CertificationRequestBuilder(X500Principal("CN=request.example"), keys.public)
                .addAttribute(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest, requested.generate())
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
        }
        assertFailsWith<IllegalArgumentException> {
            signer.run(serverWithSan.copy(input = csrWithName(GeneralName(GeneralName.uniformResourceIdentifier, "https://example.test"))))
        }
        assertFailsWith<IllegalArgumentException> {
            signer.run(serverWithSan.copy(input = csrWithName(GeneralName(GeneralName.iPAddress, DEROctetString(byteArrayOf(1))))))
        }
        signed(serverWithSan.copy(input = csrWithName(GeneralName(GeneralName.iPAddress, "192.0.2.1"))))
        val invalid = base.copy(options = base.options + (CertificateDecoderTool.SIGN_PROFILE to "unknown"))
        assertEquals(CertificateDecoderTool.SIGN_PROFILE, signer.validate(invalid).single().optionKey)
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val extensions = ExtensionsGenerator().apply {
            addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, "request.example")))
        }
        val rsaCsr = JcaPKCS10CertificationRequestBuilder(X500Principal("CN=request.example"), rsa.public)
            .addAttribute(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest, extensions.generate())
            .build(JcaContentSignerBuilder("SHA256withRSA").build(rsa.private)).encoded
        val rsaCertificate = signed(serverWithSan.copy(input = rsaCsr))
        assertTrue(rsaCertificate.keyUsage[0])
        assertTrue(rsaCertificate.keyUsage[2])
        rsaCertificate.verify(keys.public)
    }

    @Test
    fun `TLS profile choice is visible only during signing`() {
        SwingUtilities.invokeAndWait {
            val state = OptionFormState(tool.descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR))
            val form = OptionFormBuilder.build(state, tool.descriptor.id)
            val profile = form.componentFor(CertificateDecoderTool.SIGN_PROFILE) as JComboBox<*>
            assertTrue(state.isVisible(CertificateDecoderTool.SIGN_PROFILE))
            assertEquals(CertificateDecoderTool.PROFILE_DEFAULT, state.requestValues[CertificateDecoderTool.SIGN_PROFILE])
            profile.selectedItem = CertificateDecoderTool.PROFILE_TLS_SERVER
            assertEquals(CertificateDecoderTool.PROFILE_TLS_SERVER, state.requestValues[CertificateDecoderTool.SIGN_PROFILE])
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE))
            assertFalse(state.isVisible(CertificateDecoderTool.SIGN_PROFILE))
        }
    }

    @Test
    fun `optional subject checks enforce unambiguous common name and issuer organization`() {
        val signer = CertificateDecoderTool(Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC))
        val base = signingRequest(caCertificate(subject = "CN=Example CA,O=Acme Corp"), keys.private.encoded)
        val policy = base.options + mapOf(
            CertificateDecoderTool.REQUIRE_COMMON_NAME to "true",
            CertificateDecoderTool.MATCH_ORGANIZATION to "true"
        )
        val valid = base.copy(input = csr("CN=request.example,O=acme  corp"), options = policy)
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(signer.run(valid).output)) as java.security.cert.X509Certificate
        certificate.verify(keys.public)
        for (subject in listOf(
            "O=Acme Corp", "CN=,O=Acme Corp", "CN=#020101,O=Acme Corp", "CN=one,CN=two,O=Acme Corp",
            "CN=one", "CN=one,O=Other", "CN=one,O=Acme Corp,O=Other"
        )) {
            assertFailsWith<IllegalArgumentException>(subject) { signer.run(valid.copy(input = csr(subject))) }
        }
        val noOrganization = signingRequest(caCertificate(), keys.private.encoded)
        val missingIssuerOrganization = noOrganization.copy(input = valid.input, options = noOrganization.options + mapOf(
            CertificateDecoderTool.REQUIRE_COMMON_NAME to "true",
            CertificateDecoderTool.MATCH_ORGANIZATION to "true"
        ))
        assertFailsWith<IllegalArgumentException> { signer.run(missingIssuerOrganization) }
        val invalidToggle = base.copy(options = base.options + (CertificateDecoderTool.MATCH_ORGANIZATION to "yes"))
        assertEquals(CertificateDecoderTool.MATCH_ORGANIZATION, signer.validate(invalidToggle).single().optionKey)
        signer.run(base.copy(input = csr("O=Other")))
    }

    @Test
    fun `subject checks are opt-in and visible only when signing`() {
        SwingUtilities.invokeAndWait {
            val descriptor = tool.descriptor
            val state = OptionFormState(descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR))
            val form = OptionFormBuilder.build(state, descriptor.id)
            for (key in listOf(CertificateDecoderTool.REQUIRE_COMMON_NAME, CertificateDecoderTool.MATCH_ORGANIZATION)) {
                val checkbox = form.componentFor(key) as JCheckBox
                assertTrue(state.isVisible(key))
                assertFalse(checkbox.isSelected)
                checkbox.doClick()
                assertEquals("true", state.requestValues[key])
            }
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE))
            assertFalse(state.isVisible(CertificateDecoderTool.REQUIRE_COMMON_NAME))
            assertFalse(state.isVisible(CertificateDecoderTool.MATCH_ORGANIZATION))
        }
    }

    @Test
    fun `hashed certificate ZIP preserves collision entries and removes duplicates`() {
        val first = caCertificate(subject = "CN=Hash Example,O=Test")
        val second = caCertificate(subject = "CN=Hash Example,O=Test", serial = BigInteger.TWO)
        val input = pem("CERTIFICATE", first) + pem("CERTIFICATE", second) + pem("CERTIFICATE", first)
        val request = request(input, CertificateDecoderTool.CERTIFICATE).copy(options = mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE,
            CertificateDecoderTool.OUTPUT to CertificateDecoderTool.HASH_DIRECTORY_ZIP
        ))
        val result = tool.run(request)
        assertEquals(OutputKind.BINARY, result.outputKind)
        assertEquals("zip", result.fileExtension)
        assertTrue(result.warnings.any { it.contains("not symbolic links") })
        val certificates = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(result.output)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                certificates[entry.name] = zip.readBytes()
            }
        }
        val names = certificates.keys.toList()
        assertEquals(2, names.size)
        assertTrue(names[0].matches(Regex("[0-9a-f]{8}\\.0")))
        assertEquals(names[0].dropLast(1) + "1", names[1])
        val factory = CertificateFactory.getInstance("X.509")
        assertEquals(listOf(BigInteger.ONE, BigInteger.TWO), certificates.values.map {
            (factory.generateCertificate(ByteArrayInputStream(it)) as java.security.cert.X509Certificate).serialNumber
        })
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request.copy(cancellation = cancelled)) }
        val one = factory.generateCertificate(ByteArrayInputStream(first)) as java.security.cert.X509Certificate
        assertFailsWith<IllegalArgumentException> { HashDirectoryExporter.export(List(65) { one }, CancellationToken.NEVER) }
    }

    @Test
    fun `hashed certificate ZIP rejects unsupported subject encodings`() {
        val name = X500Name(arrayOf(RDN(BCStyle.CN, DERT61String("unrepresentable"))))
        assertFailsWith<IllegalArgumentException> { HashDirectoryExporter.subjectHash(name) }
    }

    @Test
    fun `hashed CRL ZIP includes issuer-hashed CRL and optional certificates`() {
        val source = request(crl(1), CertificateDecoderTool.CRL)
        val options = source.options + (CertificateDecoderTool.CRL_OUTPUT to CertificateDecoderTool.HASH_DIRECTORY_ZIP)
        for (includeCertificate in listOf(false, true)) {
            val request = source.copy(options = options + (CertificateDecoderTool.CRL_CERTIFICATES to
                if (includeCertificate) pem("CERTIFICATE", caCertificate()).decodeToString() else ""))
            val result = tool.run(request)
            assertEquals(OutputKind.BINARY, result.outputKind)
            assertTrue(result.warnings.any { it.contains("revocation status") })
            val files = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(result.output)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    files[entry.name] = zip.readBytes()
                }
            }
            val crlName = files.keys.single { it.endsWith(".r0") }
            val parsed = CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(files.getValue(crlName))) as X509CRL
            assertTrue(parsed.encoded.contentEquals(source.input))
            if (includeCertificate) assertTrue(files.containsKey(crlName.removeSuffix("r0") + "0"))
            assertEquals(if (includeCertificate) 2 else 1, files.size)
        }
        val bad = source.copy(options = options + (CertificateDecoderTool.CRL_CERTIFICATES to "not a certificate"))
        assertTrue(tool.validate(bad).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(bad) }
    }

    @Test
    fun `subject hashes match OpenSSL for case whitespace multivalued names and unicode`() {
        assertEquals("82a093de", HashDirectoryExporter.subjectHash(X500Name("CN=Example  NAME,O=Example")))
        assertEquals("82a093de", HashDirectoryExporter.subjectHash(X500Name("CN=EXAMPLE NAME,O=example")))
        assertEquals("3ac401bf", HashDirectoryExporter.subjectHash(X500Name("CN=Multi+OU=Division,O=Example")))
        assertEquals("2f2e7c0c", HashDirectoryExporter.subjectHash(X500Name("CN=Caf\u00e9,O=Example")))
    }

    @Test
    fun `inspects PKCS3 DH parameters and checks safe primes only on request`() {
        val generator = ParameterExportTool()
        val empty = request(ByteArray(0), CertificateDecoderTool.DH_PARAMETERS)
        val exported = empty.copy(options = mapOf(ParameterExportTool.FORMAT to ParameterExportTool.DER))
        val der = generator.run(exported).output
        val input = request(der, CertificateDecoderTool.DH_PARAMETERS)
        val result = tool.run(input)
        assertEquals("ffdhe2048", result.details["group"])
        assertEquals("2048", result.details["bits"])
        assertFalse(result.details.containsKey("safePrimeCheck"))
        assertTrue(result.warnings.any { it.contains("not checked") })
        val pem = generator.run(exported.copy(options = emptyMap())).output
        assertEquals(result.details, tool.run(input.copy(input = pem)).details)
        val checked = input.copy(options = input.options + (CertificateDecoderTool.DH_SAFE_PRIME_CHECK to "true"))
        assertEquals("pass", tool.run(checked).details["safePrimeCheck"])
        val badPrime = DHStandardGroups.rfc7919_ffdhe2048.p.add(BigInteger.ONE)
        val invalid = checked.copy(input = DHParameter(badPrime, BigInteger.TWO, 0).encoded)
        assertEquals("fail", tool.run(invalid).details["safePrimeCheck"])
        val withLength = DHParameter(DHStandardGroups.rfc7919_ffdhe2048.p, BigInteger.TWO, 256).encoded
        assertContains(tool.run(input.copy(input = withLength)).output.toString(Charsets.UTF_8), "Private-value length (bits): 256")
    }

    @Test
    fun `DH inspection rejects malformed data unsupported check sizes and cancellation`() {
        val input = request(ByteArray(0), CertificateDecoderTool.DH_PARAMETERS)
        val der = DHParameter(BigInteger.valueOf(23), BigInteger.TWO, 0).encoded
        val negative = DERSequence(arrayOf(ASN1Integer(BigInteger.valueOf(-23)), ASN1Integer(BigInteger.TWO))).encoded
        val nested = DERSequence(arrayOf(DERSequence(ASN1Integer(BigInteger.ONE)), ASN1Integer(BigInteger.TWO))).encoded
        for (bytes in listOf(ByteArray(0), der + byteArrayOf(0), negative, nested, ByteArray(16385),
            pem("DSA PARAMETERS", der), pem("DH PARAMETERS", der) + pem("DH PARAMETERS", der))) {
            val bad = input.copy(input = bytes)
            assertTrue(tool.validate(bad).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        }
        val checked = input.copy(input = der, options = input.options + (CertificateDecoderTool.DH_SAFE_PRIME_CHECK to "true"))
        assertTrue(tool.validate(checked).isNotEmpty())
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(checked.copy(cancellation = token)) }
    }

    @Test
    fun `DH safe-prime checking is explicit and disables automatic execution`() {
        SwingUtilities.invokeAndWait {
            val descriptor = tool.descriptor
            val state = OptionFormState(descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.DH_PARAMETERS))
            val form = OptionFormBuilder.build(state, descriptor.id)
            val check = form.componentFor(CertificateDecoderTool.DH_SAFE_PRIME_CHECK) as JCheckBox
            assertTrue(state.isVisible(CertificateDecoderTool.DH_SAFE_PRIME_CHECK))
            assertFalse(check.isSelected)
            check.doClick()
            assertFalse(descriptor.autoRunWhen!!.evaluate(state.requestValues))
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE))
            assertFalse(state.isVisible(CertificateDecoderTool.DH_SAFE_PRIME_CHECK))
        }
    }

    @Test
    fun `inspects named EC parameters and identifies unknown curves`() {
        val generator = ParameterExportTool()
        val source = request(ByteArray(0), CertificateDecoderTool.EC_PARAMETERS)
        val options = mapOf(ParameterExportTool.KIND to ParameterExportTool.EC, ParameterExportTool.CURVE to "P-256")
        val pem = generator.run(source.copy(options = options)).output
        val der = generator.run(source.copy(options = options + (ParameterExportTool.FORMAT to ParameterExportTool.DER))).output
        val result = tool.run(source.copy(input = pem))
        assertEquals(result.details, tool.run(source.copy(input = der)).details)
        assertEquals("1.2.840.10045.3.1.7", result.details["oid"])
        assertEquals("256", result.details["bits"])
        assertEquals("true", result.details["recognized"])
        assertContains(result.output.toString(Charsets.UTF_8), "Curve coefficient a (hex):")
        assertTrue(result.warnings.any { it.contains("does not assess security") })
        val unknown = ASN1ObjectIdentifier("1.2.3.4567").encoded
        val unknownResult = tool.run(source.copy(input = unknown))
        assertEquals("false", unknownResult.details["recognized"])
        assertEquals("1.2.3.4567", unknownResult.details["oid"])
    }

    @Test
    fun `EC parameter inspection rejects explicit trailing malformed and wrong-label input`() {
        val source = request(ByteArray(0), CertificateDecoderTool.EC_PARAMETERS)
        val oid = ASN1ObjectIdentifier("1.2.840.10045.3.1.7").encoded
        val explicit = ECNamedCurveTable.getByName("prime256v1").encoded
        val oversizedOid = ASN1ObjectIdentifier("2.25." + "9".repeat(700)).encoded
        for (bytes in listOf(ByteArray(0), oid + byteArrayOf(0), oversizedOid, ByteArray(16385),
            pem("DH PARAMETERS", oid), pem("EC PARAMETERS", explicit), pem("EC PARAMETERS", oid) + pem("EC PARAMETERS", oid))) {
            val bad = source.copy(input = bytes)
            assertTrue(tool.validate(bad).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        }
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(source.copy(input = oid, cancellation = token)) }
    }

    @Test
    fun `EC parameter inspection is selectable without DH check controls`() {
        SwingUtilities.invokeAndWait {
            val state = OptionFormState(tool.descriptor.options, emptyMap())
            val form = OptionFormBuilder.build(state, tool.descriptor.id)
            val type = form.componentFor(CertificateDecoderTool.DOCUMENT_TYPE) as JComboBox<*>
            type.selectedItem = CertificateDecoderTool.EC_PARAMETERS
            assertEquals(CertificateDecoderTool.EC_PARAMETERS, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
            assertFalse(state.isVisible(CertificateDecoderTool.DH_SAFE_PRIME_CHECK))
        }
    }

    @Test
    fun `inspects DSA parameters and validates domains only when requested`() {
        val pair = KeyPairGenerator.getInstance("DSA").apply { initialize(1024) }.generateKeyPair()
        val params = (pair.public as DSAPublicKey).params
        val der = DSAParameter(params.p, params.q, params.g).encoded
        val source = request(der, CertificateDecoderTool.DSA_PARAMETERS)
        val result = tool.run(source)
        assertEquals("1024", result.details["bits"])
        assertEquals("160", result.details["subgroupBits"])
        assertEquals(null, result.verdict)
        assertEquals(result.details, tool.run(source.copy(input = pem("DSA PARAMETERS", der))).details)
        val checked = source.copy(options = source.options + (CertificateDecoderTool.DSA_DOMAIN_CHECK to "true"))
        assertEquals(true, tool.run(checked).verdict?.valid)
        val invalid = DSAParameter(params.p, params.q, BigInteger.ONE).encoded
        val failure = tool.run(checked.copy(input = invalid))
        assertEquals(false, failure.verdict?.valid)
        assertEquals("fail", failure.details["domainCheck"])
        assertContains(failure.output.toString(Charsets.UTF_8), "Invalid or unsupported DSA parameters")
    }

    @Test
    fun `DSA parameter inspection rejects malformed data unsupported check sizes and cancellation`() {
        val input = request(ByteArray(0), CertificateDecoderTool.DSA_PARAMETERS)
        val small = DSAParameter(BigInteger.valueOf(23), BigInteger.valueOf(11), BigInteger.TWO).encoded
        val negative = DERSequence(arrayOf(ASN1Integer(BigInteger.valueOf(-23)), ASN1Integer(BigInteger.valueOf(11)),
            ASN1Integer(BigInteger.TWO))).encoded
        for (bytes in listOf(ByteArray(0), small + byteArrayOf(0), negative, ByteArray(16385),
            pem("DH PARAMETERS", small), pem("DSA PARAMETERS", small) + pem("DSA PARAMETERS", small))) {
            val bad = input.copy(input = bytes)
            assertTrue(tool.validate(bad).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        }

        @Test
        fun `exports DSA parameters as DH PEM and DER with warnings`() {
            val pair = KeyPairGenerator.getInstance("DSA").apply { initialize(1024) }.generateKeyPair()
            val params = (pair.public as DSAPublicKey).params
            val source = request(DSAParameter(params.p, params.q, params.g).encoded, CertificateDecoderTool.DSA_PARAMETERS)
            for ((mode, kind) in listOf(CertificateDecoderTool.DSA_DH_PEM to OutputKind.TEXT, CertificateDecoderTool.DSA_DH_DER to OutputKind.BINARY)) {
                val result = tool.run(source.copy(options = source.options + (CertificateDecoderTool.DSA_OUTPUT to mode)))
                assertEquals(kind, result.outputKind)
                assertTrue(result.warnings.any { it.contains("subgroup order") && it.contains("fresh DH key") })
                val bytes = if (kind == OutputKind.TEXT) {
                    val block = PemReader(StringReader(result.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
                    assertEquals("DH PARAMETERS", block.type)
                    block.content
                } else result.output
                val dh = DHParameter.getInstance(bytes)
                assertEquals(params.p, dh.p)
                assertEquals(params.g, dh.g)
                assertEquals(null, dh.l)
            }

            @Test
            fun `inspects X9 42 DH parameters and optional validation fields`() {
                val sequence = DERSequence(arrayOf(
                    ASN1Integer(23), ASN1Integer(2), ASN1Integer(11), ASN1Integer(2),
                    DERSequence(arrayOf(DERBitString(byteArrayOf(0xa0.toByte()), 4), ASN1Integer(7)))
                )).encoded
                val source = request(sequence, CertificateDecoderTool.DHX_PARAMETERS)
                val result = tool.run(source)
                assertEquals("5", result.details["bits"])
                assertEquals("4", result.details["subgroupBits"])
                assertEquals("4", result.details["validationSeedBits"])
                assertContains(result.output.toString(Charsets.UTF_8), "Cofactor j (hex): 2")
                assertContains(result.output.toString(Charsets.UTF_8), "Validation seed (hex): a0")
                assertContains(result.output.toString(Charsets.UTF_8), "Generation counter: 7")
                assertEquals(result.details, tool.run(source.copy(input = pem("X9.42 DH PARAMETERS", sequence))).details)
                val noOptional = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11))).encoded
                assertEquals("4", tool.run(source.copy(input = noOptional)).details["subgroupBits"])
                val jOnly = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11), ASN1Integer(2))).encoded
                assertContains(tool.run(source.copy(input = jOnly)).output.toString(Charsets.UTF_8), "Cofactor j (hex): 2")
                val validationOnly = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11),
                    DERSequence(arrayOf(DERBitString(byteArrayOf(1)), ASN1Integer(0))))).encoded
                assertEquals("8", tool.run(source.copy(input = validationOnly)).details["validationSeedBits"])
                assertTrue(tool.validate(request(noOptional, CertificateDecoderTool.DH_PARAMETERS)).isNotEmpty())
                val negative = DERSequence(arrayOf(ASN1Integer(-23), ASN1Integer(2), ASN1Integer(11))).encoded
                val nested = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11),
                    DERSequence(arrayOf(DERSequence(ASN1Integer(1)), ASN1Integer(2))))).encoded
                val invalidCounter = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11),
                    DERSequence(arrayOf(DERBitString(byteArrayOf(1)), ASN1Integer(-1))))).encoded
                val invalidJ = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11), ASN1Integer(-1))).encoded
                val emptySeed = DERSequence(arrayOf(ASN1Integer(23), ASN1Integer(2), ASN1Integer(11),
                    DERSequence(arrayOf(DERBitString(byteArrayOf()), ASN1Integer(0))))).encoded
                for (bytes in listOf(negative, nested, invalidCounter, invalidJ, emptySeed, noOptional + byteArrayOf(0), ByteArray(16385),
                    pem("X9X42 DH PARAMETERS", noOptional), pem("DH PARAMETERS", noOptional))) {
                    val bad = source.copy(input = bytes)
                    assertTrue(tool.validate(bad).isNotEmpty())
                    assertFailsWith<IllegalArgumentException> { tool.run(bad) }
                }
                val token = object : CancellationToken { override val cancelled = true }
                assertFailsWith<CancellationException> { tool.run(source.copy(cancellation = token)) }
            }

            @Test
            fun `X9 42 inspection has a separate document type`() {
                SwingUtilities.invokeAndWait {
                    val state = OptionFormState(tool.descriptor.options, emptyMap())
                    val form = OptionFormBuilder.build(state, tool.descriptor.id)
                    val type = form.componentFor(CertificateDecoderTool.DOCUMENT_TYPE) as JComboBox<*>
                    type.selectedItem = CertificateDecoderTool.DHX_PARAMETERS
                    assertEquals(CertificateDecoderTool.DHX_PARAMETERS, state.requestValues[CertificateDecoderTool.DOCUMENT_TYPE])
                    assertFalse(state.isVisible(CertificateDecoderTool.DH_SAFE_PRIME_CHECK))
                    assertFalse(state.isVisible(CertificateDecoderTool.DSA_DOMAIN_CHECK))
                    val check = form.componentFor(CertificateDecoderTool.DHX_DOMAIN_CHECK) as JCheckBox
                    assertTrue(state.isVisible(CertificateDecoderTool.DHX_DOMAIN_CHECK))
                    assertFalse(check.isSelected)
                    check.doClick()
                    assertFalse(tool.descriptor.autoRunWhen!!.evaluate(state.requestValues))
                    form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE))
                    assertFalse(state.isVisible(CertificateDecoderTool.DHX_DOMAIN_CHECK))
                }
            }

            @Test
            fun `checks X9 42 domain and optional cofactor only when requested`() {
                val pair = KeyPairGenerator.getInstance("DSA").apply { initialize(1024) }.generateKeyPair()
                val params = (pair.public as DSAPublicKey).params
                val cofactor = params.p.subtract(BigInteger.ONE).divide(params.q)
                val source = request(DomainParameters(params.p, params.g, params.q, cofactor, null).encoded,
                    CertificateDecoderTool.DHX_PARAMETERS)
                assertEquals(null, tool.run(source).verdict)
                val checked = source.copy(options = source.options + (CertificateDecoderTool.DHX_DOMAIN_CHECK to "true"))
                val result = tool.run(checked)
                assertEquals(true, result.verdict?.valid)
                assertEquals("pass", result.details["domainCheck"])
                assertTrue(result.warnings.any { it.contains("not verified") })
                val invalidJ = DomainParameters(params.p, params.g, params.q, cofactor.add(BigInteger.ONE), null).encoded
                assertEquals(false, tool.run(checked.copy(input = invalidJ)).verdict?.valid)
                val invalidG = DomainParameters(params.p, BigInteger.ONE, params.q, cofactor, null).encoded
                assertEquals(false, tool.run(checked.copy(input = invalidG)).verdict?.valid)
                val small = DomainParameters(BigInteger.valueOf(23), BigInteger.TWO, BigInteger.valueOf(11), null, null).encoded
                assertTrue(tool.validate(checked.copy(input = small)).isNotEmpty())
                val invalidToggle = source.copy(options = source.options + (CertificateDecoderTool.DHX_DOMAIN_CHECK to "yes"))
                assertTrue(tool.validate(invalidToggle).isNotEmpty())
            }
            for ((mode, kind) in listOf(CertificateDecoderTool.DSA_DHX_PEM to OutputKind.TEXT, CertificateDecoderTool.DSA_DHX_DER to OutputKind.BINARY)) {
                val result = tool.run(source.copy(options = source.options + (CertificateDecoderTool.DSA_OUTPUT to mode)))
                assertEquals(kind, result.outputKind)
                assertTrue(result.warnings.any { it.contains("include subgroup order") && it.contains("fresh DH key") })
                val bytes = if (kind == OutputKind.TEXT) {
                    val block = PemReader(StringReader(result.output.toString(Charsets.US_ASCII))).use { it.readPemObject() }
                    assertEquals("X9.42 DH PARAMETERS", block.type)
                    block.content
                } else result.output
                val dh = DomainParameters.getInstance(bytes)
                assertEquals(params.p, dh.p)
                assertEquals(params.g, dh.g)
                assertEquals(params.q, dh.q)
            }
            val badMode = source.copy(options = source.options + (CertificateDecoderTool.DSA_OUTPUT to "bad"))
            assertEquals(CertificateDecoderTool.DSA_OUTPUT, tool.validate(badMode).single().optionKey)
            assertFailsWith<IllegalArgumentException> { tool.run(badMode) }
            val outputOptions = source.options + mapOf(CertificateDecoderTool.DSA_OUTPUT to CertificateDecoderTool.DSA_DH_DER,
                CertificateDecoderTool.DSA_DOMAIN_CHECK to "true")
            val invalidQ = DSAParameter(params.p, params.q.add(BigInteger.TWO), params.g).encoded
            assertFailsWith<IllegalArgumentException> { tool.run(source.copy(input = invalidQ, options = outputOptions)) }
            val invalidG = DSAParameter(params.p, params.q, BigInteger.ONE).encoded
            assertTrue(tool.validate(source.copy(input = invalidG, options = outputOptions)).isNotEmpty())
        }
        val checked = input.copy(input = small, options = input.options + (CertificateDecoderTool.DSA_DOMAIN_CHECK to "true"))
        assertTrue(tool.validate(checked).isNotEmpty())
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(checked.copy(cancellation = token)) }
    }

    @Test
    fun `DSA domain checking is opt-in and disables automatic execution`() {
        SwingUtilities.invokeAndWait {
            val descriptor = tool.descriptor
            val state = OptionFormState(descriptor.options, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.DSA_PARAMETERS))
            val form = OptionFormBuilder.build(state, descriptor.id)
            val check = form.componentFor(CertificateDecoderTool.DSA_DOMAIN_CHECK) as JCheckBox
            val output = form.componentFor(CertificateDecoderTool.DSA_OUTPUT) as JComboBox<*>
            assertTrue(state.isVisible(CertificateDecoderTool.DSA_DOMAIN_CHECK))
            assertTrue(state.isVisible(CertificateDecoderTool.DSA_OUTPUT))
            assertEquals(CertificateDecoderTool.REPORT, state.requestValues[CertificateDecoderTool.DSA_OUTPUT])
            output.selectedItem = CertificateDecoderTool.DSA_DH_PEM
            assertEquals(CertificateDecoderTool.DSA_DH_PEM, state.requestValues[CertificateDecoderTool.DSA_OUTPUT])
            assertFalse(check.isSelected)
            check.doClick()
            assertFalse(descriptor.autoRunWhen!!.evaluate(state.requestValues))
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CERTIFICATE))
            assertFalse(state.isVisible(CertificateDecoderTool.DSA_DOMAIN_CHECK))
            assertFalse(state.isVisible(CertificateDecoderTool.DSA_OUTPUT))
        }
    }

    @Test
    fun `hashed certificate ZIP is available in certificate output options`() {
        SwingUtilities.invokeAndWait {
            val state = OptionFormState(tool.descriptor.options, emptyMap())
            val form = OptionFormBuilder.build(state, tool.descriptor.id)
            val choice = form.componentFor(CertificateDecoderTool.OUTPUT) as JComboBox<*>
            choice.selectedItem = CertificateDecoderTool.HASH_DIRECTORY_ZIP
            assertEquals(CertificateDecoderTool.HASH_DIRECTORY_ZIP, state.requestValues[CertificateDecoderTool.OUTPUT])
            form.setValues(mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.CSR))
            assertFalse(state.isVisible(CertificateDecoderTool.OUTPUT))
        }
    }

    @Test
    fun `signs with encrypted PKCS8 keys and rejects incorrect passwords`() {
        val now = Instant.parse("2024-06-01T00:00:00Z")
        val signer = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))
        val encryptor = JceOpenSSLPKCS8EncryptorBuilder(PKCS8Generator.AES_256_CBC)
            .setProvider(BouncyCastleProvider()).setPassword("key password".toCharArray()).build()
        val writer = java.io.StringWriter()
        JcaPEMWriter(writer).use { it.writeObject(JcaPKCS8Generator(keys.private, encryptor)) }
        val base = signingRequest(caCertificate(), keys.private.encoded)
        val encrypted = base.copy(options = base.options + mapOf(
            CertificateDecoderTool.CA_PRIVATE_KEY to writer.toString(),
            CertificateDecoderTool.CA_KEY_PASSWORD to "key password"
        ))
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(signer.run(encrypted).output)) as java.security.cert.X509Certificate
        certificate.verify(keys.public)
        val wrong = encrypted.copy(options = encrypted.options + (CertificateDecoderTool.CA_KEY_PASSWORD to "wrong"))
        assertContains(assertFailsWith<IllegalArgumentException> { signer.run(wrong) }.message.orEmpty(), "correct password")
    }

    @Test
    fun `rejects wrong labels trailing objects malformed input and oversized input`() {
        val csr = csr()
        val bad = listOf(
            pem("X509 CRL", csr),
            pem("CERTIFICATE REQUEST", csr) + pem("CERTIFICATE REQUEST", csr),
            csr + byteArrayOf(0),
            "-----BEGIN CERTIFICATE REQUEST-----\n!!!!\n-----END CERTIFICATE REQUEST-----".toByteArray(),
            ByteArray(4 * 1024 * 1024 + 1)
        )
        for (input in bad) {
            val request = request(input, CertificateDecoderTool.CSR)
            assertTrue(tool.validate(request).isNotEmpty())
            assertFailsWith<IllegalArgumentException> { tool.run(request) }
        }
        assertTrue(tool.validate(request(csr, "not-a-mode")).isNotEmpty())
    }

    @Test
    fun `honors cancellation`() {
        val token = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(csr(), CertificateDecoderTool.CSR, token)) }
    }

    private fun request(input: ByteArray, type: String, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(input, null, mapOf(CertificateDecoderTool.DOCUMENT_TYPE to type), Charsets.UTF_8,
            cancellation, ProgressSink.IGNORED)

    private fun csr(subject: String = "CN=request.example"): ByteArray {
        val extensions = ExtensionsGenerator()
        extensions.addExtension(Extension.subjectAlternativeName, false,
            GeneralNames(GeneralName(GeneralName.dNSName, "request.example")))
        return JcaPKCS10CertificationRequestBuilder(X500Principal(subject), keys.public)
            .addAttribute(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest, extensions.generate())
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
    }

    private fun caCertificate(isCa: Boolean = true, canSign: Boolean = true, canSignOcsp: Boolean = false, canSignCrl: Boolean = false,
        subject: String = "CN=Example CA", serial: BigInteger = BigInteger.ONE): ByteArray {
        val start = Date.from(Instant.parse("2024-01-01T00:00:00Z"))
        val end = Date.from(Instant.parse("2030-01-01T00:00:00Z"))
        val name = X500Name(subject)
        return JcaX509v3CertificateBuilder(name, serial, start, end, name, keys.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(isCa))
            .addExtension(Extension.keyUsage, true, KeyUsage(
                (if (canSign) KeyUsage.keyCertSign else 0) or (if (canSignOcsp || !canSign) KeyUsage.digitalSignature else 0) or
                    (if (canSignCrl) KeyUsage.cRLSign else 0)))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
    }

    private fun signingRequest(ca: ByteArray, privateKey: ByteArray): UtilityRequest =
        request(csr(), CertificateDecoderTool.SIGN_CSR).copy(options = mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.SIGN_CSR,
            CertificateDecoderTool.CA_CERTIFICATE to pem("CERTIFICATE", ca).decodeToString(),
            CertificateDecoderTool.CA_PRIVATE_KEY to pem("PRIVATE KEY", privateKey).decodeToString(),
            CertificateDecoderTool.CONFIRM_SIGN to "true",
            CertificateDecoderTool.SIGN_VALIDITY_DAYS to "30"
        ))

    private fun crl(count: Int): ByteArray {
        val builder = X509v2CRLBuilder(X500Name("CN=Example CA"), date)
        builder.setNextUpdate(Date.from(Instant.parse("2025-01-01T00:00:00Z")))
        repeat(count) { index ->
            builder.addCRLEntry(BigInteger.valueOf((index + 1).toLong()), date, CRLReason.keyCompromise)
        }
        return builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
    }

    private fun pem(label: String, der: ByteArray): ByteArray =
        ("-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(der) +
            "\n-----END $label-----\n").toByteArray()

    companion object {
        private val date = Date.from(Instant.parse("2024-01-01T00:00:00Z"))
        private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
}
