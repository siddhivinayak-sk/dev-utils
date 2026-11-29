package com.sk.cryptoutils.crypto.provider

import java.security.SecureRandom

object SecureRandomFactory {

    private val sharedInstance: SecureRandom by lazy { createInstance() }

    fun shared(): SecureRandom = sharedInstance

    fun newInstance(): SecureRandom = createInstance()

    private fun createInstance(): SecureRandom = SecureRandom()
}
