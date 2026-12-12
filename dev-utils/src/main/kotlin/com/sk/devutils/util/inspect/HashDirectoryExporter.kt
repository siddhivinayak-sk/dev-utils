package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.cert.X509CRL
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.bouncycastle.asn1.ASN1BMPString
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1IA5String
import org.bouncycastle.asn1.ASN1PrintableString
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.ASN1UTF8String
import org.bouncycastle.asn1.ASN1VisibleString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.AttributeTypeAndValue
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

internal object HashDirectoryExporter {
    fun export(certificates: List<X509Certificate>, cancellation: CancellationToken, crl: X509CRL? = null): ByteArray {
        require((certificates.isNotEmpty() || crl != null) && certificates.size <= 64 &&
            certificates.sumOf { it.encoded.size.toLong() } + (crl?.encoded?.size ?: 0) <= 4L * 1024 * 1024
        ) { Messages.text("utility.certificate-decoder.invalid.hashDirectoryLimit") }
        val seen = HashSet<String>()
        val counts = HashMap<String, Int>()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for (certificate in certificates) {
                if (cancellation.cancelled) throw CancellationException("Certificate hash export cancelled")
                if (!seen.add(Base64.getEncoder().encodeToString(certificate.encoded))) continue
                val hash = subjectHash(X500Name.getInstance(certificate.subjectX500Principal.encoded))
                val index = counts.getOrDefault(hash, 0)
                counts[hash] = index + 1
                val entry = ZipEntry("$hash.$index")
                entry.time = 0
                zip.putNextEntry(entry)
                zip.write(KeystoreTool.pem(certificate).toByteArray(StandardCharsets.US_ASCII))
                zip.closeEntry()
            }
            if (crl != null) {
                if (cancellation.cancelled) throw CancellationException("CRL hash export cancelled")
                val hash = subjectHash(X500Name.getInstance(crl.issuerX500Principal.encoded))
                val writer = StringWriter()
                PemWriter(writer).use { it.writeObject(PemObject("X509 CRL", crl.encoded)) }
                val entry = ZipEntry("$hash.r0")
                entry.time = 0
                zip.putNextEntry(entry)
                zip.write(writer.toString().toByteArray(StandardCharsets.US_ASCII))
                zip.closeEntry()
            }
        }
        if (cancellation.cancelled) throw CancellationException("Certificate hash export cancelled")
        return output.toByteArray()
    }

    internal fun subjectHash(name: X500Name): String {
        val bytes = ByteArrayOutputStream()
        for (rdn in name.rdNs) {
            val entries = rdn.typesAndValues.map { attribute ->
                val value = attribute.value.toASN1Primitive()
                require(value is ASN1UTF8String || value is ASN1PrintableString || value is ASN1IA5String ||
                    value is ASN1BMPString || value is ASN1VisibleString
                ) { Messages.text("utility.certificate-decoder.invalid.hashSubjectEncoding") }
                val source = (value as ASN1String).string
                require(StandardCharsets.UTF_8.newEncoder().canEncode(source)) { Messages.text("utility.certificate-decoder.invalid.hashSubjectEncoding") }
                AttributeTypeAndValue(attribute.type, DERUTF8String(normalize(source)))
            }
            require(entries.isNotEmpty()) { Messages.text("utility.certificate-decoder.invalid.hashSubjectEncoding") }
            bytes.write(DERSet(entries.toTypedArray()).getEncoded(ASN1Encoding.DER))
        }
        val digest = MessageDigest.getInstance("SHA-1").digest(bytes.toByteArray())
        return (3 downTo 0).joinToString("") { "%02x".format(digest[it].toInt() and 0xff) }
    }

    private fun normalize(value: String): String {
        val result = StringBuilder()
        var space = false
        for (char in value) {
            if (char == ' ' || char in '\t'..'\r') {
                if (result.isNotEmpty()) space = true
            } else {
                if (space) result.append(' ')
                space = false
                result.append(if (char in 'A'..'Z') char + ('a' - 'A') else char)
            }
        }
        return result.toString()
    }
}
