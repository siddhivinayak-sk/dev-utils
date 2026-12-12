package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive

internal object KeystoreBundleCreator {
    fun create(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val keyText = try {
            Charsets.US_ASCII.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString()
        } catch (failure: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException(text("error.bundleKey"), failure)
        }
        val trimmedKey = keyText.trim()
        val label = listOf("PRIVATE KEY", "ENCRYPTED PRIVATE KEY")
            .firstOrNull { trimmedKey.startsWith("-----BEGIN $it-----") && trimmedKey.endsWith("-----END $it-----") }
            ?: throw IllegalArgumentException(text("error.bundleKey"))
        val keyBody = trimmedKey.substring("-----BEGIN $label-----".length, trimmedKey.length - "-----END $label-----".length)
        decodeBody(keyBody, "error.bundleKey").fill(0)
        val chain = readChain(request.options.getValue(KeystoreTool.BUNDLE_CHAIN), request)
        val inputPassword = request.options[KeystoreTool.BUNDLE_INPUT_PASSWORD].orEmpty().toCharArray()
        val outputPassword = request.options.getValue(KeystoreTool.BUNDLE_PASSWORD).toCharArray()
        try {
            val loaded = KeyLoader().load(KeySource.Text(keyText), KeyLoadHints(password = inputPassword))
            val pair = loaded.material as? KeyMaterial.Pair ?: throw IllegalArgumentException(text("error.bundleKey"))
            val bytes = pair.privateKey.bytes
            try {
                require(MessageDigest.isEqual(pair.publicKey.encoded, chain.first().publicKey.encoded)) { text("error.bundleMismatch") }
                val privateKey = try {
                    KeyFactory.getInstance(chain.first().publicKey.algorithm).generatePrivate(PKCS8EncodedKeySpec(bytes))
                } catch (failure: GeneralSecurityException) {
                    throw IllegalArgumentException(text("error.bundleKey"), failure)
                }
                val alias = request.options.getValue(KeystoreTool.ALIAS)
                val entry = KeyStore.PrivateKeyEntry(privateKey, chain.toTypedArray())
                val store = KeyStore.getInstance(KeystoreTool.PKCS12)
                store.load(null, outputPassword)
                KeystoreMigration.withPassword(outputPassword) { store.setEntry(alias, entry, it) }
                checkCancelled(request)
                val output = ByteArrayOutputStream().also { store.store(it, outputPassword) }.toByteArray()
                val reloaded = KeyStore.getInstance(KeystoreTool.PKCS12)
                reloaded.load(ByteArrayInputStream(output), outputPassword)
                val actualAlias = reloaded.aliases().toList().single()
                val actual = KeystoreMigration.withPassword(outputPassword) { reloaded.getEntry(actualAlias, it) }
                require(KeystoreMigration.sameEntry(entry, actual)) { text("error.verify") }
                checkCancelled(request)
                return UtilityResult(output, SyntaxStyle.NONE,
                    mapOf("type" to KeystoreTool.PKCS12, "alias" to actualAlias, "certificates" to chain.size.toString()),
                    listOf(text("warning.bundle"), text("warning.trust")), null,
                    OutputKind.BINARY, "p12", "application/x-pkcs12")
            } finally {
                bytes.fill(0)
            }
        } finally {
            inputPassword.fill('\u0000')
            outputPassword.fill('\u0000')
        }
    }

    private fun readChain(pem: String, request: UtilityRequest): List<X509Certificate> {
        val certificates = mutableListOf<X509Certificate>()
        var index = 0
        val factory = CertificateFactory.getInstance("X.509")
        while (index < pem.length) {
            checkCancelled(request)
            while (index < pem.length && pem[index].isWhitespace()) index++
            if (index == pem.length) break
            val begin = "-----BEGIN CERTIFICATE-----"
            val end = "-----END CERTIFICATE-----"
            require(pem.startsWith(begin, index)) { text("error.bundleChain") }
            val bodyStart = index + begin.length
            val endIndex = pem.indexOf(end, bodyStart)
            require(endIndex >= 0) { text("error.bundleChain") }
            val der = decodeBody(pem.substring(bodyStart, endIndex), "error.bundleChain")
            val certificate = try {
                require(ASN1Primitive.fromByteArray(der).getEncoded(ASN1Encoding.DER).contentEquals(der)) { text("error.bundleChain") }
                factory.generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            } catch (failure: java.io.IOException) {
                throw IllegalArgumentException(text("error.bundleChain"), failure)
            } catch (failure: java.security.cert.CertificateException) {
                throw IllegalArgumentException(text("error.bundleChain"), failure)
            }
            certificates.add(certificate)
            require(certificates.size <= 64) { text("error.bundleChain") }
            index = endIndex + end.length
        }
        require(certificates.isNotEmpty()) { text("error.bundleChain") }
        for ((child, issuer) in certificates.zipWithNext()) {
            checkCancelled(request)
            require(child.issuerX500Principal == issuer.subjectX500Principal) { text("error.bundleChainOrder") }
            try {
                child.verify(issuer.publicKey)
            } catch (failure: GeneralSecurityException) {
                throw IllegalArgumentException(text("error.bundleChainOrder"), failure)
            }
        }
        return certificates
    }

    private fun decodeBody(body: String, error: String): ByteArray {
        require(body.isNotBlank() && body.all {
            it.isWhitespace() || it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '='
        }) { text(error) }
        return try {
            Base64.getDecoder().decode(body.filterNot { it.isWhitespace() })
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException(text(error), failure)
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(KeystoreTool.ID)
    }

    private fun text(key: String) = Messages.text("utility.${KeystoreTool.ID}.$key")
}
