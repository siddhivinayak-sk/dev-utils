package com.sk.devutils.util.pdf

import com.sk.devutils.util.http.CoreRequest
import com.sk.devutils.util.http.HttpClientCore
import com.sk.devutils.util.http.HttpCoreException
import com.sk.devutils.util.http.HttpSafetyHook
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSObject
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TSPException
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponse
import org.bouncycastle.tsp.TimeStampToken
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpRequest
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date

object PdfTimestamping {
    private const val NONCE_BITS = 64
    private const val MAX_RESPONSE = 1 shl 20
    private const val HTTP_OK = 200

    fun fetch(http: HttpClientCore, hook: HttpSafetyHook, url: String, data: ByteArray, timeoutSeconds: Int): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        val tsRequest = TimeStampRequestGenerator().also { it.setCertReq(true) }
            .generate(TSPAlgorithms.SHA256, digest, BigInteger(NONCE_BITS, SecureRandom()))
        try {
            val response = http.fetch(
                CoreRequest(
                    URI(url), "POST",
                    mapOf("Content-Type" to "application/timestamp-query", "Accept" to "application/timestamp-reply"),
                    HttpRequest.BodyPublishers.ofByteArray(tsRequest.encoded)
                ),
                hook
            )
            if (response.response.status != HTTP_OK) {
                throw IOException("Timestamp authority answered HTTP ${response.response.status}")
            }
            if (response.body.size > MAX_RESPONSE) throw IOException("Timestamp response is too large")
            val parsed = TimeStampResponse(response.body)
            parsed.validate(tsRequest)
            val token = parsed.timeStampToken ?: throw IOException("Timestamp authority returned no token: ${parsed.statusString}")
            return token.encoded
        } catch (e: HttpCoreException) {
            if (e.kind == HttpCoreException.Kind.TIMEOUT) {
                throw IOException("Timestamp authority did not answer within $timeoutSeconds seconds", e)
            }
            throw IOException("Timestamp request failed: ${e.message}", e)
        } catch (e: TSPException) {
            throw IOException("Timestamp response is invalid: ${e.message}", e)
        }
    }

    fun chainOf(token: ByteArray): List<X509Certificate> {
        val parsed = TimeStampToken(CMSSignedData(token))
        val converter = JcaX509CertificateConverter()
        val pool = parsed.certificates.getMatches(null).map { converter.getCertificate(it) }
        val signer = signerHolder(parsed)?.let { converter.getCertificate(it) } ?: return emptyList()
        val chain = mutableListOf(signer)
        while (chain.size <= pool.size) {
            val current = chain.last()
            if (current.issuerX500Principal == current.subjectX500Principal) break
            chain += pool.firstOrNull { it.subjectX500Principal == current.issuerX500Principal && it !in chain } ?: break
        }
        return chain
    }
}

@Suppress("UNCHECKED_CAST")
internal fun signerHolder(token: TimeStampToken): X509CertificateHolder? =
    token.certificates.getMatches(token.sid as org.bouncycastle.util.Selector<X509CertificateHolder>).firstOrNull()

class DocumentTimestamp(val valid: Boolean, val time: Date?, val end: Int, val note: String?)

object PdfDss {
    private val DSS = COSName.getPDFName("DSS")
    private val CERTS = COSName.getPDFName("Certs")
    private val OCSPS = COSName.getPDFName("OCSPs")
    private val CRLS = COSName.getPDFName("CRLs")
    private val VRI = COSName.getPDFName("VRI")
    private val DOC_TIMESTAMP = COSName.getPDFName("DocTimeStamp")
    const val RFC3161 = "ETSI.RFC3161"
    private const val DOC_TIMESTAMP_SIZE = 32768

    fun present(document: PDDocument): Boolean = document.documentCatalog.cosObject.getDictionaryObject(DSS) is COSDictionary

    fun read(document: PDDocument): ValidationData {
        val dss = document.documentCatalog.cosObject.getDictionaryObject(DSS) as? COSDictionary ?: return ValidationData.EMPTY
        return ValidationData(streams(dss, CERTS), streams(dss, OCSPS), streams(dss, CRLS))
    }

