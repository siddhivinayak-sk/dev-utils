package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.network.IpAddress
import com.sk.devutils.util.spi.UtilityRequest
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.IDN
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.cert.X509Certificate
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal object RemoteTlsCertificates {
    private const val TIMEOUT_MILLIS = 5000
    private const val MAX_INPUT_BYTES = 1024
    private const val MAX_CHAIN_BYTES = 4 * 1024 * 1024
    private const val MAX_CERTIFICATES = 64
    private val domainLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

    data class Endpoint(val host: String, val port: Int)

    fun endpoint(request: UtilityRequest): Endpoint {
        require(request.input.size <= MAX_INPUT_BYTES) { text("error.endpoint") }
        val input = try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString().trim()
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.endpoint"), failure)
        }
        val ipv6 = input.startsWith("[")
        val delimiter = if (ipv6) input.indexOf("]:").let { if (it < 0) -1 else it + 1 } else input.lastIndexOf(':')
        require(delimiter > 0) { text("error.endpoint") }
        val rawHost = if (ipv6) input.substring(1, delimiter - 1) else input.substring(0, delimiter)
        val portText = input.substring(delimiter + 1)
        require(portText.isNotEmpty() && portText.all { it in '0'..'9' }) { text("error.endpoint") }
        val port = portText.toIntOrNull()
        require(port != null && port in 1..65535) { text("error.endpoint") }
        val host = try {
            if (ipv6) {
                val parsed = IpAddress.parse(rawHost)
                require(parsed.bits == 128)
                parsed.format()
            } else {
                val ascii = IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES)
                require(ascii.length in 1..253 && ascii.split('.').all { domainLabel.matches(it) })
                if (ascii.all { it.isDigit() || it == '.' }) require(IpAddress.parse(ascii).bits == 32)
                ascii
            }
        } catch (invalid: IllegalArgumentException) {
            throw IllegalArgumentException(text("error.endpoint"), invalid)
        }
        return Endpoint(host, port)
    }

    fun fetch(endpoint: Endpoint, request: UtilityRequest): ByteArray {
        checkCancelled(request)
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<X509TrustManager>(InspectionTrustManager), null)
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(endpoint.host, endpoint.port), TIMEOUT_MILLIS)
                checkCancelled(request)
                val tls = context.socketFactory.createSocket(socket, endpoint.host, endpoint.port, true) as SSLSocket
                tls.use {
                    it.soTimeout = TIMEOUT_MILLIS
                    it.startHandshake()
                    checkCancelled(request)
                    val certificates = it.session.peerCertificates
                    require(certificates.isNotEmpty() && certificates.size <= MAX_CERTIFICATES) { text("error.chain") }
                    val result = ByteArrayOutputStream()
                    certificates.forEach { certificate ->
                        checkCancelled(request)
                        require(certificate is X509Certificate) { text("error.chain") }
                        val encoded = certificate.encoded
                        require(encoded.size <= MAX_CHAIN_BYTES - result.size()) { text("error.chain") }
                        result.write(encoded)
                    }
                    return result.toByteArray()
                }
            }
        } catch (failure: IOException) {
            throw IOException(text("error.connection", failure.message ?: failure.javaClass.simpleName), failure)
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.certificate-decoder.remote.$key", *args)

    private object InspectionTrustManager : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
    }
}
