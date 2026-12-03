package com.sk.devutils.live

import com.sk.devutils.util.http.HttpClientSettings
import com.sk.devutils.util.http.capture.InterceptionCa
import com.sk.devutils.util.http.oauth.OAuthTokenVault
import java.io.IOException
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext

internal class MemoryVault : OAuthTokenVault {
    private val values = ConcurrentHashMap<String, String>()

    override fun write(key: String, sealedJson: String) {
        values[key] = sealedJson
    }

    override fun read(key: String): String? = values[key]

    override fun delete(key: String) {
        values.remove(key)
    }
}

internal class CurlResult(val exitCode: Int, val stdout: String, val stderr: String)

internal object LiveSupport {
    private const val CURL_TIMEOUT_SECONDS = 40L
    private const val CURL_EXECUTABLE = "curl.exe"
    private const val USER_AGENT = "DevUtils-live-verification/1.1 (+read-only checks)"
    private val REVOCATION_FALLBACKS = listOf(listOf("--ssl-revoke-best-effort"), listOf("--ssl-no-revoke"))

    fun newCa(directory: Path, name: String): InterceptionCa =
        InterceptionCa(directory.resolve(name), MemoryVault(), hostName = { "live-check" }).also { it.generate(true) }

    fun trustStoreOf(vararg certificates: X509Certificate): KeyStore {
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        certificates.forEachIndexed { index, certificate -> store.setCertificateEntry("ca$index", certificate) }
        return store
    }

    fun sslContextTrusting(vararg certificates: X509Certificate): SSLContext =
        HttpClientSettings.sslContextFor(trustStoreOf(*certificates))

    fun report(topic: String, message: String) = println("[live] $topic: $message")

    fun curlAvailable(): Boolean = try {
        curl("--version").exitCode == 0
    } catch (_: IOException) {
        false
    }

    fun curlThroughProxy(proxyUrl: String, caFile: Path, url: String): Pair<CurlResult, List<String>> {
        fun run(extra: List<String>) =
            curl("-sS", "-x", proxyUrl, "--cacert", caFile.toString(), "-A", USER_AGENT, *extra.toTypedArray(), url)
        var flags = emptyList<String>()
        var result = run(flags)
        for (candidate in REVOCATION_FALLBACKS) {
            if (result.exitCode == 0) break
            flags = candidate
            result = run(flags)
        }
        return result to flags
    }

    fun curl(vararg arguments: String): CurlResult {
        val process = ProcessBuilder(listOf(CURL_EXECUTABLE) + arguments).start()
        val stdout = process.inputStream.readAllBytes()
        val stderr = process.errorStream.readAllBytes()
        if (!process.waitFor(CURL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("curl did not finish within $CURL_TIMEOUT_SECONDS seconds")
        }
        return CurlResult(process.exitValue(), String(stdout), String(stderr))
    }
}
