package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.analysis.CertificateDetails
import com.sk.cryptoutils.crypto.analysis.CertificateReport
import com.sk.cryptoutils.crypto.analysis.CertificateSourceFormat
import com.sk.cryptoutils.crypto.analysis.CertificateViewer
import com.sk.cryptoutils.crypto.analysis.ValidityState
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.CaIssuanceRecord
import com.sk.devutils.persist.CaRevocationReason
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.persist.FilesystemMutationRecord
import com.sk.devutils.persist.FilesystemMutationState
import com.sk.devutils.util.spi.FileLoad
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.TextPosition
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.DSAPublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.EdECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.interfaces.XECPublicKey
import java.security.spec.NamedParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.CancellationException
import java.util.UUID
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.cms.CMSAbsentContent
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import tools.jackson.databind.json.JsonMapper

class CertificateDecoderTool internal constructor(
    private val clock: Clock,
    private val caLedger: () -> CaIssuanceLedger?,
    private val filesystemMutationLedger: () -> FilesystemMutationLedger?
) : Utility {
    internal constructor(clock: Clock, caLedger: () -> CaIssuanceLedger?) : this(clock, caLedger, { null })
    constructor(clock: Clock = Clock.systemUTC()) : this(clock, { null }, { null })

    private val viewer = CertificateViewer(clock)
    private val requestSigner = CertificateRequestSigner(clock)

    private class Entry(
        val number: Int,
        val details: CertificateDetails,
        val keyAlgorithm: String,
        val keySize: String,
        val extensions: List<CertificateDecoderExtension>
    )

    private class Link(val from: Int, val to: Int, val state: String, val issuer: String, val nextSubject: String)

    private sealed interface Decoded {
        class Success(val input: CertificateDecoderInput.Blocks, val report: CertificateReport) : Decoded
        class Failure(val reason: String, val offset: Int, val position: TextPosition?, val cause: Throwable?) : Decoded
    }

    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.INSPECTION,
        summary = text("summary"),
        inputKind = InputKind.TEXT_OR_FILE,
        options = listOf(
            UtilityOption.Choice(
                DOCUMENT_TYPE, text("option.documentType"), DOCUMENT_TYPES, CERTIFICATE,
                valueLabelPrefix = KEY_PREFIX + "documentType"
            ),
            UtilityOption.Toggle(
                DH_SAFE_PRIME_CHECK, text("option.dhSafePrimeCheck"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, DH_PARAMETERS)
            ),
            UtilityOption.Toggle(
                DSA_DOMAIN_CHECK, text("option.dsaDomainCheck"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, DSA_PARAMETERS)
            ),
            UtilityOption.Toggle(
                DHX_DOMAIN_CHECK, text("option.dhxDomainCheck"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, DHX_PARAMETERS)
            ),
            UtilityOption.Choice(
                DSA_OUTPUT, text("option.dsaOutput"), listOf(REPORT, DSA_DH_PEM, DSA_DH_DER, DSA_DHX_PEM, DSA_DHX_DER), REPORT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, DSA_PARAMETERS),
                valueLabelPrefix = KEY_PREFIX + "dsaOutput"
            ),
            UtilityOption.TextField(OCSP_ISSUER, text("option.ocspIssuer"), "", false, rows = 4, fileLoad = FileLoad.TEXT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, OCSP_QUERY)),
            UtilityOption.TextField(OCSP_URL, text("option.ocspUrl"), "", false,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, OCSP_QUERY)),
            UtilityOption.Toggle(OCSP_VERIFY_ISSUER, text("option.ocspVerifyIssuer"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, OCSP_QUERY)),
            UtilityOption.Toggle(OCSP_ALLOW_DELEGATED, text("option.ocspAllowDelegated"), false,
                OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, OCSP_QUERY), OptionCondition.IsTrue(OCSP_VERIFY_ISSUER))),
            UtilityOption.Toggle(OCSP_CONFIRM, text("option.ocspConfirm"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, OCSP_QUERY), oneShot = true),
            UtilityOption.TextField(
                CA_CERTIFICATE, text("option.caCertificate"), "", false, rows = 4, fileLoad = FileLoad.TEXT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED, CA_INDEX, CA_REVOKE, CA_CRL_CREATE)
            ),
            UtilityOption.TextField(
                CA_PRIVATE_KEY, text("option.caPrivateKey"), "", false, secret = true, rows = 4, fileLoad = FileLoad.KEY,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED, CA_CRL_CREATE)
            ),
            UtilityOption.TextField(
                CA_KEY_PASSWORD, text("option.caKeyPassword"), "", false, secret = true,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED, CA_CRL_CREATE)
            ),
            UtilityOption.IntRange(
                SIGN_VALIDITY_DAYS, text("option.signValidityDays"), 1, MAX_EXPIRY_DAYS, 365,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED)
            ),
            UtilityOption.Choice(
                SIGN_PROFILE, text("option.signProfile"), listOf(PROFILE_DEFAULT, PROFILE_TLS_SERVER, PROFILE_TLS_CLIENT), PROFILE_DEFAULT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED), valueLabelPrefix = KEY_PREFIX + "signProfile"
            ),
            UtilityOption.Toggle(
                COPY_SAN, text("option.copySan"), false, OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED)
            ),
            UtilityOption.Toggle(
                REQUIRE_COMMON_NAME, text("option.requireCommonName"), false, OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED)
            ),
            UtilityOption.Toggle(
                MATCH_ORGANIZATION, text("option.matchOrganization"), false, OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED)
            ),
            UtilityOption.Toggle(
                CONFIRM_SIGN, text("option.confirmSign"), false, OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR, SIGN_CSR_RECORDED), oneShot = true
            ),
            UtilityOption.TextField(
                CA_OPERATION_ID, text("option.caOperationId"), "", false,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR_RECORDED, CA_RECOVER, CA_REVOKE, CA_CRL_CREATE, CA_CRL_RECOVER)
            ),
            UtilityOption.IntRange(
                CA_CRL_DAYS, text("option.caCrlDays"), 1, 365, 7,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, CA_CRL_CREATE)
            ),
            UtilityOption.Toggle(
                CA_CONFIRM_RECORDING, text("option.caConfirmRecording"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR_RECORDED), oneShot = true
            ),
            UtilityOption.TextField(
                CA_AFTER_SERIAL, text("option.caAfterSerial"), "0", false,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, CA_INDEX)
            ),
            UtilityOption.Choice(
                CA_REVOCATION_REASON, text("option.caRevocationReason"), listOf(CA_REASON_SELECT) + CA_REVOCATION_REASONS.map { it.name },
                CA_REASON_SELECT, visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, CA_REVOKE),
                valueLabelPrefix = KEY_PREFIX + "caRevocationReason"
            ),
            UtilityOption.Toggle(
                CA_CONFIRM_REVOCATION, text("option.caConfirmRevocation"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, CA_REVOKE), oneShot = true
            ),
            UtilityOption.Choice(
                PKCS7_CRL_OUTPUT, text("option.pkcs7CrlOutput"), listOf(REPORT, EXPORT_PEM, EXPORT_DER), REPORT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, PKCS7_CRLS),
                valueLabelPrefix = KEY_PREFIX + "pkcs7CrlOutput"
            ),
            UtilityOption.Choice(
                CRL_OUTPUT, text("option.crlOutput"), listOf(REPORT, PKCS7_PEM, PKCS7_DER, HASH_DIRECTORY_ZIP), REPORT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, CRL),
                valueLabelPrefix = KEY_PREFIX + "crlOutput"
            ),
            UtilityOption.TextField(
                CRL_CERTIFICATES, text("option.crlCertificates"), "", false, rows = 4, fileLoad = FileLoad.TEXT,
                visibleWhen = OptionCondition.All(
                    OptionCondition.Equals(DOCUMENT_TYPE, CRL), OptionCondition.Equals(CRL_OUTPUT, PKCS7_PEM, PKCS7_DER, HASH_DIRECTORY_ZIP)
                )
            ),
            UtilityOption.Choice(
                OUTPUT, text("option.output"), OUTPUTS, REPORT,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER),
                valueLabelPrefix = KEY_PREFIX + "output"
            ),
            UtilityOption.Toggle(
                CHECK_EXPIRY, text("option.checkExpiry"), false, OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER)
            ),
            UtilityOption.IntRange(
                EXPIRY_DAYS, text("option.expiryDays"), 0, MAX_EXPIRY_DAYS, DEFAULT_EXPIRY_DAYS,
                OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER), OptionCondition.IsTrue(CHECK_EXPIRY))
            ),
            UtilityOption.Toggle(
                VERIFY_TRUST, text("option.verifyTrust"), false, OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER)
            ),
            UtilityOption.Choice(
                TRUST_SOURCE, text("option.trustSource"), listOf(TRUST_BUNDLE, TRUST_DIRECTORY), TRUST_BUNDLE,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER), OptionCondition.IsTrue(VERIFY_TRUST)),
                valueLabelPrefix = KEY_PREFIX + "trustSource"
            ),
            UtilityOption.TextField(
                TRUST_ANCHORS, text("option.trustAnchors"), "", false, rows = 4, fileLoad = FileLoad.TEXT,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER),
                    OptionCondition.IsTrue(VERIFY_TRUST), OptionCondition.Equals(TRUST_SOURCE, TRUST_BUNDLE))
            ),
            UtilityOption.TextField(
                TRUST_DIRECTORY_PATH, text("option.trustDirectory"), "", false,
                visibleWhen = OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, CERTIFICATE, SERVER),
                    OptionCondition.IsTrue(VERIFY_TRUST), OptionCondition.Equals(TRUST_SOURCE, TRUST_DIRECTORY))
            ),
            UtilityOption.TextField(
                REHASH_DIRECTORY, text("option.rehashDirectory"), "", false,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, HASH_REHASH)
            ),
            UtilityOption.Choice(
                REHASH_MODE, text("option.rehashMode"), listOf(HashDirectoryRehasher.SYMLINK, HashDirectoryRehasher.COPY),
                HashDirectoryRehasher.SYMLINK, visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, HASH_REHASH),
                valueLabelPrefix = KEY_PREFIX + "rehashMode"
            ),
            UtilityOption.Toggle(
                REHASH_CONFIRM, text("option.rehashConfirm"), false,
                OptionCondition.Equals(DOCUMENT_TYPE, HASH_REHASH), oneShot = true
            ),
            UtilityOption.TextField(
                REHASH_OPERATION_ID, text("option.rehashOperationId"), "", false,
                visibleWhen = OptionCondition.Equals(DOCUMENT_TYPE, HASH_REHASH_RECOVER)
            )
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        pipelineForbiddenWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR_RECORDED, CA_REVOKE, CA_CRL_CREATE, HASH_REHASH),
        sideEffectAwareWhen = OptionCondition.Equals(DOCUMENT_TYPE, SIGN_CSR_RECORDED, CA_REVOKE, CA_CRL_CREATE, HASH_REHASH),
        inputOptionalWhen = OptionCondition.Equals(DOCUMENT_TYPE, HASH_REHASH, HASH_REHASH_RECOVER),
        autoRunWhen = OptionCondition.All(
            OptionCondition.Not(OptionCondition.Equals(DOCUMENT_TYPE, SERVER, SIGN_CSR, SIGN_CSR_RECORDED, CA_RECOVER, CA_INDEX, CA_REVOKE, CA_CRL_CREATE, CA_CRL_RECOVER, OCSP_QUERY, HASH_REHASH, HASH_REHASH_RECOVER)),
            OptionCondition.Not(OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, DH_PARAMETERS), OptionCondition.IsTrue(DH_SAFE_PRIME_CHECK))),
            OptionCondition.Not(OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, DSA_PARAMETERS), OptionCondition.IsTrue(DSA_DOMAIN_CHECK))),
            OptionCondition.Not(OptionCondition.All(OptionCondition.Equals(DOCUMENT_TYPE, DHX_PARAMETERS), OptionCondition.IsTrue(DHX_DOMAIN_CHECK))),
            OptionCondition.Not(OptionCondition.All(OptionCondition.IsTrue(VERIFY_TRUST), OptionCondition.Equals(TRUST_SOURCE, TRUST_DIRECTORY)))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val type = request.options[DOCUMENT_TYPE] ?: CERTIFICATE
        if (type !in DOCUMENT_TYPES) {
            return listOf(UtilityFinding(DOCUMENT_TYPE, Messages.text("option.invalid.choice"), DOCUMENT_TYPES, null))
        }
        if (type == HASH_REHASH) return validateRehash(request)
        if (type == HASH_REHASH_RECOVER) return validateRehashRecovery(request)
        if (type == CSR) return PkiDocumentInspector.validate(request, type)
        if (type == DH_PARAMETERS) return DhParameterInspector.validate(request)
        if (type == DHX_PARAMETERS) return X942DhParameterInspector.validate(request)
        if (type == EC_PARAMETERS) return EcParameterInspector.validate(request)
        if (type == DSA_PARAMETERS) return DsaParameterInspector.validate(request)
        if (type == OCSP_RESPONSE) return OcspResponseInspector.validate(request)
        if (type == OCSP_QUERY) return OcspQuery.validate(request)
        if (type == SIGN_CSR) return requestSigner.validate(request)
        if (type in setOf(SIGN_CSR_RECORDED, CA_RECOVER, CA_INDEX, CA_REVOKE, CA_CRL_CREATE, CA_CRL_RECOVER)) return validateRecorded(request, type)
        if (type == CRL) {
            return if ((request.options[CRL_OUTPUT] ?: REPORT) == REPORT) PkiDocumentInspector.validate(request, type)
            else CrlExporter.validate(request)
        }
        if (type == PKCS7_CRLS) return Pkcs7CrlInspector.validate(request)
        val output = request.options[OUTPUT] ?: REPORT
        if (output !in OUTPUTS) {
            return listOf(UtilityFinding(OUTPUT, Messages.text("option.invalid.choice"), OUTPUTS, null))
        }
        val expiry = request.options[CHECK_EXPIRY] ?: "false"
        if (expiry != "true" && expiry != "false") {
            return listOf(UtilityFinding(CHECK_EXPIRY, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
        }
        if (expiry == "true" && expiryDays(request) == null) {
            return listOf(UtilityFinding(EXPIRY_DAYS, Messages.text("option.invalid.integer", "0", MAX_EXPIRY_DAYS.toString()), emptyList(), null))
        }
        val verify = request.options[VERIFY_TRUST] ?: "false"
        if (verify != "true" && verify != "false") {
            return listOf(UtilityFinding(VERIFY_TRUST, Messages.text("option.invalid.toggle"), listOf("true", "false"), null))
        }
        if (verify == "true") {
            val source = request.options[TRUST_SOURCE] ?: TRUST_BUNDLE
            if (source !in listOf(TRUST_BUNDLE, TRUST_DIRECTORY)) {
                return listOf(UtilityFinding(TRUST_SOURCE, Messages.text("option.invalid.choice"), listOf(TRUST_BUNDLE, TRUST_DIRECTORY), null))
            }
            try {
                if (source == TRUST_BUNDLE) CertificateTrustVerifier.anchors(request.options[TRUST_ANCHORS].orEmpty())
                else CertificateTrustVerifier.directoryPath(request.options[TRUST_DIRECTORY_PATH].orEmpty())
            } catch (failure: IllegalArgumentException) {
                val field = if (source == TRUST_BUNDLE) TRUST_ANCHORS else TRUST_DIRECTORY_PATH
                return listOf(UtilityFinding(field, failure.message.orEmpty(), emptyList(), null))
            }
        }
        if (type == SERVER) {
            return try {
                RemoteTlsCertificates.endpoint(request)
                emptyList()
            } catch (failure: IllegalArgumentException) {
                listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
            }
        }
        return when (val decoded = decode(request)) {
            is Decoded.Success -> if (output == EXPORT_DER && decoded.report.certificates.size != 1) {
                listOf(UtilityFinding(OUTPUT, text("invalid.derChain"), emptyList(), null))
            } else if (output == HASH_DIRECTORY_ZIP && !pkcs7WithinLimits(decoded.report)) {
                listOf(UtilityFinding(OUTPUT, text("invalid.hashDirectoryLimit"), emptyList(), null))
            } else if (output in PKCS7_OUTPUTS && !pkcs7WithinLimits(decoded.report)) {
                listOf(UtilityFinding(OUTPUT, text("invalid.pkcs7Limit"), emptyList(), null))
            } else emptyList()
            is Decoded.Failure -> listOf(UtilityFinding(null, decoded.reason, emptyList(), decoded.position))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request.cancellation)
        val type = request.options[DOCUMENT_TYPE] ?: CERTIFICATE
        require(type in DOCUMENT_TYPES) { Messages.text("option.invalid.choice") }
        if (type == CSR) return PkiDocumentInspector.run(request, type)
        if (type == DH_PARAMETERS) return DhParameterInspector.run(request)
        if (type == DHX_PARAMETERS) return X942DhParameterInspector.run(request)
        if (type == EC_PARAMETERS) return EcParameterInspector.run(request)
        if (type == DSA_PARAMETERS) return DsaParameterInspector.run(request)
        if (type == OCSP_RESPONSE) return OcspResponseInspector.run(request)
        if (type == OCSP_QUERY) return OcspQuery.run(request)
        if (type == SIGN_CSR) return requestSigner.run(request)
        if (type == HASH_REHASH) return runRehash(request)
        if (type == HASH_REHASH_RECOVER) return runRehashRecovery(request)
        if (type in setOf(SIGN_CSR_RECORDED, CA_RECOVER, CA_INDEX, CA_REVOKE, CA_CRL_CREATE, CA_CRL_RECOVER)) {
            val findings = validateRecorded(request, type)
            require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
            val ledger = checkNotNull(caLedger()) { text("recorded.unavailable") }
            if (type == CA_INDEX) return recordedIndex(ledger, request)
            val id = UUID.fromString(request.options.getValue(CA_OPERATION_ID))
            if (type == CA_CRL_CREATE) return RecordedCrlIssuer(requestSigner, ledger).create(request, id)
            if (type == CA_CRL_RECOVER) return RecordedCrlIssuer(requestSigner, ledger).recover(request, id)
            val record = when (type) {
                SIGN_CSR_RECORDED -> StatefulCertificateIssuer(requestSigner, ledger).issue(request, id)
                CA_REVOKE -> ledger.revoke(
                    requestSigner.issuer(request), id, CaRevocationReason.valueOf(request.options.getValue(CA_REVOCATION_REASON)),
                    request.cancellation
                )
                else -> requireNotNull(ledger.find(id)) { text("recorded.notFound") }
            }
            return recordedResult(record, request)
        }
        if (type == CRL) {
            return if ((request.options[CRL_OUTPUT] ?: REPORT) == REPORT) PkiDocumentInspector.run(request, type)
            else CrlExporter.run(request)
        }
        if (type == PKCS7_CRLS) return Pkcs7CrlInspector.run(request)
        if (type == SERVER) {
            val findings = validate(request)
            require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
            val endpoint = RemoteTlsCertificates.endpoint(request)
            val chain = RemoteTlsCertificates.fetch(endpoint, request)
            val result = run(request.copy(input = chain, options = request.options + (DOCUMENT_TYPE to CERTIFICATE)))
            return result.copy(
                details = result.details + mapOf("remote.host" to endpoint.host, "remote.port" to endpoint.port.toString()),
                warnings = listOf(text("remote.warning")) + result.warnings
            )
        }
        val outputMode = request.options[OUTPUT] ?: REPORT
        require(outputMode in OUTPUTS) { Messages.text("option.invalid.choice") }
        val expiry = request.options[CHECK_EXPIRY] ?: "false"
        require(expiry == "true" || expiry == "false") { Messages.text("option.invalid.toggle") }
        val days = if (expiry == "true") {
            requireNotNull(expiryDays(request)) { Messages.text("option.invalid.integer", "0", MAX_EXPIRY_DAYS.toString()) }
        } else null
        val success = when (val decoded = decode(request)) {
            is Decoded.Failure ->
                throw CertificateDecoderParseException(decoded.position, decoded.offset, decoded.reason, decoded.cause)
            is Decoded.Success -> decoded
        }
        require(outputMode != EXPORT_DER || success.report.certificates.size == 1) { text("invalid.derChain") }
        require(outputMode != HASH_DIRECTORY_ZIP || pkcs7WithinLimits(success.report)) { text("invalid.hashDirectoryLimit") }
        require(outputMode !in PKCS7_OUTPUTS || pkcs7WithinLimits(success.report)) { text("invalid.pkcs7Limit") }
        val entries = success.report.certificates.mapIndexed { index, details ->
            checkCancelled(request.cancellation)
            entryOf(index + 1, details)
        }
        val links = linksOf(success.report)
        checkCancelled(request.cancellation)
        var output = reportText(success.input.format, entries, links)
        val details = detailsOf(success.input, entries, links).toMutableMap()
        val warnings = warningsOf(entries, links, success.input.skippedLabels).toMutableList()
        if (success.input.blocks.any { CertificateDecoderInputReader.hasPkcs7Header(it.der) }) warnings += text("warning.pkcs7Input")
        val groups = groupsOf(entries, links).toMutableMap()
        if (days != null) {
            val cutoff = clock.instant().plus(days.toLong(), ChronoUnit.DAYS)
            val rows = mutableListOf(text("expiry.cutoff", instantText(cutoff)))
            var matches = 0
            entries.forEach { entry ->
                checkCancelled(request.cancellation)
                val matchesWindow = !entry.details.notAfter.isAfter(cutoff)
                if (matchesWindow) matches++
                details[certificateDetailKey(entry.number, FIELD_EXPIRY_MATCH)] = matchesWindow.toString()
                rows += text(if (matchesWindow) "expiry.match" else "expiry.noMatch", entry.number.toString(), entry.details.subject)
            }
            details["expiry.days"] = days.toString()
            details["expiry.cutoff"] = instantText(cutoff)
            details["expiry.matches"] = matches.toString()
            output += "\n\n" + text("expiry.heading") + "\n" + rows.joinToString("\n") { INDENT + it }
            groups[text("expiry.heading")] = rows
            if (matches > 0) warnings += text("expiry.warning", matches.toString())
        }
        val verify = request.options[VERIFY_TRUST] ?: "false"
        require(verify == "true" || verify == "false") { Messages.text("option.invalid.toggle") }
        var verdict: Verdict? = null
        if (verify == "true") {
            val anchors = when (request.options[TRUST_SOURCE] ?: TRUST_BUNDLE) {
                TRUST_BUNDLE -> CertificateTrustVerifier.anchors(request.options[TRUST_ANCHORS].orEmpty())
                TRUST_DIRECTORY -> CertificateTrustVerifier.directoryAnchors(request.options[TRUST_DIRECTORY_PATH].orEmpty(), request.cancellation)
                else -> throw IllegalArgumentException(Messages.text("option.invalid.choice"))
            }
            val trust = CertificateTrustVerifier.verify(
                success.report.certificates.map { it.certificate }, anchors, clock.instant(), request.cancellation
            )
            val status = text(if (trust.trusted) "trust.valid" else "trust.invalid")
            val rows = mutableListOf(status)
            if (trust.anchor != null) rows += text("trust.anchor", trust.anchor)
            if (trust.directAnchor) rows += text("trust.directAnchor")
            output += "\n\n" + text("trust.heading") + "\n" + rows.joinToString("\n") { INDENT + it }
            groups[text("trust.heading")] = rows
            details["trust.valid"] = trust.trusted.toString()
            details["trust.pathLength"] = trust.pathLength.toString()
            if (trust.anchor != null) details["trust.anchor"] = trust.anchor
            warnings += text("trust.warning")
            if (request.options[TRUST_SOURCE] == TRUST_DIRECTORY) warnings += text("trust.directoryWarning")
            verdict = if (trust.trusted) Verdict.VALID else Verdict.invalid(status)
        }
        val outputBytes = when (outputMode) {
            EXPORT_PEM -> success.report.certificates.joinToString("") {
                checkCancelled(request.cancellation)
                KeystoreTool.pem(it.certificate)
            }.toByteArray(request.charset)
            EXPORT_DER -> success.report.certificates.single().certificate.encoded
            HASH_DIRECTORY_ZIP -> HashDirectoryExporter.export(success.report.certificates.map { it.certificate }, request.cancellation)
            PKCS7_PEM, PKCS7_DER -> {
                val certificates = success.report.certificates.map {
                    checkCancelled(request.cancellation)
                    it.certificate
                }
                val generator = CMSSignedDataGenerator()
                generator.addCertificates(JcaCertStore(certificates))
                val der = generator.generate(CMSAbsentContent()).toASN1Structure().getEncoded(ASN1Encoding.DER)
                checkCancelled(request.cancellation)
                if (outputMode == PKCS7_DER) der else {
                    val writer = StringWriter()
                    PemWriter(writer).use { it.writeObject(PemObject("PKCS7", der)) }
                    writer.toString().toByteArray(request.charset)
                }
            }
            else -> output.toByteArray(request.charset)
        }
        if (outputMode != REPORT) warnings += text("warning.export")
        if (outputMode in PKCS7_OUTPUTS) warnings += text("warning.pkcs7")
        if (outputMode == HASH_DIRECTORY_ZIP) warnings += text("warning.hashDirectory")
        checkCancelled(request.cancellation)
        return UtilityResult(
            output = outputBytes,
            outputSyntax = SyntaxStyle.NONE,
            details = details,
            warnings = warnings,
            preview = PreviewModel.GroupedLists(groups),
            outputKind = if (outputMode == EXPORT_DER || outputMode == PKCS7_DER || outputMode == HASH_DIRECTORY_ZIP) OutputKind.BINARY else OutputKind.TEXT,
            fileExtension = when (outputMode) { EXPORT_PEM, PKCS7_PEM -> "pem"; EXPORT_DER -> "cer"; PKCS7_DER -> "p7b"; HASH_DIRECTORY_ZIP -> "zip"; else -> null },
            mediaType = when (outputMode) {
                EXPORT_PEM, PKCS7_PEM -> "application/x-pem-file"
                EXPORT_DER -> "application/pkix-cert"
                PKCS7_DER -> "application/pkcs7-mime"
                HASH_DIRECTORY_ZIP -> "application/zip"
                else -> null
            },
            verdict = verdict
        )
    }

    override fun supportsStreaming(): Boolean = false

    private fun pkcs7WithinLimits(report: CertificateReport): Boolean =
        report.certificates.size <= MAX_PKCS7_CERTIFICATES &&
            report.certificates.sumOf { it.certificate.encoded.size.toLong() } <= MAX_PKCS7_BYTES

    private fun expiryDays(request: UtilityRequest): Int? =
        (request.options[EXPIRY_DAYS] ?: DEFAULT_EXPIRY_DAYS.toString()).toIntOrNull()?.takeIf { it in 0..MAX_EXPIRY_DAYS }

    private fun decode(request: UtilityRequest): Decoded {
        val input = when (val read = CertificateDecoderInputReader.read(request.input, request.charset)) {
            is CertificateDecoderInput.Invalid -> return Decoded.Failure(read.reason, read.offset, read.position, null)
            is CertificateDecoderInput.Blocks -> read
        }
        val pkcs7 = input.blocks.filter { CertificateDecoderInputReader.hasPkcs7Header(it.der) }
        if (pkcs7.isNotEmpty()) {
            val block = pkcs7.first()
            val problem = when {
                input.blocks.size != 1 -> text("invalid.pkcs7Mixed")
                block.der.size > MAX_PKCS7_BYTES -> text("invalid.pkcs7Limit")
                else -> {
                    val count = CertificateDecoderInputReader.pkcs7CertificateCount(block.der)
                    when {
                        count == null -> text("invalid.pkcs7")
                        count > MAX_PKCS7_CERTIFICATES -> text("invalid.pkcs7Limit")
                        else -> null
                    }
                }
            }
            if (problem != null) return Decoded.Failure(problem, block.offset, block.position, null)
        }
        val joined = ByteArrayOutputStream()
        input.blocks.forEach { joined.write(it.der) }
        val report = try {
            viewer.parse(joined.toByteArray(), null, CertificateSourceFormat.DER)
        } catch (failure: Exception) {
            return locateFailure(input, failure)
        }
        if (pkcs7.isNotEmpty() && report.certificates.size > MAX_PKCS7_CERTIFICATES) {
            val block = pkcs7.first()
            return Decoded.Failure(text("invalid.pkcs7Limit"), block.offset, block.position, null)
        }
        return Decoded.Success(input, report)
    }

    private fun locateFailure(input: CertificateDecoderInput.Blocks, failure: Exception): Decoded.Failure {
        if (input.blocks.size > 1) {
            input.blocks.forEachIndexed { index, block ->
                val problem = try {
                    viewer.parse(block.der, null, CertificateSourceFormat.DER)
                    null
                } catch (blockFailure: Exception) {
                    blockFailure
                }
                if (problem != null) {
                    val reason = text("invalid.certificate", (index + 1).toString(), messageOf(problem))
                    return Decoded.Failure(reason, block.offset, block.position, problem)
                }
            }
        }
        val block = input.blocks.first()
        return Decoded.Failure(text("invalid.der", messageOf(failure)), block.offset, block.position, failure)
    }

    private fun messageOf(failure: Exception): String = failure.message?.ifBlank { null } ?: failure.javaClass.simpleName

    private fun entryOf(number: Int, details: CertificateDetails): Entry {
        val key = keyOf(details)
        val extensions = CertificateDecoderExtensions.describe(details.certificate, details.extensions)
        return Entry(number, details, key.first, key.second, extensions)
    }

    private fun keyOf(details: CertificateDetails): Pair<String, String> = when (val key = details.certificate.publicKey) {
        is RSAPublicKey -> details.publicKeyAlgorithm to bits(key.modulus.bitLength())
        is ECPublicKey -> {
            val size = key.params.curve.field.fieldSize
            val curve = details.publicKeySize
            val named = curve.isNotBlank() && !curve.endsWith(BITS_SUFFIX)
            details.publicKeyAlgorithm to if (named) text("value.curve", curve, size.toString()) else bits(size)
        }
        is EdECPublicKey -> key.params.name to bits(edwardsBits(key.params.name))
        is XECPublicKey -> {
            val name = (key.params as? NamedParameterSpec)?.name ?: key.algorithm
            name to bits(edwardsBits(name))
        }
        is DSAPublicKey -> details.publicKeyAlgorithm to (key.params?.p?.bitLength()?.let(::bits) ?: text("value.unknown"))
        else -> details.publicKeyAlgorithm to details.publicKeySize.ifBlank { text("value.unknown") }
    }

    private fun edwardsBits(name: String): Int = if (name.contains(ED448_MARKER)) ED448_BITS else ED25519_BITS

    private fun bits(count: Int): String = text("value.bits", count.toString())

    private fun linksOf(report: CertificateReport): List<Link> = report.chainLinks.map { link ->
        val subject = report.certificates[link.subjectIndex].certificate
        val issuer = report.certificates[link.issuerIndex].certificate
        val state = when {
            link.verified -> LINK_SIGNED
            subject.issuerX500Principal == issuer.subjectX500Principal -> LINK_NAME_MATCH
            else -> LINK_UNRELATED
        }
        Link(
            link.subjectIndex + 1,
            link.issuerIndex + 1,
            state,
            subject.issuerX500Principal.name,
            issuer.subjectX500Principal.name
        )
    }

    private fun linkText(link: Link): String =
        text("chain.${link.state}", link.from.toString(), link.to.toString(), link.issuer, link.nextSubject)

    private fun chainLines(entries: List<Entry>, links: List<Link>): List<String> {
        if (entries.size < 2) return emptyList()
        val last = entries.last()
        val terminal = if (last.details.selfSigned) {
            text("chain.root", last.number.toString())
        } else {
            text("chain.open", last.number.toString(), last.details.issuer)
        }
        return links.map(::linkText) + terminal
    }

    private fun rowsOf(entry: Entry): List<Pair<String, String>> {
        val details = entry.details
        return listOf(
            label(FIELD_STATUS) to statusText(details),
            label(FIELD_SUBJECT) to details.subject,
            label(FIELD_ISSUER) to details.issuer,
            label(FIELD_SERIAL_NUMBER) to details.serialNumber,
            label(FIELD_NOT_BEFORE) to instantText(details.notBefore),
            label(FIELD_NOT_AFTER) to instantText(details.notAfter),
            label(FIELD_PUBLIC_KEY) to text("value.publicKey", entry.keyAlgorithm, entry.keySize),
            label(FIELD_SIGNATURE_ALGORITHM) to
                text("value.signature", details.signatureAlgorithm, details.certificate.sigAlgOID),
            label(FIELD_SELF_SIGNED) to text(if (details.selfSigned) "value.yes" else "value.no"),
            label(FIELD_SHA1_FINGERPRINT) to details.fingerprintSha1,
            label(FIELD_SHA256_FINGERPRINT) to details.fingerprintSha256
        )
    }

    private fun statusText(details: CertificateDetails): String {
        val validity = details.validity
        return when (validity.state) {
            ValidityState.VALID ->
                text("status.VALID", days(validity.remainingDays), instantText(details.notAfter))
            ValidityState.EXPIRED ->
                text("status.EXPIRED", days(validity.elapsedDays), instantText(details.notAfter))
            ValidityState.NOT_YET_VALID ->
                text("status.NOT_YET_VALID", days(validity.remainingDays), instantText(details.notBefore))
        }
    }

    private fun days(value: Long?): String = (value ?: 0L).toString()

    private fun extensionHeading(extension: CertificateDecoderExtension): String =
        text(if (extension.critical) "extension.headingCritical" else "extension.heading", extension.name, extension.oid)

    private fun reportText(format: CertificateDecoderFormat, entries: List<Entry>, links: List<Link>): String {
        val lines = ArrayList<String>()
        lines += row(label(DETAIL_CERTIFICATE_COUNT), entries.size.toString())
        lines += row(label(DETAIL_INPUT_FORMAT), text("format.${format.name}"))
        entries.forEach { entry ->
            lines += ""
            lines += text("heading", entry.number.toString(), entries.size.toString())
            rowsOf(entry).forEach { (name, value) -> lines += INDENT + row(name, value) }
            lines += INDENT + row(label(FIELD_EXTENSION_COUNT), extensionCountText(entry))
            entry.extensions.forEach { extension ->
                lines += INDENT.repeat(2) + extensionHeading(extension)
                extension.values.forEach { lines += INDENT.repeat(3) + it }
            }
        }
        val chain = chainLines(entries, links)
        if (chain.isNotEmpty()) {
            lines += ""
            lines += text("label.chain")
            chain.forEach { lines += INDENT + it }
        }
        return lines.joinToString(LINE_FEED)
    }

    private fun extensionCountText(entry: Entry): String =
        if (entry.extensions.isEmpty()) text("value.none") else entry.extensions.size.toString()

    private fun groupsOf(entries: List<Entry>, links: List<Link>): Map<String, List<String>> {
        val groups = LinkedHashMap<String, List<String>>()
        entries.forEach { entry ->
            val key = text("group", entry.number.toString(), entries.size.toString(), entry.details.subject)
            val extensionRows = entry.extensions.map { row(extensionHeading(it), it.values.joinToString(VALUE_SEPARATOR)) }
            groups[key] = rowsOf(entry).map { (name, value) -> row(name, value) } + extensionRows
        }
        val chain = chainLines(entries, links)
        if (chain.isNotEmpty()) groups[text("label.chain")] = chain
        return groups
    }

    private fun detailsOf(
        input: CertificateDecoderInput.Blocks,
        entries: List<Entry>,
        links: List<Link>
    ): Map<String, String> {
        val details = linkedMapOf(
            DETAIL_CERTIFICATE_COUNT to entries.size.toString(),
            DETAIL_INPUT_FORMAT to input.format.name,
            DETAIL_VALID_COUNT to entries.count { it.details.validity.state == ValidityState.VALID }.toString(),
            DETAIL_SKIPPED_BLOCKS to input.skippedLabels.size.toString()
        )
        entries.forEach { entry ->
            val certificate = entry.details
            val values = listOf(
                FIELD_STATUS to certificate.validity.state.name,
                FIELD_SUBJECT to certificate.subject,
                FIELD_ISSUER to certificate.issuer,
                FIELD_SERIAL_NUMBER to certificate.serialNumber,
                FIELD_NOT_BEFORE to instantText(certificate.notBefore),
                FIELD_NOT_AFTER to instantText(certificate.notAfter),
                FIELD_PUBLIC_KEY_ALGORITHM to entry.keyAlgorithm,
                FIELD_PUBLIC_KEY_SIZE to entry.keySize,
                FIELD_SIGNATURE_ALGORITHM to certificate.signatureAlgorithm,
                FIELD_SHA1_FINGERPRINT to certificate.fingerprintSha1,
                FIELD_SHA256_FINGERPRINT to certificate.fingerprintSha256,
                FIELD_SELF_SIGNED to certificate.selfSigned.toString(),
                FIELD_EXTENSION_COUNT to entry.extensions.size.toString(),
                FIELD_EXTENSIONS to entry.extensions.joinToString(VALUE_SEPARATOR) { it.oid }
            )
            values.forEach { (field, value) -> details[certificateDetailKey(entry.number, field)] = value }
        }
        links.forEach { details[chainDetailKey(it.from)] = it.state }
        return details
    }

    private fun warningsOf(entries: List<Entry>, links: List<Link>, skipped: List<String>): List<String> {
        val warnings = ArrayList<String>()
        entries.forEach { entry ->
            val certificate = entry.details
            val number = entry.number.toString()
            when (certificate.validity.state) {
                ValidityState.EXPIRED ->
                    warnings += text("warning.EXPIRED", number, certificate.subject, instantText(certificate.notAfter))
                ValidityState.NOT_YET_VALID ->
                    warnings += text("warning.NOT_YET_VALID", number, certificate.subject, instantText(certificate.notBefore))
                ValidityState.VALID -> Unit
            }
        }
        links.filter { it.state != LINK_SIGNED }.forEach { warnings += linkText(it) }
        if (skipped.isNotEmpty()) {
            warnings += text("warning.skipped", skipped.size.toString(), skipped.joinToString(VALUE_SEPARATOR))
        }
        return warnings
    }

    private fun instantText(instant: Instant): String = DateTimeFormatter.ISO_INSTANT.format(instant)

    private fun row(name: String, value: String): String = text("row", name, value)

    private fun validateRecorded(request: UtilityRequest, type: String): List<UtilityFinding> {
        if (caLedger() == null) return listOf(UtilityFinding(null, text("recorded.unavailable"), emptyList(), null))
        if (type == CA_INDEX || type == CA_REVOKE || type == CA_CRL_CREATE) {
            val pem = request.options[CA_CERTIFICATE].orEmpty()
            if (pem.isBlank() || pem.length > MAX_CA_CERTIFICATE_CHARS) {
                return listOf(UtilityFinding(CA_CERTIFICATE, text("sign.ca"), emptyList(), null))
            }
            try {
                requestSigner.issuer(request)
            } catch (_: IllegalArgumentException) {
                return listOf(UtilityFinding(CA_CERTIFICATE, text("sign.ca"), emptyList(), null))
            }
            if (type == CA_INDEX) {
                val after = request.options[CA_AFTER_SERIAL] ?: "0"
                if (after.toLongOrNull()?.let { it >= 0 } != true) {
                    return listOf(UtilityFinding(CA_AFTER_SERIAL, text("recorded.invalidCursor"), emptyList(), null))
                }
                return emptyList()
            }
        }
        val value = request.options[CA_OPERATION_ID].orEmpty()
        val id = try { UUID.fromString(value) } catch (_: IllegalArgumentException) { null }
        if (id == null || id.toString() != value.lowercase()) {
            return listOf(UtilityFinding(CA_OPERATION_ID, text("recorded.invalidId"), emptyList(), null))
        }
        if (type == CA_CRL_CREATE) {
            val key = request.options[CA_PRIVATE_KEY].orEmpty()
            if (key.isBlank() || key.length > 1024 * 1024) {
                return listOf(UtilityFinding(CA_PRIVATE_KEY, text("sign.key"), emptyList(), null))
            }
            val days = (request.options[CA_CRL_DAYS] ?: "7").toIntOrNull()
            if (days == null || days !in 1..365) {
                return listOf(UtilityFinding(CA_CRL_DAYS, text("recorded.invalidCrlDays"), emptyList(), null))
            }
            return emptyList()
        }
        if (type == CA_REVOKE) {
            if (request.options[CA_REVOCATION_REASON] !in CA_REVOCATION_REASONS.map { it.name }) {
                return listOf(UtilityFinding(CA_REVOCATION_REASON, text("recorded.invalidReason"), emptyList(), null))
            }
            if (request.options[CA_CONFIRM_REVOCATION] != "true") {
                return listOf(UtilityFinding(CA_CONFIRM_REVOCATION, text("recorded.confirmRevocation"), emptyList(), null))
            }
            return emptyList()
        }
        if (type == SIGN_CSR_RECORDED) {
            if (request.options[CA_CONFIRM_RECORDING] != "true") {
                return listOf(UtilityFinding(CA_CONFIRM_RECORDING, text("recorded.confirm"), emptyList(), null))
            }
            return requestSigner.validate(request)
        }
        return emptyList()
    }

    private fun validateRehash(request: UtilityRequest): List<UtilityFinding> {
        if (filesystemMutationLedger() == null) {
            return listOf(UtilityFinding(null, text("rehash.unavailable"), emptyList(), null))
        }
        val directory = request.options[REHASH_DIRECTORY].orEmpty().trim()
        if (directory.isEmpty()) {
            return listOf(UtilityFinding(REHASH_DIRECTORY, text("rehash.directoryRequired"), emptyList(), null))
        }
        val absolute = try {
            Path.of(directory).isAbsolute
        } catch (_: InvalidPathException) {
            false
        }
        if (!absolute) {
            return listOf(UtilityFinding(REHASH_DIRECTORY, text("rehash.absoluteDirectory"), emptyList(), null))
        }
        if (request.options[REHASH_MODE] !in listOf(HashDirectoryRehasher.SYMLINK, HashDirectoryRehasher.COPY)) {
            return listOf(UtilityFinding(REHASH_MODE, Messages.text("option.invalid.choice"), listOf(HashDirectoryRehasher.SYMLINK, HashDirectoryRehasher.COPY), null))
        }
        if (request.options[REHASH_CONFIRM] != "true") {
            return listOf(UtilityFinding(REHASH_CONFIRM, text("rehash.confirmRequired"), emptyList(), null))
        }
        return emptyList()
    }

    private fun validateRehashRecovery(request: UtilityRequest): List<UtilityFinding> {
        if (filesystemMutationLedger() == null) {
            return listOf(UtilityFinding(null, text("rehash.unavailable"), emptyList(), null))
        }
        val value = request.options[REHASH_OPERATION_ID].orEmpty().trim()
        if (value.isEmpty()) return emptyList()
        val id = try { UUID.fromString(value) } catch (_: IllegalArgumentException) { null }
        return if (id != null && id.toString() == value.lowercase()) emptyList()
        else listOf(UtilityFinding(REHASH_OPERATION_ID, text("rehash.invalidOperationId"), emptyList(), null))
    }

    private fun runRehash(request: UtilityRequest): UtilityResult {
        val findings = validateRehash(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val directory = HashDirectoryRehasher.directory(request.options.getValue(REHASH_DIRECTORY))
        val outcome = HashDirectoryRehasher.run(
            directory,
            request.options.getValue(REHASH_MODE),
            request.cancellation,
            checkNotNull(filesystemMutationLedger())
        )
        val data = linkedMapOf(
            "operation" to filesystemRecordJson(outcome.record),
            "created" to outcome.created,
            "alreadyPresent" to outcome.existing,
            "warning" to text("rehash.warning")
        )
        return jsonResult(
            data,
            mapOf(
                "operationId" to outcome.record.operationId.toString(),
                "state" to outcome.record.state.name,
                "createdCount" to outcome.created.size.toString(),
                "existingCount" to outcome.existing.size.toString()
            ),
            warnings = listOf(text("rehash.warning")) +
                if (outcome.record.state == FilesystemMutationState.SUCCEEDED) emptyList() else listOf(text("rehash.incomplete")),
            verdict = if (outcome.record.state == FilesystemMutationState.SUCCEEDED) Verdict.VALID
            else Verdict.invalid(text("rehash.incomplete"))
        )
    }

    private fun runRehashRecovery(request: UtilityRequest): UtilityResult {
        val findings = validateRehashRecovery(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val ledger = checkNotNull(filesystemMutationLedger())
        val operationId = request.options[REHASH_OPERATION_ID].orEmpty().trim()
        val records = if (operationId.isEmpty()) {
            ledger.recoverable(RECOVERY_PAGE_SIZE)
        } else {
            listOfNotNull(ledger.find(UUID.fromString(operationId)))
        }
        if (operationId.isNotEmpty() && records.isEmpty()) {
            throw IllegalArgumentException(text("rehash.operationNotFound"))
        }
        return jsonResult(
            mapOf("operations" to records.map(::filesystemRecordJson)),
            mapOf("operationCount" to records.size.toString()),
            warnings = if (records.isEmpty()) emptyList() else listOf(text("rehash.recoveryWarning"))
        )
    }

    private fun filesystemRecordJson(record: FilesystemMutationRecord): Map<String, Any?> = linkedMapOf(
        "operationId" to record.operationId.toString(),
        "action" to record.action,
        "root" to record.root,
        "state" to record.state.name,
        "startedAt" to record.startedAt,
        "updatedAt" to record.updatedAt,
        "message" to record.message,
        "targets" to record.targets.map {
            mapOf(
                "sequence" to it.sequence,
                "path" to it.path,
                "mutation" to it.mutation,
                "state" to it.state.name
            )
        }
    )

    private fun jsonResult(
        value: Any,
        details: Map<String, String>,
        warnings: List<String> = emptyList(),
        verdict: Verdict? = null
    ): UtilityResult {
        val output = JsonMapper().writerWithDefaultPrettyPrinter().writeValueAsString(value)
        return UtilityResult(
            output.toByteArray(Charsets.UTF_8),
            SyntaxStyle.JSON,
            details,
            warnings,
            PreviewModel.KeyValueTable(details.entries.map { it.key to it.value }),
            fileExtension = "json",
            mediaType = "application/json",
            verdict = verdict
        )
    }

    private fun recordedIndex(ledger: CaIssuanceLedger, request: UtilityRequest): UtilityResult {
        val issuer = requestSigner.issuer(request)
        val after = (request.options[CA_AFTER_SERIAL] ?: "0").toLong()
        val records = ledger.list(issuer.subjectX500Principal, after, CA_INDEX_PAGE_SIZE)
        val entries = records.map { record ->
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(record.certificate)) as X509Certificate
            linkedMapOf(
                "operationId" to record.operationId.toString(),
                "serialNumberDecimal" to record.serial.toString(),
                "subject" to certificate.subjectX500Principal.name,
                "issuedAt" to record.issuedAt.toString(),
                "notBefore" to certificate.notBefore.toInstant().toString(),
                "notAfter" to certificate.notAfter.toInstant().toString(),
                "localStatus" to if (record.revocation == null) "not-marked-revoked" else "revoked",
                "revokedAt" to record.revocation?.time?.toString(),
                "revocationReason" to record.revocation?.reason?.name
            )
        }
        val report = linkedMapOf(
            "issuer" to issuer.subjectX500Principal.name,
            "afterSerial" to after.toString(),
            "nextAfterSerial" to if (records.size == CA_INDEX_PAGE_SIZE) records.last().serial.toString() else null,
            "entries" to entries
        )
        val output = JsonMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report)
        return UtilityResult(
            output.toByteArray(request.charset), SyntaxStyle.JSON, emptyMap(),
            listOf(text("recorded.indexWarning"), text("recorded.scopeWarning")), null,
            fileExtension = "json", mediaType = "application/json"
        )
    }

    private fun recordedResult(record: CaIssuanceRecord, request: UtilityRequest): UtilityResult {
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(record.certificate)) as X509Certificate
        val details = mapOf(
            "operationId" to record.operationId.toString(),
            "subject" to certificate.subjectX500Principal.name,
            "issuer" to certificate.issuerX500Principal.name,
            "serialNumber" to certificate.serialNumber.toString(16).uppercase(),
            "notBefore" to certificate.notBefore.toInstant().toString(),
            "notAfter" to certificate.notAfter.toInstant().toString()
        ) + (record.revocation?.let { mapOf("localRevocationTime" to it.time.toString(), "localRevocationReason" to it.reason.name) }
            ?: emptyMap())
        return UtilityResult(
            KeystoreTool.pem(certificate).toByteArray(request.charset), SyntaxStyle.NONE, details,
            listOf(text("recorded.storageWarning"), text("recorded.scopeWarning")) +
                if (record.revocation == null) emptyList() else listOf(text("recorded.locallyRevoked")),
            PreviewModel.KeyValueTable(details.map { (name, value) -> name to value }),
            fileExtension = "pem", mediaType = "application/x-pem-file"
        )
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException(ID)
    }

    companion object {
        const val ID = "certificate-decoder"
        const val DOCUMENT_TYPE = "documentType"
        const val OUTPUT = "output"
        const val REPORT = "report"
        const val EXPORT_PEM = "pem"
        const val EXPORT_DER = "der"
        const val PKCS7_PEM = "pkcs7-pem"
        const val PKCS7_DER = "pkcs7-der"
        const val HASH_DIRECTORY_ZIP = "hash-directory-zip"
        const val HASH_REHASH = "hash-directory-rehash"
        const val HASH_REHASH_RECOVER = "hash-directory-recovery"
        const val REHASH_DIRECTORY = "rehashDirectory"
        const val REHASH_MODE = "rehashMode"
        const val REHASH_CONFIRM = "rehashConfirm"
        const val REHASH_OPERATION_ID = "rehashOperationId"
        private val PKCS7_OUTPUTS = setOf(PKCS7_PEM, PKCS7_DER)
        private val OUTPUTS = listOf(REPORT, EXPORT_PEM, EXPORT_DER, PKCS7_PEM, PKCS7_DER, HASH_DIRECTORY_ZIP)
        private const val MAX_PKCS7_CERTIFICATES = 64
        private const val MAX_PKCS7_BYTES = 4 * 1024 * 1024
        const val CHECK_EXPIRY = "checkExpiry"
        const val EXPIRY_DAYS = "expiryDays"
        private const val DEFAULT_EXPIRY_DAYS = 30
        private const val MAX_EXPIRY_DAYS = 36500
        const val VERIFY_TRUST = "verifyTrust"
        const val TRUST_ANCHORS = "trustAnchors"
        const val TRUST_SOURCE = "trustSource"
        const val TRUST_DIRECTORY_PATH = "trustDirectory"
        const val TRUST_BUNDLE = "bundle"
        const val TRUST_DIRECTORY = "directory"
        const val CERTIFICATE = "certificate"
        const val CSR = "csr"
        const val CRL = "crl"
        const val DH_PARAMETERS = "dh-parameters"
        const val DHX_PARAMETERS = "dhx-parameters"
        const val EC_PARAMETERS = "ec-parameters"
        const val DSA_PARAMETERS = "dsa-parameters"
        const val DSA_DOMAIN_CHECK = "dsaDomainCheck"
        const val DHX_DOMAIN_CHECK = "dhxDomainCheck"
        const val DSA_OUTPUT = "dsaOutput"
        const val DSA_DH_PEM = "dh-pem"
        const val DSA_DH_DER = "dh-der"
        const val DSA_DHX_PEM = "dhx-pem"
        const val DSA_DHX_DER = "dhx-der"
        const val DH_SAFE_PRIME_CHECK = "dhSafePrimeCheck"
        const val OCSP_RESPONSE = "ocsp-response"
        const val OCSP_QUERY = "ocsp-query"
        const val OCSP_ISSUER = "ocspIssuer"
        const val OCSP_URL = "ocspUrl"
        const val OCSP_VERIFY_ISSUER = "ocspVerifyIssuer"
        const val OCSP_ALLOW_DELEGATED = "ocspAllowDelegated"
        const val OCSP_CONFIRM = "ocspConfirm"
        const val SIGN_CSR = "sign-csr"
        const val SIGN_CSR_RECORDED = "sign-csr-recorded"
        const val CA_RECOVER = "ca-recover"
        const val CA_INDEX = "ca-index"
        const val CA_REVOKE = "ca-revoke-local"
        const val CA_CRL_CREATE = "ca-crl-create"
        const val CA_CRL_RECOVER = "ca-crl-recover"
        const val CA_CRL_DAYS = "caCrlDays"
        const val CA_OPERATION_ID = "caOperationId"
        const val CA_CONFIRM_RECORDING = "caConfirmRecording"
        const val CA_AFTER_SERIAL = "caAfterSerial"
        const val CA_REVOCATION_REASON = "caRevocationReason"
        const val CA_CONFIRM_REVOCATION = "caConfirmRevocation"
        private const val CA_REASON_SELECT = "SELECT"
        private val CA_REVOCATION_REASONS = CaRevocationReason.entries.filter { it != CaRevocationReason.CERTIFICATE_HOLD }
        const val CA_CERTIFICATE = "caCertificate"
        const val CA_PRIVATE_KEY = "caPrivateKey"
        const val CA_KEY_PASSWORD = "caKeyPassword"
        const val SIGN_VALIDITY_DAYS = "signValidityDays"
        const val SIGN_PROFILE = "signProfile"
        const val PROFILE_DEFAULT = "default"
        const val PROFILE_TLS_SERVER = "tls-server"
        const val PROFILE_TLS_CLIENT = "tls-client"
        const val COPY_SAN = "copySan"
        const val REQUIRE_COMMON_NAME = "requireCommonName"
        const val MATCH_ORGANIZATION = "matchOrganization"
        const val CONFIRM_SIGN = "confirmSign"
        const val CRL_OUTPUT = "crlOutput"
        const val CRL_CERTIFICATES = "crlCertificates"
        const val PKCS7_CRLS = "pkcs7-crls"
        const val PKCS7_CRL_OUTPUT = "pkcs7CrlOutput"
        const val SERVER = "server"
        private val DOCUMENT_TYPES = listOf(CERTIFICATE, CSR, CRL, OCSP_RESPONSE, OCSP_QUERY, SERVER, PKCS7_CRLS, SIGN_CSR, SIGN_CSR_RECORDED, CA_RECOVER, CA_INDEX, CA_REVOKE, CA_CRL_CREATE, CA_CRL_RECOVER, HASH_REHASH, HASH_REHASH_RECOVER, DH_PARAMETERS, DHX_PARAMETERS, EC_PARAMETERS, DSA_PARAMETERS)
        private const val MAX_CA_CERTIFICATE_CHARS = 4 * 1024 * 1024
        private const val CA_INDEX_PAGE_SIZE = 25
        private const val RECOVERY_PAGE_SIZE = 100
        const val FORMAT_PEM = "PEM"
        const val FORMAT_DER = "DER"
        const val FORMAT_BASE64 = "BASE64"
        const val STATUS_VALID = "VALID"
        const val STATUS_EXPIRED = "EXPIRED"
        const val STATUS_NOT_YET_VALID = "NOT_YET_VALID"
        const val LINK_SIGNED = "SIGNED"
        const val LINK_NAME_MATCH = "NAME_MATCH"
        const val LINK_UNRELATED = "UNRELATED"
        const val DETAIL_CERTIFICATE_COUNT = "certificateCount"
        const val DETAIL_INPUT_FORMAT = "inputFormat"
        const val DETAIL_VALID_COUNT = "validCount"
        const val DETAIL_SKIPPED_BLOCKS = "skippedBlocks"
        const val DETAIL_CERTIFICATE_PREFIX = "certificate."
        const val DETAIL_CHAIN_PREFIX = "chain."
        const val FIELD_STATUS = "status"
        const val FIELD_SUBJECT = "subject"
        const val FIELD_ISSUER = "issuer"
        const val FIELD_SERIAL_NUMBER = "serialNumber"
        const val FIELD_NOT_BEFORE = "notBefore"
        const val FIELD_NOT_AFTER = "notAfter"
        const val FIELD_PUBLIC_KEY = "publicKey"
        const val FIELD_PUBLIC_KEY_ALGORITHM = "publicKeyAlgorithm"
        const val FIELD_PUBLIC_KEY_SIZE = "publicKeySize"
        const val FIELD_SIGNATURE_ALGORITHM = "signatureAlgorithm"
        const val FIELD_SHA1_FINGERPRINT = "sha1Fingerprint"
        const val FIELD_SHA256_FINGERPRINT = "sha256Fingerprint"
        const val FIELD_SELF_SIGNED = "selfSigned"
        const val FIELD_EXTENSION_COUNT = "extensionCount"
        const val FIELD_EXTENSIONS = "extensions"
        const val FIELD_EXPIRY_MATCH = "expiryWindowMatch"
        private const val KEY_PREFIX = "utility.certificate-decoder."
        private const val BITS_SUFFIX = "bits"
        private const val ED448_MARKER = "448"
        private const val ED448_BITS = 448
        private const val ED25519_BITS = 256
        private const val INDENT = "  "
        private const val LINE_FEED = "\n"
        private const val VALUE_SEPARATOR = ", "

        fun certificateDetailKey(number: Int, field: String): String = "$DETAIL_CERTIFICATE_PREFIX$number.$field"

        fun chainDetailKey(number: Int): String = DETAIL_CHAIN_PREFIX + number

        private fun text(key: String, vararg args: String): String = Messages.text(KEY_PREFIX + key, *args)

        private fun label(field: String): String = text("label.$field")
    }
}
