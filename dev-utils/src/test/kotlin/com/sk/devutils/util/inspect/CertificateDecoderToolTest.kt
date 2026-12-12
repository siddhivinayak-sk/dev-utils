package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.ui.error.RemediationCatalog
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.FilesystemMutationState
import com.sk.devutils.persist.StoreTestDatabase
import com.sk.devutils.util.spi.isSatisfiedBy
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityRequest
import java.math.BigInteger
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.cert.CertificateFactory
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.DistributionPoint
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.asn1.x509.PolicyQualifierInfo
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.CMSAbsentContent
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.util.io.pem.PemReader
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.StringReader
import java.io.StringWriter

class CertificateDecoderToolTest {
    private val now: Instant = Instant.parse("2024-06-01T12:00:00Z")
    private val tool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC))

    private fun request(
        input: ByteArray,
        cancellation: CancellationToken = CancellationToken.NEVER
    ) = UtilityRequest(
        input = input,
        secondaryInput = null,
        options = emptyMap(),
        charset = Charsets.UTF_8,
        cancellation = cancellation,
        progress = ProgressSink.IGNORED
    )

    private fun request(text: String) = request(text.toByteArray(Charsets.UTF_8))

    private fun detail(details: Map<String, String>, number: Int, field: String): String =
        details.getValue(CertificateDecoderTool.certificateDetailKey(number, field))

    @Test
    fun descriptorDefaultsToCertificateInspection() {
        val descriptor = tool.descriptor
        assertEquals("certificate-decoder", descriptor.id)
        assertEquals(UtilityCategory.INSPECTION, descriptor.category)
        assertEquals(InputKind.TEXT_OR_FILE, descriptor.inputKind)
        val documentType = descriptor.options.first() as com.sk.devutils.util.spi.UtilityOption.Choice
        assertEquals(CertificateDecoderTool.CERTIFICATE, documentType.default)
        assertTrue(descriptor.displayName.isNotBlank() && !descriptor.displayName.startsWith("utility."))
        val rehashOptions = mapOf(CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH)
        assertTrue(descriptor.inputOptionalWhen?.isSatisfiedBy(rehashOptions) == true)
        assertTrue(descriptor.sideEffectAwareWhen?.isSatisfiedBy(rehashOptions) == true)
        assertTrue(descriptor.pipelineForbiddenWhen?.isSatisfiedBy(rehashOptions) == true)
    }

    @Test
    fun rehashAddsOpenSslNamesWithoutOverwritingAndSupportsIndependentRecovery(@TempDir directory: Path) {
        val source = directory.resolve("leaf.pem")
        val sourcePem = pem(rsaLeaf)
        Files.writeString(source, sourcePem)
        val database = StoreTestDatabase.newLocation()
        val options = mapOf(
            CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH,
            CertificateDecoderTool.REHASH_DIRECTORY to directory.toAbsolutePath().toString(),
            CertificateDecoderTool.REHASH_MODE to HashDirectoryRehasher.COPY,
            CertificateDecoderTool.REHASH_CONFIRM to "true"
        )
        val firstResult = StoreTestDatabase.open(database).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val request = request("").copy(options = options)
            assertTrue(rehashTool.validate(request).isEmpty())
            rehashTool.run(request)
        }
        val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(rsaLeaf.subjectX500Principal.encoded))
        val target = directory.resolve("$hash.0")
        assertTrue(Files.isRegularFile(target))
        assertEquals(sourcePem, Files.readString(target))
        assertEquals("SUCCEEDED", firstResult.details["state"])
        val operationId = firstResult.details.getValue("operationId")

        StoreTestDatabase.open(database).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val second = rehashTool.run(request("").copy(options = options))
            assertEquals("0", second.details["createdCount"])
            assertEquals("1", second.details["existingCount"])
            val recovered = rehashTool.run(request("").copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH_RECOVER,
                CertificateDecoderTool.REHASH_OPERATION_ID to operationId
            )))
            assertTrue(recovered.output.toString(Charsets.UTF_8).contains(operationId))
            assertEquals(FilesystemMutationState.SUCCEEDED, ledger.find(java.util.UUID.fromString(operationId))?.state)
        }
    }

    @Test
    fun rehashRequiresExplicitConfirmationAndRejectsSymlinkSources(@TempDir directory: Path) {
        Files.writeString(directory.resolve("leaf.pem"), pem(rsaLeaf))
        val database = StoreTestDatabase.newLocation()
        StoreTestDatabase.open(database).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH,
                CertificateDecoderTool.REHASH_DIRECTORY to directory.toAbsolutePath().toString(),
                CertificateDecoderTool.REHASH_MODE to HashDirectoryRehasher.COPY
            )
            assertTrue(rehashTool.validate(request("").copy(options = options)).isNotEmpty())
            assertTrue(Files.list(directory).use { it.count() } == 1L)
            val link = directory.resolve("linked.pem")
            try {
                Files.createSymbolicLink(link, directory.resolve("leaf.pem").fileName)
            } catch (_: IOException) {
                assumeTrue(false, "Symbolic links are unavailable")
            } catch (_: UnsupportedOperationException) {
                assumeTrue(false, "Symbolic links are unavailable")
            }
            val confirmed = options + (CertificateDecoderTool.REHASH_CONFIRM to "true")
            assertTrue(rehashTool.validate(request("").copy(options = confirmed)).isEmpty())
            assertFailsWith<IllegalArgumentException> { rehashTool.run(request("").copy(options = confirmed)) }
            assertEquals(2L, Files.list(directory).use { it.count() })
        }
    }

    @Test
    fun rehashCreatesOpenSslCrlIssuerHashNames(@TempDir directory: Path) {
        val crl = X509v2CRLBuilder(
            X500Name.getInstance(rsaRoot.subjectX500Principal.encoded),
            Date.from(now)
        ).apply {
            setNextUpdate(Date.from(now.plusSeconds(86_400)))
        }.build(JcaContentSignerBuilder("SHA256withRSA").build(rootKeys.private)).encoded
        val writer = StringWriter()
        PemWriter(writer).use { it.writeObject(PemObject("X509 CRL", crl)) }
        val crlPem = writer.toString()
        Files.writeString(directory.resolve("root.crl"), crlPem)

        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val request = request("").copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH,
                CertificateDecoderTool.REHASH_DIRECTORY to directory.toAbsolutePath().toString(),
                CertificateDecoderTool.REHASH_MODE to HashDirectoryRehasher.COPY,
                CertificateDecoderTool.REHASH_CONFIRM to "true"
            ))
            val result = rehashTool.run(request)
            val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(rsaRoot.issuerX500Principal.encoded))
            assertEquals(crlPem, Files.readString(directory.resolve("$hash.r0")))
            assertEquals("SUCCEEDED", result.details["state"])
        }
    }

    @Test
    fun rehashDeduplicatesDerAndNumbersNameCollisions(@TempDir directory: Path) {
        val sameSubject = certificate(
            "CN=leaf.example.test",
            "CN=Example Root",
            rsaKeys,
            rootKeys,
            "SHA256withRSA",
            start,
            end,
            false,
            BigInteger.valueOf(987_654)
        )
        Files.writeString(directory.resolve("a.pem"), pem(rsaLeaf))
        Files.writeString(directory.resolve("b.pem"), pem(rsaLeaf).replace("\n", "\r\n"))
        Files.writeString(directory.resolve("c.pem"), pem(sameSubject))
        val database = StoreTestDatabase.newLocation()

        StoreTestDatabase.open(database).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val request = request("").copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH,
                CertificateDecoderTool.REHASH_DIRECTORY to directory.toAbsolutePath().toString(),
                CertificateDecoderTool.REHASH_MODE to HashDirectoryRehasher.COPY,
                CertificateDecoderTool.REHASH_CONFIRM to "true"
            ))
            val result = rehashTool.run(request)
            val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(rsaLeaf.subjectX500Principal.encoded))
            assertEquals(2, result.details["createdCount"]?.toInt())
            assertTrue(Files.readString(directory.resolve("$hash.0")).contains("BEGIN CERTIFICATE"))
            assertTrue(Files.readString(directory.resolve("$hash.1")).contains("BEGIN CERTIFICATE"))
            assertEquals(5L, Files.list(directory).use { it.count() })
        }
    }

    @Test
    fun rehashCreatesRelativeSymlinksWhenThePlatformAllowsIt(@TempDir directory: Path) {
        val source = Files.writeString(directory.resolve("leaf.pem"), pem(rsaLeaf))
        val probe = directory.resolve("probe-link")
        try {
            Files.createSymbolicLink(probe, source.fileName)
            Files.delete(probe)
        } catch (_: IOException) {
            assumeTrue(false, "Symbolic links are unavailable")
        } catch (_: UnsupportedOperationException) {
            assumeTrue(false, "Symbolic links are unavailable")
        }
        StoreTestDatabase.open(StoreTestDatabase.newLocation()).use { connection ->
            val ledger = FilesystemMutationLedger(connection)
            val rehashTool = CertificateDecoderTool(Clock.fixed(now, ZoneOffset.UTC), { null }, { ledger })
            val request = request("").copy(options = mapOf(
                CertificateDecoderTool.DOCUMENT_TYPE to CertificateDecoderTool.HASH_REHASH,
                CertificateDecoderTool.REHASH_DIRECTORY to directory.toAbsolutePath().toString(),
                CertificateDecoderTool.REHASH_MODE to HashDirectoryRehasher.SYMLINK,
                CertificateDecoderTool.REHASH_CONFIRM to "true"
            ))
            val result = rehashTool.run(request)
            val hash = HashDirectoryExporter.subjectHash(X500Name.getInstance(rsaLeaf.subjectX500Principal.encoded))
            val target = directory.resolve("$hash.0")
            assertTrue(Files.isSymbolicLink(target))
            assertFalse(Files.readSymbolicLink(target).isAbsolute)
            assertEquals(pem(rsaLeaf), Files.readString(target))
            assertEquals("SUCCEEDED", result.details["state"])
        }
    }

    @Test
    fun rsaPemWithLeadingTextAndCrlfShowsFieldsExtensionsAndFingerprints() {
        val pem = "Leaf certificate exported for testing\r\n" + pem(rsaLeaf).replace("\n", "\r\n")
        assertTrue(tool.validate(request(pem)).isEmpty())
        val result = tool.run(request(pem))
        val details = result.details
        assertEquals("1", details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        assertEquals(CertificateDecoderTool.FORMAT_PEM, details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("CN=leaf.example.test", detail(details, 1, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals("CN=Example Root", detail(details, 1, CertificateDecoderTool.FIELD_ISSUER))
        assertEquals("1A2B3C", detail(details, 1, CertificateDecoderTool.FIELD_SERIAL_NUMBER))
        assertEquals("2024-01-01T00:00:00Z", detail(details, 1, CertificateDecoderTool.FIELD_NOT_BEFORE))
        assertEquals("2025-01-01T00:00:00Z", detail(details, 1, CertificateDecoderTool.FIELD_NOT_AFTER))
        assertEquals("RSA", detail(details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("2048 bits", detail(details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
        assertEquals("SHA256withRSA", detail(details, 1, CertificateDecoderTool.FIELD_SIGNATURE_ALGORITHM))
        assertEquals(fingerprint("SHA-1", rsaLeaf), detail(details, 1, CertificateDecoderTool.FIELD_SHA1_FINGERPRINT))
        assertEquals(fingerprint("SHA-256", rsaLeaf), detail(details, 1, CertificateDecoderTool.FIELD_SHA256_FINGERPRINT))
        assertEquals(CertificateDecoderTool.STATUS_VALID, detail(details, 1, CertificateDecoderTool.FIELD_STATUS))
        val oids = detail(details, 1, CertificateDecoderTool.FIELD_EXTENSIONS).split(", ")
        listOf("2.5.29.17", "2.5.29.15", "2.5.29.37", "2.5.29.19", "2.5.29.14", "2.5.29.35", "2.5.29.31", "1.3.6.1.5.5.7.1.1", "2.5.29.32")
            .forEach { assertContains(oids, it) }
        val output = result.output.toString(Charsets.UTF_8)
        listOf(
            "Subject Alternative Name (2.5.29.17)",
            "DNS:leaf.example.test",
            "IP:192.0.2.10",
            "Key Usage (2.5.29.15), critical",
            "digitalSignature",
            "serverAuth",
            "CA:false",
            "URI:http://crl.example.test/root.crl",
            "OCSP - URI:http://ocsp.example.test",
            "2.23.140.1.2.1 (CA/B Forum Domain Validated); CPS: https://example.test/cps",
            "SHA256withRSA (OID 1.2.840.113549.1.1.11)",
            "1.2.3.4.5 (1.2.3.4.5)"
        ).forEach { assertContains(output, it) }
        assertTrue(result.warnings.isEmpty())
        val preview = result.preview as PreviewModel.GroupedLists
        assertEquals(1, preview.groups.size)
        assertTrue(preview.groups.values.single().any { it.startsWith("Subject Alternative Name") })
    }

    @Test
    fun ecDerBinaryReportsCurveAndSize() {
        val result = tool.run(request(ecRoot.encoded))
        assertEquals(CertificateDecoderTool.FORMAT_DER, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("EC", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("P-256, 256 bits", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
        assertEquals("SHA256withECDSA", detail(result.details, 1, CertificateDecoderTool.FIELD_SIGNATURE_ALGORITHM))
        assertEquals("true", detail(result.details, 1, CertificateDecoderTool.FIELD_SELF_SIGNED))
    }

    @Test
    fun exportsCertificatesAsPemBundleOrSingleDer() {
        val chain = request(pem(rsaLeaf) + "\n" + pem(rsaRoot))
        val pemResult = tool.run(chain.copy(options = mapOf("output" to "pem")))
        assertEquals(OutputKind.TEXT, pemResult.outputKind)
        assertEquals("pem", pemResult.fileExtension)
        val decoded = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(pemResult.output)).toList()
        assertEquals(listOf(rsaLeaf, rsaRoot), decoded)
        assertTrue(pemResult.warnings.any { it.contains("private keys") })
        assertEquals("2", pemResult.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])

        val der = tool.run(request(pem(rsaLeaf)).copy(options = mapOf("output" to "der")))
        assertEquals(OutputKind.BINARY, der.outputKind)
        assertEquals("application/pkix-cert", der.mediaType)
        assertTrue(rsaLeaf.encoded.contentEquals(der.output))
        val roundTrip = tool.run(request(der.output).copy(options = mapOf("output" to "pem")))
        assertEquals(rsaLeaf, CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(roundTrip.output)))
    }

    @Test
    fun exportsCertificateOnlyPkcs7InPemAndDer() {
        val chain = request(pem(rsaLeaf) + "\n" + pem(rsaRoot))
        for (format in listOf("pkcs7-pem", "pkcs7-der")) {
            val result = tool.run(chain.copy(options = mapOf("output" to format)))
            val der = if (format == "pkcs7-pem") {
                assertEquals(OutputKind.TEXT, result.outputKind)
                val block = PemReader(StringReader(result.output.toString(Charsets.UTF_8))).use { it.readPemObject() }
                assertEquals("PKCS7", block.type)
                block.content
            } else {
                assertEquals(OutputKind.BINARY, result.outputKind)
                assertEquals("p7b", result.fileExtension)
                result.output
            }
            val pkcs7 = CMSSignedData(der)
            assertEquals(2, pkcs7.certificates.getMatches(null).size)
            assertTrue(pkcs7.signerInfos.signers.isEmpty())
            assertTrue(pkcs7.crLs.getMatches(null).isEmpty())
            assertNull(pkcs7.signedContent)
            val certificates = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(der)).toSet()
            assertEquals(setOf(rsaLeaf, rsaRoot), certificates)
            val inspected = tool.run(request(der))
            assertEquals("2", inspected.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
            assertTrue(inspected.warnings.any { it.contains("first certificate") })
            assertTrue(result.warnings.any { it.contains("order is not preserved") })
        }
    }

    @Test
    fun pkcs7ExportRejectsMoreThan64Certificates() {
        val input = request((1..65).joinToString("\n") { pem(rsaRoot) })
            .copy(options = mapOf("output" to "pkcs7-der"))
        assertTrue(tool.validate(input).any { it.reason.contains("64 certificates") })
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
    }

    @Test
    fun inspectsPemDerAndIndefiniteBerPkcs7AndExportsCertificates() {
        val source = request(pem(rsaLeaf) + "\n" + pem(rsaRoot))
        val der = tool.run(source.copy(options = mapOf("output" to "pkcs7-der"))).output
        val lengthBytes = der[1].toInt() and 0x7f
        val ber = byteArrayOf(0x30, 0x80.toByte()) + der.copyOfRange(2 + lengthBytes, der.size) + byteArrayOf(0, 0)
        val armored = "-----BEGIN PKCS7-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(ber) +
            "\n-----END PKCS7-----\n"
        for (input in listOf(request(der), request(ber), request(armored))) {
            val result = tool.run(input.copy(options = mapOf("output" to "pem")))
            assertEquals("2", result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
            assertTrue(result.warnings.any { it.contains("first certificate") })
            assertTrue(result.warnings.any { it.contains("CRLs") })
            val certificates = CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(result.output)).toSet()
            assertEquals(setOf(rsaLeaf, rsaRoot), certificates)
        }
    }

    @Test
    fun rejectsMixedMislabeledAndMalformedPkcs7Input() {
        val der = tool.run(request(pem(rsaRoot)).copy(options = mapOf("output" to "pkcs7-der"))).output
        fun armor(label: String, data: ByteArray) =
            "-----BEGIN $label-----\n${Base64.getEncoder().encodeToString(data)}\n-----END $label-----\n"
        val pkcs7 = armor("PKCS7", der)
        for (input in listOf(pkcs7 + pem(rsaLeaf), pem(rsaLeaf) + pkcs7, pkcs7 + pkcs7)) {
            assertContains(tool.validate(request(input)).single().reason, "cannot be combined")
        }
        assertContains(tool.validate(request(armor("PKCS7", rsaRoot.encoded))).single().reason, "must contain")
        assertContains(tool.validate(request(armor("CERTIFICATE", der))).single().reason, "cannot contain")
        assertContains(tool.validate(request(der + byteArrayOf(0))).single().reason, "malformed")
        val missingContent = ContentInfo(CMSObjectIdentifiers.signedData, null).encoded
        assertContains(tool.validate(request(armor("PKCS7", missingContent))).single().reason, "malformed")
    }

    @Test
    fun pkcs7InputEnforcesLimitsAndCancellation() {
        val generator = CMSSignedDataGenerator().apply { addCertificates(JcaCertStore(List(65) { rsaRoot })) }
        val der = generator.generate(CMSAbsentContent()).encoded
        assertContains(tool.validate(request(der)).single().reason, "64 certificates")
        val oversized = der + ByteArray(4 * 1024 * 1024)
        assertContains(tool.validate(request(oversized)).single().reason, "4 MiB")
        val oversizedPem = "-----BEGIN PKCS7-----\n" + "A".repeat(8 * 1024 * 1024) + "\n-----END PKCS7-----"
        assertContains(tool.validate(request(oversizedPem)).single().reason, "8 MiB")
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(der, cancelled)) }
    }

    @Test
    fun certificateExportRejectsDerChainsAndInvalidOutputModes() {
        val chain = request(pem(rsaLeaf) + "\n" + pem(rsaRoot)).copy(options = mapOf("output" to "der"))
        assertTrue(tool.validate(chain).any { it.reason.contains("exactly one") })
        assertFailsWith<IllegalArgumentException> { tool.run(chain) }
        val invalid = request(pem(rsaLeaf)).copy(options = mapOf("output" to "invalid"))
        assertTrue(tool.validate(invalid).any { it.optionKey == "output" })
        assertFailsWith<IllegalArgumentException> { tool.run(invalid) }
    }

    @Test
    fun certificateExportPreservesTrustVerdictAndReportsSkippedBlocks() {
        val input = pem(rsaRoot) + "\n-----BEGIN PRIVATE KEY-----\nAA==\n-----END PRIVATE KEY-----\n"
        val result = tool.run(request(input).copy(options = mapOf(
            "output" to "pem", "verifyTrust" to "true", "trustAnchors" to pem(rsaRoot)
        )))
        assertEquals(true, result.verdict?.valid)
        assertEquals("true", result.details["trust.valid"])
        assertTrue(result.warnings.any { it.contains("PRIVATE KEY") })
        assertTrue(result.warnings.any { it.contains("private keys") })
        assertTrue(!result.output.toString(Charsets.UTF_8).contains("PRIVATE KEY"))
        assertFailsWith<CancellationException> {
            tool.run(request(input.toByteArray(Charsets.UTF_8), object : CancellationToken {
                override val cancelled = true
            }).copy(options = mapOf("output" to "pem")))
        }
    }

    @Test
    fun expirationWindowIncludesBoundaryExpiredAndNotYetValidCertificates() {
        val cutoff = now.plus(Duration.ofDays(30))
        fun cert(subject: String, from: Instant, until: Instant) =
            certificate(subject, subject, rsaKeys, rsaKeys, "SHA256withRSA", from, until, true)
        val boundary = cert("CN=Boundary", start, cutoff)
        val later = cert("CN=Later", start, cutoff.plusSeconds(1))
        val expired = cert("CN=Expired", start, now.minusSeconds(1))
        val future = cert("CN=Future", now.plusSeconds(1), cutoff.minusSeconds(1))
        val input = request(listOf(boundary, later, expired, future).joinToString("") { pem(it) })
        val result = tool.run(input.copy(options = mapOf("checkExpiry" to "true", "expiryDays" to "30")))
        assertEquals(cutoff.toString(), result.details["expiry.cutoff"])
        assertEquals("3", result.details["expiry.matches"])
        assertEquals(listOf("true", "false", "true", "true"), (1..4).map {
            detail(result.details, it, CertificateDecoderTool.FIELD_EXPIRY_MATCH)
        })
        assertContains(result.output.toString(Charsets.UTF_8), "Expiration-window check")
        assertTrue(result.warnings.any { it.contains("3 certificate(s)") })
        assertNull(result.verdict)
        assertNull(tool.run(input).details["expiry.cutoff"])
    }

    @Test
    fun expirationWindowValidatesOptionsAndKeepsTrustVerdict() {
        val input = request(pem(rsaRoot))
        val checked = input.copy(options = mapOf(
            "checkExpiry" to "true", "expiryDays" to "0", "verifyTrust" to "true",
            "trustAnchors" to pem(rsaRoot), "output" to "der"
        ))
        val result = tool.run(checked)
        assertEquals("0", result.details["expiry.matches"])
        assertEquals(now.toString(), result.details["expiry.cutoff"])
        assertEquals(true, result.verdict?.valid)
        assertEquals(OutputKind.BINARY, result.outputKind)
        listOf("-1", "36501", "oops").forEach { value ->
            val bad = checked.copy(options = checked.options + ("expiryDays" to value))
            assertEquals("expiryDays", tool.validate(bad).single().optionKey)
            assertFailsWith<IllegalArgumentException> { tool.run(bad) }
        }
        val invalidToggle = input.copy(options = mapOf("checkExpiry" to "maybe"))
        assertEquals("checkExpiry", tool.validate(invalidToggle).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(invalidToggle) }
        assertTrue(tool.validate(input.copy(options = mapOf("expiryDays" to "invalid"))).isEmpty())
    }

    @Test
    fun remoteTlsInspectsPresentedChainOnlyAfterRunning() {
        val password = "test-password".toCharArray()
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, password)
            setKeyEntry("server", rsaKeys.private, password, arrayOf(rsaLeaf, rsaRoot))
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(store, password)
        }
        val context = SSLContext.getInstance("TLS").apply { init(keyManagers.keyManagers, null, null) }
        val server = context.serverSocketFactory.createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val executor = Executors.newSingleThreadExecutor()
        try {
            val remote = request("127.0.0.1:${server.localPort}").copy(options = mapOf(
                "documentType" to "server", "verifyTrust" to "true", "trustAnchors" to pem(rsaRoot)
            ))
            assertTrue(tool.validate(remote).isEmpty())
            server.soTimeout = 200
            assertFailsWith<SocketTimeoutException> { server.accept() }
            server.soTimeout = 5000
            val peer = executor.submit {
                (server.accept() as SSLSocket).use { it.startHandshake() }
            }
            val result = tool.run(remote)
            peer.get(10, TimeUnit.SECONDS)
            assertEquals("CN=leaf.example.test", detail(result.details, 1, CertificateDecoderTool.FIELD_SUBJECT))
            assertEquals("2", result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
            assertEquals("127.0.0.1", result.details["remote.host"])
            assertEquals(true, result.verdict?.valid)
            assertTrue(result.warnings.any { it.contains("without authenticating") && it.contains("hostname") })
        } finally {
            server.close()
            executor.shutdownNow()
            password.fill('\u0000')
        }
    }

    @Test
    fun remoteTlsEndpointValidationIsOfflineAndStrict() {
        val valid = request("[::1]:443").copy(options = mapOf("documentType" to "server"))
        assertTrue(tool.validate(valid).isEmpty())
        listOf("localhost", "https://example.test:443", "::1:443", "[bad]:443", "127.0.0.999:443",
            "localhost:0", "localhost:65536", "localhost:abc", "localhost:443/path").forEach { input ->
            val invalid = request(input).copy(options = valid.options)
            assertTrue(tool.validate(invalid).isNotEmpty(), input)
            assertFailsWith<IllegalArgumentException>(input) { tool.run(invalid) }
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> {
            tool.run(request("127.0.0.1:443".toByteArray(), cancelled).copy(options = valid.options))
        }
    }

    @Test
    fun ed25519CertificateReportsEdwardsKey() {
        val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val certificate = certificate("CN=Edwards", "CN=Edwards", keys, keys, "Ed25519", start, end, true)
        val result = tool.run(request(pem(certificate)))
        assertEquals("Ed25519", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_ALGORITHM))
        assertEquals("256 bits", detail(result.details, 1, CertificateDecoderTool.FIELD_PUBLIC_KEY_SIZE))
    }

    @Test
    fun chainIsDecodedInOrderWithIssuerLinkage() {
        val result = tool.run(request(pem(rsaLeaf) + "\n" + pem(rsaRoot)))
        assertEquals("2", result.details[CertificateDecoderTool.DETAIL_CERTIFICATE_COUNT])
        assertEquals("CN=leaf.example.test", detail(result.details, 1, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals("CN=Example Root", detail(result.details, 2, CertificateDecoderTool.FIELD_SUBJECT))
        assertEquals(CertificateDecoderTool.LINK_SIGNED, result.details[CertificateDecoderTool.chainDetailKey(1)])
        val output = result.output.toString(Charsets.UTF_8)
        assertContains(output, "Certificate 1 is signed by certificate 2.")
        assertContains(output, "Certificate 2 is self-signed.")
        assertTrue(output.indexOf("Certificate 1 of 2") < output.indexOf("Certificate 2 of 2"))
        assertEquals(3, (result.preview as PreviewModel.GroupedLists).groups.size)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun offlineTrustValidationChecksExplicitAnchorsAndValidity() {
        val verifyRequest = request(pem(rsaLeaf)).copy(options = mapOf(
            "verifyTrust" to "true", "trustAnchors" to pem(rsaRoot)
        ))
        assertTrue(tool.validate(verifyRequest).isEmpty())
        val trusted = tool.run(verifyRequest)
        assertEquals(true, trusted.verdict?.valid)
        assertEquals("true", trusted.details["trust.valid"])
        assertContains(trusted.output.toString(Charsets.UTF_8), "CN=Example Root")
        assertTrue(trusted.warnings.any { it.contains("Revocation") && it.contains("hostname") })

        val wrongKeyRoot = certificate("CN=Example Root", "CN=Example Root", rsaKeys, rsaKeys,
            "SHA256withRSA", start, end, true)
        val wrong = tool.run(verifyRequest.copy(options = verifyRequest.options + ("trustAnchors" to pem(wrongKeyRoot))))
        assertEquals(false, wrong.verdict?.valid)
        val untrusted = tool.run(verifyRequest.copy(options = verifyRequest.options + ("trustAnchors" to pem(ecRoot))))
        assertEquals(false, untrusted.verdict?.valid)

        val expiredTool = CertificateDecoderTool(Clock.fixed(end.plusSeconds(1), ZoneOffset.UTC))
        assertEquals(false, expiredTool.run(verifyRequest).verdict?.valid)
        val direct = request(pem(rsaRoot)).copy(options = verifyRequest.options)
        val directResult = tool.run(direct)
        assertEquals(true, directResult.verdict?.valid)
        assertContains(directResult.output.toString(Charsets.UTF_8), "itself was explicitly trusted")
        assertEquals(false, expiredTool.run(direct).verdict?.valid)
    }

    @Test
    fun trustDirectoryReadsExplicitAnchorsOnlyOnRun(@TempDir directory: Path) {
        Files.writeString(directory.resolve("root.pem"), pem(rsaRoot))
        Files.writeString(directory.resolve("0123abcd.0"), pem(rsaRoot))
        Files.writeString(directory.resolve("ignored.txt"), "not a certificate")
        val options = mapOf("verifyTrust" to "true", "trustSource" to "directory", "trustDirectory" to directory.toString())
        val input = request(pem(rsaLeaf)).copy(options = options)
        assertTrue(tool.validate(input).isEmpty())
        val result = tool.run(input)
        assertEquals(true, result.verdict?.valid)
        assertTrue(result.warnings.any { it.contains("network filesystem") && it.contains("trusted") })
        assertEquals(false, tool.descriptor.autoRunWhen!!.evaluate(options))
        assertEquals(true, tool.descriptor.autoRunWhen.evaluate(mapOf("verifyTrust" to "true", "trustSource" to "bundle")))

        val missing = input.copy(options = options + ("trustDirectory" to directory.resolve("missing").toString()))
        assertTrue(tool.validate(missing).isEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(missing) }
        val relative = input.copy(options = options + ("trustDirectory" to "relative"))
        assertEquals("trustDirectory", tool.validate(relative).single().optionKey)
        val unknown = input.copy(options = options + ("trustSource" to "unknown"))
        assertEquals("trustSource", tool.validate(unknown).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(unknown) }
        assertNull(tool.run(missing.copy(options = missing.options + ("verifyTrust" to "false"))).verdict)
    }

    @Test
    fun trustDirectoryRejectsMalformedMultiCertificateAndOversizedFiles(@TempDir directory: Path) {
        val file = directory.resolve("root.crt")
        val options = mapOf("verifyTrust" to "true", "trustSource" to "directory", "trustDirectory" to directory.toString())
        val input = request(pem(rsaLeaf)).copy(options = options)
        Files.writeString(file, pem(rsaRoot) + pem(rsaRoot))
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
        Files.writeString(file, "not a certificate")
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
        Files.write(file, ByteArray(2 * 1024 * 1024 + 1) { 'x'.code.toByte() })
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
        Files.delete(file)
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { CertificateTrustVerifier.directoryAnchors(directory.toString(), cancelled) }
    }

    @Test
    fun trustDirectoryRejectsExcessRecognizedFiles(@TempDir directory: Path) {
        repeat(65) { Files.writeString(directory.resolve("$it.pem"), pem(rsaRoot)) }
        val input = request(pem(rsaLeaf)).copy(options = mapOf(
            "verifyTrust" to "true", "trustSource" to "directory", "trustDirectory" to directory.toString()
        ))
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
    }

    @Test
    fun trustDirectoryAllowsInternalLinksButRejectsExternalLinks(@TempDir temp: Path) {
        val directory = Files.createDirectory(temp.resolve("trust"))
        val root = Files.writeString(directory.resolve("root.pem"), pem(rsaRoot))
        val external = Files.writeString(temp.resolve("outside.pem"), pem(rsaRoot))
        val supported = try {
            Files.createSymbolicLink(directory.resolve("0123abcd.0"), root.fileName)
            true
        } catch (_: IOException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        }
        assumeTrue(supported, "Symbolic links are unavailable")
        val options = mapOf("verifyTrust" to "true", "trustSource" to "directory", "trustDirectory" to directory.toString())
        val input = request(pem(rsaLeaf)).copy(options = options)
        assertEquals(true, tool.run(input).verdict?.valid)
        Files.createSymbolicLink(directory.resolve("1234abcd.0"), external)
        assertFailsWith<IllegalArgumentException> { tool.run(input) }
    }

    @Test
    fun offlineTrustValidationFindsSuppliedIntermediateAndRejectsBadBundles() {
        val intermediateKeys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val intermediate = certificate("CN=Intermediate", "CN=Example Root", intermediateKeys, rootKeys,
            "SHA256withRSA", start, end, true)
        val leaf = certificate("CN=leaf", "CN=Intermediate", rsaKeys, intermediateKeys,
            "SHA256withRSA", start, end, false)
        val options = mapOf("verifyTrust" to "true", "trustAnchors" to pem(rsaRoot))
        val verifyRequest = request(pem(leaf) + pem(intermediate)).copy(options = options)
        val result = tool.run(verifyRequest)
        assertEquals(true, result.verdict?.valid)
        assertEquals("2", result.details["trust.pathLength"])
        assertEquals(false, tool.run(request(pem(leaf)).copy(options = options)).verdict?.valid)
        val badBundle = pem(rsaRoot) + "\n-----BEGIN PRIVATE KEY-----\nAA==\n-----END PRIVATE KEY-----\n"
        assertEquals("trustAnchors", tool.validate(verifyRequest.copy(options = options + ("trustAnchors" to badBundle))).single().optionKey)
        assertFailsWith<IllegalArgumentException> { tool.run(verifyRequest.copy(options = options + ("trustAnchors" to badBundle))) }
        assertTrue(tool.validate(verifyRequest.copy(options = options + ("trustAnchors" to (pem(rsaRoot) + "garbage")))).isNotEmpty())
        assertFailsWith<IllegalArgumentException> {
            CertificateTrustVerifier.verify(List(65) { rsaRoot }, listOf(rsaRoot), now, CancellationToken.NEVER)
        }
    }

    @Test
    fun offlineTrustValidationReportsSearchExhaustionRatherThanAnInvalidVerdict() {
        val candidates = (1..10).map { serial ->
            certificate("CN=Loop", "CN=Loop", rsaKeys, rsaKeys, "SHA256withRSA",
                start, end, true, BigInteger.valueOf(serial.toLong()))
        }
        val failure = assertFailsWith<IllegalArgumentException> {
            CertificateTrustVerifier.verify(candidates, listOf(rsaRoot), now, CancellationToken.NEVER)
        }
        assertContains(failure.message.orEmpty(), "unknown")
    }

    @Test
    fun expiredAndNotYetValidCertificatesAreMarkedAndWarned() {
        val keys = rsaKeys
        val expired = certificate("CN=Expired", "CN=Expired", keys, keys, "SHA256withRSA", now.minus(Duration.ofDays(400)), now.minus(Duration.ofDays(10)), false)
        val future = certificate("CN=Future", "CN=Future", rootKeys, rootKeys, "SHA256withRSA", now.plus(Duration.ofDays(5)), now.plus(Duration.ofDays(400)), false)
        val result = tool.run(request(pem(expired) + pem(future)))
        assertEquals(CertificateDecoderTool.STATUS_EXPIRED, detail(result.details, 1, CertificateDecoderTool.FIELD_STATUS))
        assertEquals(CertificateDecoderTool.STATUS_NOT_YET_VALID, detail(result.details, 2, CertificateDecoderTool.FIELD_STATUS))
        assertEquals("0", result.details[CertificateDecoderTool.DETAIL_VALID_COUNT])
        assertEquals(CertificateDecoderTool.LINK_UNRELATED, result.details[CertificateDecoderTool.chainDetailKey(1)])
        assertTrue(result.warnings.any { it.contains("CN=Expired") && it.contains("not currently valid") })
        assertTrue(result.warnings.any { it.contains("CN=Future") && it.contains("not currently valid") })
        assertTrue(result.warnings.any { it.contains("is not issued by certificate 2") })
        assertContains(result.output.toString(Charsets.UTF_8), "Not currently valid: expired on")
    }

    @Test
    fun base64DerWithoutArmorIsDecoded() {
        val encoded = Base64.getMimeEncoder().encodeToString(rsaRoot.encoded)
        val result = tool.run(request(encoded))
        assertEquals(CertificateDecoderTool.FORMAT_BASE64, result.details[CertificateDecoderTool.DETAIL_INPUT_FORMAT])
        assertEquals("CN=Example Root", detail(result.details, 1, CertificateDecoderTool.FIELD_SUBJECT))
    }

    @Test
    fun undecodableTextReportsPositionAndSuggestsPemOrDer() {
        val input = request("hello, world")
        val finding = tool.validate(input).single()
        assertEquals(TextPosition(1, 6), finding.position)
        val notice = RemediationCatalog.noticeFor(CertificateDecoderTool.ID, finding)
        assertContains(notice.remediation, "PEM")
        assertContains(notice.remediation, "DER")
        val failure = assertFailsWith<CertificateDecoderParseException> { tool.run(input) }
        assertEquals(finding.reason, failure.reason)
        val runNotice = RemediationCatalog.noticeFor(CertificateDecoderTool.ID, failure, null)
        assertContains(runNotice.remediation, "DER")
    }

    @Test
    fun malformedPemArmorIsLocated() {
        val unterminated = "header\n-----BEGIN CERTIFICATE-----\nMIIB\n"
        assertEquals(TextPosition(2, 1), tool.validate(request(unterminated)).single().position)
        val badCharacter = "-----BEGIN CERTIFICATE-----\nMII*\n-----END CERTIFICATE-----\n"
        val finding = tool.validate(request(badCharacter)).single()
        assertEquals(TextPosition(2, 4), finding.position)
        assertContains(finding.reason, "U+002A")
        val keyOnly = "-----BEGIN PRIVATE KEY-----\nMIIB\n-----END PRIVATE KEY-----\n"
        assertContains(tool.validate(request(keyOnly)).single().reason, "PRIVATE KEY")
    }

    @Test
    fun corruptCertificateInChainIsIdentified() {
        val corrupt = "-----BEGIN CERTIFICATE-----\nMIIBAAAAAAAA\n-----END CERTIFICATE-----\n"
        val text = pem(rsaRoot) + corrupt
        val finding = tool.validate(request(text)).single()
        assertContains(finding.reason, "Certificate 2")
        assertEquals(TextPosition(pem(rsaRoot).count { it == '\n' } + 1, 1), finding.position)
    }

    @Test
    fun corruptBinaryDerHasNoPosition() {
        val bytes = byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x00) + ByteArray(16)
        val finding = tool.validate(request(bytes)).single()
        assertNull(finding.position)
        assertFailsWith<CertificateDecoderParseException> { tool.run(request(bytes)) }
        assertNull(tool.validate(request(ByteArray(0))).single().position)
    }

    @Test
    fun cancelledRequestStops() {
        val cancelled = object : CancellationToken {
            override val cancelled: Boolean = true
        }
        assertFailsWith<CancellationException> { tool.run(request(rsaRoot.encoded, cancelled)) }
    }

    private fun pem(certificate: X509Certificate): String =
        "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) +
            "\n-----END CERTIFICATE-----\n"

    private fun fingerprint(algorithm: String, certificate: X509Certificate): String =
        MessageDigest.getInstance(algorithm).digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

    private companion object {
        val start: Instant = Instant.parse("2024-01-01T00:00:00Z")
        val end: Instant = Instant.parse("2025-01-01T00:00:00Z")
        val rsaKeys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rootKeys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val ecKeys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val rsaRoot: X509Certificate =
            certificate("CN=Example Root", "CN=Example Root", rootKeys, rootKeys, "SHA256withRSA", start, end, true)
        val rsaLeaf: X509Certificate = certificate(
            "CN=leaf.example.test",
            "CN=Example Root",
            rsaKeys,
            rootKeys,
            "SHA256withRSA",
            start,
            end,
            false,
            BigInteger("1A2B3C", 16)
        )
        val ecRoot: X509Certificate = certificate("CN=EC Root", "CN=EC Root", ecKeys, ecKeys, "SHA256withECDSA", start, end, true)

        fun certificate(
            subject: String,
            issuer: String,
            subjectKeys: KeyPair,
            issuerKeys: KeyPair,
            signatureAlgorithm: String,
            notBefore: Instant,
            notAfter: Instant,
            authority: Boolean,
            serial: BigInteger = BigInteger.valueOf(notBefore.epochSecond)
        ): X509Certificate {
            val utils = JcaX509ExtensionUtils()
            val builder = JcaX509v3CertificateBuilder(
                X500Name(issuer),
                serial,
                Date.from(notBefore),
                Date.from(notAfter),
                X500Name(subject),
                subjectKeys.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(authority))
            builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(subjectKeys.public))
            if (!authority) {
                val names = GeneralNames(
                    arrayOf(GeneralName(GeneralName.dNSName, "leaf.example.test"), GeneralName(GeneralName.iPAddress, "192.0.2.10"))
                )
                val crl = DistributionPoint(
                    DistributionPointName(GeneralNames(GeneralName(GeneralName.uniformResourceIdentifier, "http://crl.example.test/root.crl"))),
                    null,
                    null
                )
                val ocsp = AccessDescription(
                    AccessDescription.id_ad_ocsp,
                    GeneralName(GeneralName.uniformResourceIdentifier, "http://ocsp.example.test")
                )
                val policy = PolicyInformation(
                    ASN1ObjectIdentifier("2.23.140.1.2.1"),
                    DERSequence(PolicyQualifierInfo("https://example.test/cps"))
                )
                builder.addExtension(Extension.authorityKeyIdentifier, false, utils.createAuthorityKeyIdentifier(issuerKeys.public))
                builder.addExtension(Extension.subjectAlternativeName, false, names)
                builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
                builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
                builder.addExtension(Extension.cRLDistributionPoints, false, CRLDistPoint(arrayOf(crl)))
                builder.addExtension(Extension.authorityInfoAccess, false, AuthorityInformationAccess(ocsp))
                builder.addExtension(Extension.certificatePolicies, false, CertificatePolicies(policy))
                builder.addExtension(Extension.create(ASN1ObjectIdentifier("1.2.3.4.5"), false, DERIA5String("custom")))
            }
            val signer = JcaContentSignerBuilder(signatureAlgorithm).build(issuerKeys.private)
            return JcaX509CertificateConverter().getCertificate(builder.build(signer))
        }
    }
}