    fun vriKey(contents: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(contents).joinToString("") { "%02X".format(it) }

    fun append(pdf: ByteArray, data: ValidationData, perSignature: Map<String, ValidationData>): ByteArray {
        Loader.loadPDF(pdf).use { document ->
            val catalog = document.documentCatalog.cosObject
            val dss = catalog.getDictionaryObject(DSS) as? COSDictionary ?: COSDictionary()
            catalog.setItem(DSS, dss)
            catalog.isNeedToBeUpdated = true
            dss.isNeedToBeUpdated = true
            val created = HashMap<String, COSStream>()
            fun streamFor(kind: COSName, bytes: ByteArray): COSStream {
                val array = array(dss, kind)
                existing(array, bytes)?.let { return it }
                return created.getOrPut(kind.name + MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }) {
                    val stream = PDStream(document, ByteArrayInputStream(bytes), COSName.FLATE_DECODE).cosObject
                    stream.isNeedToBeUpdated = true
                    array.add(stream)
                    stream
                }
            }
            data.certificates.forEach { streamFor(CERTS, it) }
            data.ocsps.forEach { streamFor(OCSPS, it) }
            data.crls.forEach { streamFor(CRLS, it) }
            if (perSignature.isNotEmpty()) {
                val vri = dss.getDictionaryObject(VRI) as? COSDictionary ?: COSDictionary().also { dss.setItem(VRI, it) }
                vri.isNeedToBeUpdated = true
                perSignature.forEach { (key, entryData) ->
                    val name = COSName.getPDFName(key)
                    if (vri.containsKey(name)) return@forEach
                    val entry = COSDictionary()
                    entry.isNeedToBeUpdated = true
                    listOf(CERTS to entryData.certificates, OCSPS to entryData.ocsps, CRLS to entryData.crls).forEach { (kind, items) ->
                        if (items.isNotEmpty()) {
                            val list = COSArray()
                            list.isNeedToBeUpdated = true
                            items.forEach { list.add(streamFor(kind, it)) }
                            entry.setItem(kind, list)
                        }
                    }
                    vri.setItem(name, entry)
                }
            }
            val out = ByteArrayOutputStream()
            document.saveIncremental(out)
            return out.toByteArray()
        }
    }

    fun addDocumentTimestamp(pdf: ByteArray, fetchToken: (ByteArray) -> ByteArray): ByteArray {
        Loader.loadPDF(pdf).use { document ->
            val signature = PDSignature()
            signature.setType(DOC_TIMESTAMP)
            signature.setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
            signature.setSubFilter(COSName.getPDFName(RFC3161))
            val out = ByteArrayOutputStream()
            SignatureOptions().use { options ->
                options.preferredSignatureSize = DOC_TIMESTAMP_SIZE
                document.addSignature(signature, SignatureInterface { content -> fetchToken(content.readAllBytes()) }, options)
                document.saveIncremental(out)
            }
            return out.toByteArray()
        }
    }

    fun signatureKeys(pdf: ByteArray): Map<String, String> =
        Loader.loadPDF(pdf).use { document ->
            document.signatureFields.mapNotNull { field ->
                val signature = field.signature ?: return@mapNotNull null
                if (signature.subFilter == RFC3161) return@mapNotNull null
                runCatching { (field.partialName.orEmpty() to vriKey(signature.getContents(pdf))) }.getOrNull()
            }.toMap()
        }

    fun inspectTimestamp(signature: PDSignature, bytes: ByteArray): DocumentTimestamp {
        val range = signature.byteRange ?: IntArray(0)
        val sound = range.size == 4 && range[0] == 0 && range[1] >= 0 && range[2] >= range[1] && range[3] >= 0 &&
            range[2].toLong() + range[3] <= bytes.size
        if (!sound) return DocumentTimestamp(false, null, 0, "byte range is invalid")
        val end = range[2] + range[3]
        return try {
            val token = TimeStampToken(CMSSignedData(org.bouncycastle.asn1.cms.ContentInfo.getInstance(org.bouncycastle.asn1.ASN1InputStream(signature.getContents(bytes)).use { it.readObject() })))
            val info = token.timeStampInfo
            val calculator = JcaDigestCalculatorProviderBuilder().build().get(AlgorithmIdentifier(info.messageImprintAlgOID))
            calculator.outputStream.write(signature.getSignedContent(bytes))
            if (!calculator.digest.contentEquals(info.messageImprintDigest)) {
                return DocumentTimestamp(false, info.genTime, end, "timestamp does not match the covered bytes")
            }
            val holder: X509CertificateHolder = signerHolder(token)
                ?: return DocumentTimestamp(false, info.genTime, end, "timestamp authority certificate is not embedded")
            token.validate(JcaSimpleSignerInfoVerifierBuilder().build(holder))
            DocumentTimestamp(true, info.genTime, end, null)
        } catch (e: Exception) {
            DocumentTimestamp(false, null, end, "timestamp unreadable: ${e.message}")
        }
    }

    private fun array(dss: COSDictionary, kind: COSName): COSArray {
        val existing = dss.getDictionaryObject(kind) as? COSArray
        val array = existing ?: COSArray().also { dss.setItem(kind, it) }
        array.isNeedToBeUpdated = true
        return array
    }

    private fun existing(array: COSArray, bytes: ByteArray): COSStream? {
        for (i in 0 until array.size()) {
            val item = array.getObject(i) as? COSStream ?: continue
            if (runCatching { item.createInputStream().use { it.readAllBytes() } }.getOrNull()?.contentEquals(bytes) == true) return item
        }
        return null
    }

    private fun streams(dss: COSDictionary, kind: COSName): List<ByteArray> {
        val array = dss.getDictionaryObject(kind) as? COSArray ?: return emptyList()
        return (0 until array.size()).mapNotNull { i ->
            val item: COSBase? = array.getObject(i).let { if (it is COSObject) it.getObject() else it }
            (item as? COSStream)?.let { s -> runCatching { s.createInputStream().use { it.readAllBytes() } }.getOrNull() }
        }
    }
}
