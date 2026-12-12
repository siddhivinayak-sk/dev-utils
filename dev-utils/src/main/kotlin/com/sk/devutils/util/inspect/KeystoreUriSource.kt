package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.i18n.Messages
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

internal object KeystoreUriSource {
    private const val MAX_URI_CHARS = 2048
    private const val CONNECT_TIMEOUT_MILLIS = 5000
    private const val READ_TIMEOUT_MILLIS = 15000
    private const val MAX_BYTES = 16_000_000
    private const val BUFFER_SIZE = 8192

    fun validate(input: ByteArray, charset: Charset) {
        parse(input, charset)
    }

    fun read(input: ByteArray, charset: Charset, cancellation: CancellationToken): ByteArray {
        val uri = parse(input, charset)
        checkCancelled(cancellation)
        val connection = uri.toURL().openConnection()
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        val http = connection as? HttpURLConnection
        try {
            if (http != null) {
                http.instanceFollowRedirects = false
                http.requestMethod = "GET"
                val status = http.responseCode
                require(status == HttpURLConnection.HTTP_OK) { text("error.uriStatus", status) }
            }
            connection.getInputStream().use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    checkCancelled(cancellation)
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(count <= MAX_BYTES - output.size()) { text("error.size") }
                    output.write(buffer, 0, count)
                }
                require(output.size() > 0) { text("error.empty") }
                return output.toByteArray()
            }
        } catch (failure: IOException) {
            throw IOException(text("error.uriRead", failure.message ?: failure.javaClass.simpleName), failure)
        } catch (failure: IllegalArgumentException) {
            throw failure
        } finally {
            http?.disconnect()
        }
    }

    private fun parse(input: ByteArray, charset: Charset): URI {
        require(input.isNotEmpty() && input.size <= MAX_URI_CHARS * 4) { text("error.uri") }
        val value = try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(input)).toString().trim()
        } catch (failure: CharacterCodingException) {
            throw IllegalArgumentException(text("error.uri"), failure)
        }
        require(value.isNotEmpty() && value.length <= MAX_URI_CHARS) { text("error.uri") }
        val uri = try {
            URI(value)
        } catch (failure: URISyntaxException) {
            throw IllegalArgumentException(text("error.uri"), failure)
        }
        val scheme = uri.scheme?.lowercase()
        require(uri.isAbsolute && uri.userInfo == null && uri.fragment == null && when (scheme) {
            "file" -> uri.host == null && (uri.authority == null || uri.authority.isEmpty())
            "http", "https" -> !uri.host.isNullOrBlank() && (uri.port == -1 || uri.port in 1..65535)
            else -> false
        }) { text("error.uri") }
        return uri
    }

    private fun checkCancelled(cancellation: CancellationToken) {
        if (cancellation.cancelled) throw CancellationException("Keystore URI inspection cancelled")
    }

    private fun text(key: String, vararg args: Any) = Messages.text("utility.keystore.$key", *args)
}
