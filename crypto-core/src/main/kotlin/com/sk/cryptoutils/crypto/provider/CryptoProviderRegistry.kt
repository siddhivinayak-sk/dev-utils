package com.sk.cryptoutils.crypto.provider

import java.security.Provider
import java.security.Security
import java.util.concurrent.atomic.AtomicBoolean
import org.bouncycastle.jce.provider.BouncyCastleProvider

object CryptoProviderRegistry {

    const val providerName: String = BouncyCastleProvider.PROVIDER_NAME

    private val registered = AtomicBoolean(false)

    fun ensureRegistered() {
        if (registered.compareAndSet(false, true)) {
            if (Security.getProvider(providerName) == null) {
                Security.addProvider(BouncyCastleProvider())
            }
        }
    }

    fun provider(): Provider {
        ensureRegistered()
        return Security.getProvider(providerName)
            ?: throw IllegalStateException("BouncyCastle provider is not available")
    }
}
