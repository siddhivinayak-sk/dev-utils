package com.sk.devutils.util.pdf

import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpSafetyHook
import com.sk.devutils.util.http.HttpWarning
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.ocsp.BasicOCSPResp
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPReqBuilder
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.cert.ocsp.RevokedStatus
import org.bouncycastle.cert.ocsp.SingleResp
import org.bouncycastle.cert.ocsp.UnknownStatus
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpRequest
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.security.cert.X509Certificate
import java.time.Duration
import java.util.Date
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

enum class RevocationStatus(val label: String) {
    GOOD("good"),
    REVOKED("revoked"),
    UNKNOWN("unknown"),
    NOT_CHECKED("not checked")
}

enum class RevocationPolicy(val label: String) {
    SOFT_FAIL("soft-fail"),
    HARD_FAIL("hard-fail");

    companion object {
        fun of(label: String?): RevocationPolicy? = entries.firstOrNull { it.label == label }
    }
}

class ValidationData(
    val certificates: List<ByteArray> = emptyList(),
    val ocsps: List<ByteArray> = emptyList(),
    val crls: List<ByteArray> = emptyList()
) {
    val isEmpty: Boolean get() = certificates.isEmpty() && ocsps.isEmpty() && crls.isEmpty()

    companion object {
        val EMPTY = ValidationData()
    }
}

class CertificateRevocation(
    val certificate: X509Certificate,
    val status: RevocationStatus,
    val source: String?,
    val revokedAt: Date? = null,
    val reason: String? = null,
    val cause: String? = null,
    val ocsp: ByteArray? = null,
    val crl: ByteArray? = null
) {
    val subject: String get() = PdfSecurityTool.commonNameOf(certificate)
}

class RevocationCache {
    private class Entry(val bytes: ByteArray, val ocsp: Boolean, val expires: Date)

    private val entries = ConcurrentHashMap<String, List<Entry>>()

    fun lookup(certificate: X509Certificate, now: Date): List<Pair<ByteArray, Boolean>> =
        entries[keyOf(certificate)].orEmpty().filter { it.expires.after(now) }.map { it.bytes to it.ocsp }

    fun store(certificate: X509Certificate, bytes: ByteArray, ocsp: Boolean, nextUpdate: Date?) {
        if (nextUpdate == null) return
        entries.merge(keyOf(certificate), listOf(Entry(bytes, ocsp, nextUpdate))) { old, added ->
            old.filter { !it.bytes.contentEquals(added[0].bytes) } + added
        }
    }

    fun clear() = entries.clear()

    val size: Int get() = entries.values.sumOf { it.size }

    private fun keyOf(certificate: X509Certificate): String =
        certificate.issuerX500Principal.name + "#" + certificate.serialNumber.toString(RADIX)

    companion object {
        private const val RADIX = 16
        val SHARED = RevocationCache()
    }
}

object PdfNetwork {
    const val DEFAULT_TIMEOUT_SECONDS = 10

    fun client(timeoutSeconds: Int): HttpClientCore {
        val timeout = Duration.ofSeconds(timeoutSeconds.toLong().coerceAtLeast(1))
        return HttpClientCore(
            HttpClientSettings(
                connectTimeout = timeout,
                requestTimeout = timeout,
                totalTimeout = timeout,
                version = java.net.http.HttpClient.Version.HTTP_1_1,
                warnOnPlainHttp = true
            )
        )
    }

    fun hook(confirmPlainHttp: Boolean, confirmPrivateAddress: Boolean): HttpSafetyHook = HttpSafetyHook { warning ->
        when (warning) {
            is HttpWarning.PrivateAddress -> confirmPrivateAddress
            is HttpWarning.PlainHttp, is HttpWarning.PlainHttpCredentials -> confirmPlainHttp
        }
    }
}

