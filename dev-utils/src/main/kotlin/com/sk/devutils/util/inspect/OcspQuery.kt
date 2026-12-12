package com.sk.devutils.util.inspect

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPException
import org.bouncycastle.cert.ocsp.OCSPReqBuilder
import org.bouncycastle.operator.OperatorCreationException
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder

internal object OcspQuery {
    private const val MAX_CERTIFICATE = 2 * 1024 * 1024
    private const val MAX_RESPONSE = 1024 * 1024
    private const val TIMEOUT_SECONDS = 15L
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER).build()

    private data class Input(val target: X509Certificate, val issuer: X509Certificate, val url: URI)

    fun validate(request: UtilityRequest): List<UtilityFinding> = try {
        input(request)
        emptyList()
    } catch (failure: IllegalArgumentException) {
        listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
    }

    fun run(request: UtilityRequest): UtilityResult {
        checkCancelled(request)
        val input = input(request)
        val (id, encoded) = try {
            val digest = JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)
            val id = CertificateID(digest, X509CertificateHolder(input.issuer.encoded), input.target.serialNumber)
            id to OCSPReqBuilder().addRequest(id).build().encoded
        } catch (failure: OperatorCreationException) {
            throw IllegalArgumentException(text("error.request"), failure)
        } catch (failure: OCSPException) {
            throw IllegalArgumentException(text("error.request"), failure)
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("error.request"), failure)
        }
        val httpRequest = HttpRequest.newBuilder(input.url).timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .header("Content-Type", "application/ocsp-request").header("Accept", "application/ocsp-response")
            .POST(HttpRequest.BodyPublishers.ofByteArray(encoded)).build()
        checkCancelled(request)
        val future = client.sendAsync(httpRequest) { LimitedSubscriber(MAX_RESPONSE) }
        val response = await(future, request)
        checkCancelled(request)
        require(response.statusCode() == 200) { text("error.http", response.statusCode().toString()) }
        val contentType = response.headers().firstValue("Content-Type").orElse("").substringBefore(';').trim()
        require(contentType.equals("application/ocsp-response", ignoreCase = true)) { text("error.contentType") }
        val verified = if (request.options[CertificateDecoderTool.OCSP_VERIFY_ISSUER] == "true") {
            OcspIssuerVerifier.verify(response.body(), input.issuer, id,
                allowDelegated = request.options[CertificateDecoderTool.OCSP_ALLOW_DELEGATED] == "true")
        } else null
        checkCancelled(request)
        val inspected = OcspResponseInspector.run(request.copy(input = response.body()), listOf(text("warning.privacy")), verified)
        return inspected.copy(details = inspected.details + ("documentType" to "OCSP_QUERY"))
    }

    private fun await(
        future: CompletableFuture<HttpResponse<ByteArray>>, request: UtilityRequest
    ): HttpResponse<ByteArray> {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        try {
            while (true) {
                checkCancelled(request)
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw TimeoutException()
                try {
                    return future.get(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) {
                    if (System.nanoTime() >= deadline) throw TimeoutException()
                }
            }
        } catch (failure: TimeoutException) {
            future.cancel(true)
            throw IllegalArgumentException(text("error.timeout"), failure)
        } catch (failure: CancellationException) {
            future.cancel(true)
            throw failure
        } catch (failure: ExecutionException) {
            throw IllegalArgumentException(text("error.network"), failure.cause ?: failure)
        } catch (failure: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw CancellationException(CertificateDecoderTool.ID)
        }
    }

    private fun input(request: UtilityRequest): Input {
        checkCancelled(request)
        require(request.options[CertificateDecoderTool.OCSP_CONFIRM] == "true") { text("error.confirm") }
        require(request.options[CertificateDecoderTool.OCSP_ALLOW_DELEGATED] != "true" ||
            request.options[CertificateDecoderTool.OCSP_VERIFY_ISSUER] == "true") { text("error.delegated") }
        val urlText = request.options[CertificateDecoderTool.OCSP_URL].orEmpty().trim()
        require(urlText.length in 1..2048) { text("error.url") }
        val url = try {
            URI(urlText)
        } catch (failure: URISyntaxException) {
            throw IllegalArgumentException(text("error.url"), failure)
        }
        require(url.scheme?.lowercase() in listOf("http", "https") && !url.host.isNullOrBlank() &&
            url.userInfo == null && url.fragment == null && (url.port == -1 || url.port in 1..65535)) { text("error.url") }
        val target = certificate(request.input, request)
        val issuerText = request.options[CertificateDecoderTool.OCSP_ISSUER].orEmpty()
        require(issuerText.length <= MAX_CERTIFICATE) { text("error.certificate") }
        val issuer = certificate(issuerText.toByteArray(Charsets.UTF_8), request.copy(charset = Charsets.UTF_8))
        require(target.issuerX500Principal == issuer.subjectX500Principal) { text("error.issuer") }
        try {
            target.verify(issuer.publicKey)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException(text("error.issuer"), failure)
        }
        return Input(target, issuer, url)
    }

    private fun certificate(input: ByteArray, request: UtilityRequest): X509Certificate {
        require(input.isNotEmpty() && input.size <= MAX_CERTIFICATE) { text("error.certificate") }
        val der = if (input[0] == 0x30.toByte()) input else {
            val pem = try {
                request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(input)).toString().trim()
            } catch (failure: CharacterCodingException) {
                throw IllegalArgumentException(text("error.certificate"), failure)
            }
            val begin = "-----BEGIN CERTIFICATE-----"
            val end = "-----END CERTIFICATE-----"
            require(pem.startsWith(begin) && pem.endsWith(end)) { text("error.certificate") }
            val body = pem.substring(begin.length, pem.length - end.length)
            require(body.isNotBlank() && body.all {
                it.isWhitespace() || it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '='
            }) { text("error.certificate") }
            try {
                Base64.getDecoder().decode(body.filterNot { it.isWhitespace() })
            } catch (failure: IllegalArgumentException) {
                throw IllegalArgumentException(text("error.certificate"), failure)
            }
        }
        return try {
            require(ASN1Primitive.fromByteArray(der).getEncoded(ASN1Encoding.DER).contentEquals(der)) { text("error.certificate") }
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        } catch (failure: IOException) {
            throw IllegalArgumentException(text("error.certificate"), failure)
        } catch (failure: GeneralSecurityException) {
            throw IllegalArgumentException(text("error.certificate"), failure)
        }
    }

    private class LimitedSubscriber(private val limit: Int) : HttpResponse.BodySubscriber<ByteArray> {
        private val body = CompletableFuture<ByteArray>()
        private val output = ByteArrayOutputStream()
        private lateinit var subscription: Flow.Subscription

        override fun getBody(): CompletionStage<ByteArray> = body
        override fun onSubscribe(subscription: Flow.Subscription) {
            this.subscription = subscription
            subscription.request(1)
        }
        override fun onNext(items: List<ByteBuffer>) {
            for (item in items) {
                if (item.remaining() > limit - output.size()) {
                    subscription.cancel()
                    body.completeExceptionally(IllegalArgumentException(text("error.size")))
                    return
                }
                val bytes = ByteArray(item.remaining())
                item.get(bytes)
                output.write(bytes)
            }
            subscription.request(1)
        }
        override fun onError(error: Throwable) {
            body.completeExceptionally(error)
        }
        override fun onComplete() {
            body.complete(output.toByteArray())
        }
    }

    private fun checkCancelled(request: UtilityRequest) {
        if (request.cancellation.cancelled) throw CancellationException(CertificateDecoderTool.ID)
    }

    private fun text(key: String, vararg args: String) = Messages.text("utility.certificate-decoder.ocsp.query.$key", *args)
}
