package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.pkcs.CRLBag
import org.bouncycastle.asn1.pkcs.CertBag
import org.bouncycastle.asn1.pkcs.EncryptedData
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.pkcs.SafeBag
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.pkcs.PKCS12PfxPdu
import org.bouncycastle.pkcs.PKCS12SafeBag
import org.bouncycastle.pkcs.PKCS12SafeBagFactory
import org.bouncycastle.pkcs.PKCS12SecretBag
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo
import org.bouncycastle.pkcs.PKCSException
import org.bouncycastle.pkcs.jcajce.JcePKCS12MacCalculatorBuilderProvider
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEInputDecryptorProviderBuilder
import tools.jackson.databind.json.JsonMapper

internal object Pkcs12BagInspector {
    private const val MAX_CONTENTS = 64
    private const val MAX_BAGS = 2048
    private const val MAX_DEPTH = 8
    private val mapper = JsonMapper.builder().build()

    fun inspect(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val pfx = try {
            ASN1InputStream(ByteArrayInputStream(request.input)).use { input ->
                val first = requireNotNull(input.readObject()) { text("error.open") }
                require(input.readObject() == null) { text("error.open") }
                PKCS12PfxPdu(Pfx.getInstance(first))
            }
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("error.open"), failure)
        }
        val password = request.options[KeystoreTool.PASSWORD].orEmpty().toCharArray()
        try {
            val provider = CryptoProviderRegistry.provider()
            val authenticatedType = pfx.toASN1Structure().authSafe.contentType
            require(authenticatedType == PKCSObjectIdentifiers.data) { text("error.bagContent", authenticatedType.id) }
            val mac = pfx.hasMac()
            if (mac) {
                val calculator = JcePKCS12MacCalculatorBuilderProvider().setProvider(provider)
                require(pfx.isMacValid(calculator, password)) { text("error.open") }
            }
            val infos = pfx.contentInfos
            require(infos.size <= MAX_CONTENTS) { text("error.bagLimit") }
            val decryptor = JcePKCSPBEInputDecryptorProviderBuilder().setProvider(provider).build(password)
            val count = intArrayOf(0)
            val includePem = request.options[KeystoreTool.INCLUDE_PEM] == "true"
            val contents = infos.map { info ->
                checkCancelled(request)
                val encrypted = info.contentType == PKCSObjectIdentifiers.encryptedData
                val factory = when (info.contentType) {
                    PKCSObjectIdentifiers.data -> PKCS12SafeBagFactory(info)
                    PKCSObjectIdentifiers.encryptedData -> PKCS12SafeBagFactory(info, decryptor)
                    else -> throw IllegalArgumentException(text("error.bagContent", info.contentType.id))
                }
                mapOf(
                    "encrypted" to encrypted,
                    "encryptionOid" to if (encrypted) EncryptedData.getInstance(info.content).encryptionAlgorithm.algorithm.id else null,
                    "bags" to factory.safeBags.map { bag(it, 0, count, includePem, request) }
                )
            }
            val json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                mapOf("macVerified" to mac, "macAlgorithmOid" to pfx.macAlgorithmID?.algorithm?.id, "contents" to contents)
            )
            val bytes = request.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(json))
            val warnings = mutableListOf(text("warning.bags"))
            if (!mac) warnings += text("warning.bagsNoMac")
            return UtilityResult(
                ByteArray(bytes.remaining()).also { bytes.get(it) }, SyntaxStyle.JSON,
                mapOf("bags" to count[0].toString(), "macVerified" to mac.toString()), warnings,
                PreviewModel.KeyValueTable(listOf(text("row.entries") to count[0].toString()))
            )
        } catch (failure: PKCSException) {
            throw IllegalArgumentException(text("error.open"), failure)
        } finally {
            password.fill('\u0000')
        }
    }

    private fun bag(
        bag: PKCS12SafeBag, depth: Int, count: IntArray, includePem: Boolean, request: UtilityRequest
    ): Map<String, Any?> {
        checkCancelled(request)
        require(depth <= MAX_DEPTH && ++count[0] <= MAX_BAGS) { text("error.bagLimit") }
        val attributes = bag.attributes.orEmpty()
        val names = attributes.filter { it.attrType == PKCS12SafeBag.friendlyNameAttribute }
        require(names.size <= 1 && names.all { it.attrValues.size() == 1 }) { text("error.bagAttributes") }
        val name = names.singleOrNull()?.let {
            (it.attrValues.getObjectAt(0) as? ASN1String)?.string ?: throw IllegalArgumentException(text("error.bagAttributes"))
        }
        val result = linkedMapOf<String, Any?>(
            "oid" to bag.type.id,
            "friendlyName" to name,
            "attributeOids" to attributes.map { it.attrType.id }
        )
        when (bag.type) {
            PKCSObjectIdentifiers.keyBag -> {
                result["type"] = "privateKey"
                result["algorithmOid"] = (bag.bagValue as PrivateKeyInfo).privateKeyAlgorithm.algorithm.id
            }
            PKCSObjectIdentifiers.pkcs8ShroudedKeyBag -> {
                result["type"] = "encryptedPrivateKey"
                result["encryptionOid"] = (bag.bagValue as PKCS8EncryptedPrivateKeyInfo).encryptionAlgorithm.algorithm.id
            }
            PKCSObjectIdentifiers.secretBag -> {
                result["type"] = "secret"
                result["secretTypeOid"] = (bag.bagValue as PKCS12SecretBag).secretTypeId.id
            }
            PKCSObjectIdentifiers.certBag -> {
                val certBag = CertBag.getInstance(bag.toASN1Structure().bagValue)
                result["type"] = "certificate"
                result["certificateTypeOid"] = certBag.certId.id
                if (certBag.certId == PKCSObjectIdentifiers.x509Certificate) {
                    val cert = bag.bagValue as X509CertificateHolder
                    result["subject"] = cert.subject.toString()
                    result["issuer"] = cert.issuer.toString()
                    result["serial"] = cert.serialNumber.toString(16)
                    result["notBefore"] = cert.notBefore.toInstant().toString()
                    result["notAfter"] = cert.notAfter.toInstant().toString()
                    result["sha256"] = fingerprint(cert.encoded)
                    if (includePem) result["pem"] = pem("CERTIFICATE", cert.encoded)
                }
            }
            PKCSObjectIdentifiers.crlBag -> {
                val crlBag = CRLBag.getInstance(bag.toASN1Structure().bagValue)
                result["type"] = "crl"
                result["crlTypeOid"] = crlBag.crlId.id
                if (crlBag.crlId == PKCSObjectIdentifiers.x509Crl) {
                    val crl = bag.bagValue as X509CRLHolder
                    result["issuer"] = crl.issuer.toString()
                    result["thisUpdate"] = crl.thisUpdate.toInstant().toString()
                    result["nextUpdate"] = crl.nextUpdate?.toInstant()?.toString()
                    val entries = crl.toASN1Structure().revokedCertificateEnumeration
                    var revoked = 0
                    while (entries.hasMoreElements()) {
                        if (revoked % 256 == 0) checkCancelled(request)
                        entries.nextElement()
                        revoked++
                    }
                    result["revokedEntries"] = revoked
                    result["sha256"] = fingerprint(crl.encoded)
                    if (includePem) result["pem"] = pem("X509 CRL", crl.encoded)
                }
            }
            PKCSObjectIdentifiers.safeContentsBag -> {
                result["type"] = "safeContents"
                val children = ASN1Sequence.getInstance(bag.toASN1Structure().bagValue)
                require(children.size() <= MAX_BAGS - count[0]) { text("error.bagLimit") }
                result["bags"] = (0 until children.size()).map {
                    bag(PKCS12SafeBag(SafeBag.getInstance(children.getObjectAt(it))), depth + 1, count, includePem, request)
                }
            }
            else -> result["type"] = "unknown"
        }
        return result
    }

    private fun fingerprint(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun pem(label: String, bytes: ByteArray): String =
        "-----BEGIN $label-----\n${Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(bytes)}\n-----END $label-----\n"

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(KeystoreTool.ID)
    }

    private fun text(key: String, vararg args: Any) = Messages.text("utility.keystore.$key", *args)
}
