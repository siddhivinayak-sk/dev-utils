package com.sk.cryptoutils.crypto.spi

enum class OperationCategory {
    HASH,
    MAC,
    PASSWORD_HASH,
    KDF,
    SYMMETRIC_CIPHER,
    ASYMMETRIC_CIPHER,
    KEY_AGREEMENT,
    KEY_ENCAPSULATION,
    SIGNATURE,
    JWE,
    JWS,
    JWT,
    ENCODING,
    RANDOM,
    HASH_ID,
    JWT_ANALYSIS,
    CERTIFICATE,
    JWK,
    JOSE_DECODE
}
