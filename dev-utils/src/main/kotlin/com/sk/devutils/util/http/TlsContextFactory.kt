package com.sk.devutils.util.http

import java.net.Socket
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

object TlsContextFactory {
    fun build(tls: TlsOptions): SSLContext? {
        if (tls.trustStore == null && tls.clientCertificate == null && !tls.trustAll) return null
        val keyManagers = tls.clientCertificate?.let { store ->
            val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            factory.init(store, tls.clientCertificatePassword ?: CharArray(0))
            factory.keyManagers
        }
        val trustManagers: Array<TrustManager>? = when {
            tls.trustAll -> arrayOf(TrustAllManager)
            tls.trustStore != null -> {
                val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                factory.init(tls.trustStore)
                factory.trustManagers
            }
            else -> null
        }
        val context = SSLContext.getInstance("TLS")
        context.init(keyManagers, trustManagers, null)
        return context
    }

    private object TrustAllManager : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
