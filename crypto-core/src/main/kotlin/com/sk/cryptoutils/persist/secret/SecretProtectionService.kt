package com.sk.cryptoutils.persist.secret

import com.sk.cryptoutils.crypto.spi.SecretMaterial

interface SecretProtectionService {
    val enabled: Boolean
    val unlocked: Boolean
    fun protect(secret: SecretMaterial): StoredSecret
    fun reveal(stored: StoredSecret): SecretMaterial
    fun enable(master: CharArray)
    fun disable(master: CharArray)
    fun changePassword(current: CharArray, next: CharArray)
    fun unlock(master: CharArray)
    fun lock()
}

fun interface BackOffSleeper {
    fun sleep(millis: Long)
}

class WrongMasterPasswordException(message: String) : RuntimeException(message)

class MasterPasswordLockedException(message: String) : RuntimeException(message)

class MasterPasswordStateException(message: String) : RuntimeException(message)