class PdfRevocationChecker(
    private val http: HttpClientCore?,
    private val hook: HttpSafetyHook,
    private val cache: RevocationCache = RevocationCache.SHARED,
    private val embedded: ValidationData = ValidationData.EMPTY,
    private val cmsCrls: List<ByteArray> = emptyList(),
    private val clock: () -> Date = { Date() },
    private val cancelled: () -> Boolean = { false }
) {
    private class Verdict(val status: RevocationStatus, val revokedAt: Date?, val reason: String?, val nextUpdate: Date?)

    private class Unusable(message: String) : RuntimeException(message)

    fun check(chain: List<X509Certificate>): List<CertificateRevocation> {
        val results = mutableListOf<CertificateRevocation>()
        chain.forEachIndexed { index, certificate ->
            if (cancelled()) throw CancellationException("Revocation check cancelled")
            val selfSigned = certificate.subjectX500Principal == certificate.issuerX500Principal
            if (selfSigned && index == chain.lastIndex) return@forEachIndexed
            val issuer = chain.getOrNull(index + 1)
            results += if (issuer == null) {
                CertificateRevocation(
                    certificate, RevocationStatus.UNKNOWN, null, cause = "issuer certificate is not available"
                )
            } else {
                checkOne(certificate, issuer)
            }
        }
        return results
    }

    private fun checkOne(certificate: X509Certificate, issuer: X509Certificate): CertificateRevocation {
        var cause: String? = null
        val candidates = mutableListOf<Triple<ByteArray, Boolean, String>>()
        embedded.ocsps.forEach { candidates += Triple(it, true, SOURCE_DSS) }
        embedded.crls.forEach { candidates += Triple(it, false, SOURCE_DSS) }
        cmsCrls.forEach { candidates += Triple(it, false, SOURCE_CMS) }
        cache.lookup(certificate, clock()).forEach { (bytes, ocsp) -> candidates += Triple(bytes, ocsp, SOURCE_CACHE) }
        for ((bytes, ocsp, source) in candidates) {
            val fresh = source == SOURCE_CACHE
            val outcome = try {
                if (ocsp) evaluateOcsp(bytes, certificate, issuer, fresh) else evaluateCrl(bytes, certificate, issuer, fresh)
            } catch (e: Unusable) {
                null
            } catch (e: Exception) {
                null
            }
            if (outcome != null && outcome.status != RevocationStatus.UNKNOWN) {
                return result(certificate, outcome, source, bytes, ocsp)
            }
        }
        if (http == null) {
            return CertificateRevocation(
                certificate, RevocationStatus.UNKNOWN, null,
                cause = "no embedded or cached revocation data and offline mode is on"
            )
        }
        val ocspUrls = ocspUrls(certificate)
        val crlUrls = crlUrls(certificate)
        if (ocspUrls.isEmpty() && crlUrls.isEmpty()) {
            return CertificateRevocation(
                certificate, RevocationStatus.UNKNOWN, null,
                cause = "the certificate lists no OCSP responder or CRL distribution point"
            )
        }
        for (url in ocspUrls) {
            if (cancelled()) throw CancellationException("Revocation check cancelled")
            try {
                val bytes = fetchOcsp(url, certificate, issuer)
                val outcome = evaluateOcsp(bytes, certificate, issuer, true)
                if (outcome.status != RevocationStatus.UNKNOWN) {
                    cache.store(certificate, bytes, true, outcome.nextUpdate)
                    return result(certificate, outcome, SOURCE_OCSP, bytes, true)
                }
                cause = "OCSP responder $url does not know the certificate"
            } catch (e: Unusable) {
                cause = "OCSP $url: ${e.message}"
            } catch (e: HttpCoreException) {
                cause = "OCSP $url: ${e.message}"
            }
        }
        for (url in crlUrls) {
            if (cancelled()) throw CancellationException("Revocation check cancelled")
            try {
                val bytes = fetch(url, "GET", null, emptyMap(), CRL_LIMIT)
                val outcome = evaluateCrl(bytes, certificate, issuer, true)
                cache.store(certificate, bytes, false, outcome.nextUpdate)
                return result(certificate, outcome, SOURCE_CRL, bytes, false)
            } catch (e: Unusable) {
                cause = "CRL $url: ${e.message}"
            } catch (e: HttpCoreException) {
                cause = "CRL $url: ${e.message}"
            }
        }
        return CertificateRevocation(certificate, RevocationStatus.UNKNOWN, null, cause = cause)
    }

    private fun result(
        certificate: X509Certificate,
        verdict: Verdict,
        source: String,
        bytes: ByteArray,
        ocsp: Boolean
    ) = CertificateRevocation(
        certificate, verdict.status, source, verdict.revokedAt, verdict.reason, null,
        if (ocsp) bytes else null, if (ocsp) null else bytes
    )

    private fun fetchOcsp(url: String, certificate: X509Certificate, issuer: X509Certificate): ByteArray {
        val id = CertificateID(
            JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1),
            JcaX509CertificateHolder(issuer), certificate.serialNumber
        )
        val body = OCSPReqBuilder().addRequest(id).build().encoded
        return fetch(
            url, "POST", HttpRequest.BodyPublishers.ofByteArray(body),
            mapOf("Content-Type" to "application/ocsp-request", "Accept" to "application/ocsp-response"), OCSP_LIMIT
        )
    }

    private fun fetch(
        url: String,
        method: String,
        body: HttpRequest.BodyPublisher?,
        headers: Map<String, String>,
        limit: Int
    ): ByteArray {
        val client = http ?: throw Unusable("offline mode")
        val response = client.fetch(CoreRequest(URI(url), method, headers, body), hook)
        if (response.response.status != HTTP_OK) throw Unusable("HTTP ${response.response.status}")
        if (response.body.size > limit) throw Unusable("response larger than $limit bytes")
        return response.body
    }

    private fun evaluateOcsp(bytes: ByteArray, certificate: X509Certificate, issuer: X509Certificate, fresh: Boolean): Verdict {
        val response = OCSPResp(bytes)
        if (response.status != OCSPResp.SUCCESSFUL) throw Unusable("responder answered status ${response.status}")
        val basic = response.responseObject as? BasicOCSPResp ?: throw Unusable("response has no basic body")
        val calculators = JcaDigestCalculatorProviderBuilder().build()
        val issuerHolder = JcaX509CertificateHolder(issuer)
        val single: SingleResp = basic.responses.firstOrNull {
            it.certID.serialNumber == certificate.serialNumber && it.certID.matchesIssuer(issuerHolder, calculators)
        } ?: throw Unusable("response does not cover this certificate")
        if (!signedByIssuerOrDelegate(basic, issuer, issuerHolder)) throw Unusable("response signature is not valid for the issuer")
        val now = clock()
        if (fresh) {
            if (single.thisUpdate.after(Date(now.time + CLOCK_SKEW_MILLIS))) throw Unusable("response is not yet valid")
            single.nextUpdate?.let { if (it.before(now)) throw Unusable("response has expired") }
        }
        return when (val status = single.certStatus) {
            null -> Verdict(RevocationStatus.GOOD, null, null, single.nextUpdate)
            is RevokedStatus -> Verdict(
                RevocationStatus.REVOKED, status.revocationTime,
                if (status.hasRevocationReason()) reasonName(status.revocationReason) else null, single.nextUpdate
            )
            is UnknownStatus -> Verdict(RevocationStatus.UNKNOWN, null, null, single.nextUpdate)
            else -> Verdict(RevocationStatus.UNKNOWN, null, null, single.nextUpdate)
        }
    }

    private fun signedByIssuerOrDelegate(basic: BasicOCSPResp, issuer: X509Certificate, issuerHolder: JcaX509CertificateHolder): Boolean {
        val builder = JcaContentVerifierProviderBuilder()
        if (runCatching { basic.isSignatureValid(builder.build(issuer.publicKey)) }.getOrDefault(false)) return true
        return basic.certs.any { delegate ->
            runCatching {
                delegate.isSignatureValid(builder.build(issuerHolder)) &&
                    delegate.toASN1Structure().tbsCertificate.extensions
                        ?.getExtension(org.bouncycastle.asn1.x509.Extension.extendedKeyUsage)?.let {
                            org.bouncycastle.asn1.x509.ExtendedKeyUsage.getInstance(it.parsedValue)
                                .hasKeyPurposeId(org.bouncycastle.asn1.x509.KeyPurposeId.id_kp_OCSPSigning)
                        } == true &&
                    basic.isSignatureValid(builder.build(delegate))
            }.getOrDefault(false)
        }
    }

    private fun evaluateCrl(bytes: ByteArray, certificate: X509Certificate, issuer: X509Certificate, fresh: Boolean): Verdict {
        val crl = try {
            CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(bytes)) as X509CRL
        } catch (e: Exception) {
            throw Unusable("not a readable CRL")
        }
        if (crl.issuerX500Principal != certificate.issuerX500Principal) throw Unusable("CRL belongs to another issuer")
        try {
            crl.verify(issuer.publicKey)
        } catch (e: Exception) {
            throw Unusable("CRL signature is not valid for the issuer")
        }
        if (fresh) crl.nextUpdate?.let { if (it.before(clock())) throw Unusable("CRL has expired") }
        val entry = crl.getRevokedCertificate(certificate.serialNumber)
            ?: return Verdict(RevocationStatus.GOOD, null, null, crl.nextUpdate)
        return Verdict(RevocationStatus.REVOKED, entry.revocationDate, entry.revocationReason?.name, crl.nextUpdate)
    }

    private fun reasonName(code: Int): String = REASONS.getOrNull(code)?.takeIf { it.isNotEmpty() } ?: "reason $code"

    companion object {
        private val REASONS = listOf(
            "unspecified", "keyCompromise", "cACompromise", "affiliationChanged", "superseded", "cessationOfOperation",
            "certificateHold", "", "removeFromCRL", "privilegeWithdrawn", "aACompromise"
        )
        const val SOURCE_OCSP = "OCSP"
        const val SOURCE_CRL = "CRL"
        const val SOURCE_DSS = "embedded DSS"
        const val SOURCE_CMS = "embedded CMS revocation attribute"
        const val SOURCE_CACHE = "Revocation_Cache"
        private const val HTTP_OK = 200
        private const val OCSP_LIMIT = 1 shl 20
        private const val CRL_LIMIT = 4 shl 20
        private const val CLOCK_SKEW_MILLIS = 300_000L

        fun ocspUrls(certificate: X509Certificate): List<String> = runCatching {
            val extensions = JcaX509CertificateHolder(certificate).extensions ?: return emptyList()
            val access = AuthorityInformationAccess.fromExtensions(extensions) ?: return emptyList()
            access.accessDescriptions
                .filter { it.accessMethod == AccessDescription.id_ad_ocsp }
                .mapNotNull { uriOf(it.accessLocation) }
        }.getOrDefault(emptyList())

        fun crlUrls(certificate: X509Certificate): List<String> = runCatching {
            val extensions = JcaX509CertificateHolder(certificate).extensions ?: return emptyList()
            val points = CRLDistPoint.fromExtensions(extensions) ?: return emptyList()
            points.distributionPoints.flatMap { point ->
                val name = point.distributionPoint
                if (name == null || name.type != DistributionPointName.FULL_NAME) {
                    emptyList()
                } else {
                    GeneralNames.getInstance(name.name).names.mapNotNull { uriOf(it) }
                }
            }
        }.getOrDefault(emptyList())

        private fun uriOf(name: GeneralName): String? =
            if (name.tagNo == GeneralName.uniformResourceIdentifier) {
                (name.name as ASN1String).string.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            } else {
                null
            }
    }
}
