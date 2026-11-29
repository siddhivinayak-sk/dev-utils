package com.sk.devutils.util.crypto
import java.security.SignatureException
class CryptoIntegrityFailure(
    val algorithmId: String,
    val details: Map<String, String>
) : SignatureException("Integrity verification failed for $algorithmId: signature or authentication tag mismatch")
class CryptoOperationCancelled(
    val algorithmId: String
) : InterruptedException("The $algorithmId operation was cancelled")
class CryptoOperationFailure(
    val algorithmId: String,
    val reason: String,
    val causeType: String?,
    val details: Map<String, String>
) : RuntimeException(reason)
