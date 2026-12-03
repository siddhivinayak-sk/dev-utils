package com.sk.devutils.app

import java.awt.SplashScreen

object StartupSplash {

    fun close(): Boolean = closeWith(::nativeSplashCloser)

    internal fun closeWith(lookup: () -> (() -> Unit)?): Boolean =
        try {
            val closer = lookup()
            closer?.invoke()
            closer != null
        } catch (unavailable: UnsupportedOperationException) {
            false
        } catch (alreadyClosed: IllegalStateException) {
            false
        }

    private fun nativeSplashCloser(): (() -> Unit)? =
        SplashScreen.getSplashScreen()?.let { splash -> splash::close }
}
