package com.sk.devutils.util.keywords

internal object CryptoToolKeywords {

    val all: Map<String, List<String>> = mapOf(
        "crypto.hash" to listOf("sha256", "sha512", "sha3", "md5", "blake2", "digest", "checksum", "message digest"),
        "crypto.mac" to listOf("hmac", "cmac", "poly1305", "authentication code", "sign", "verify", "hmacsha256", "kmac"),
        "crypto.password-hash" to listOf("bcrypt", "argon2", "scrypt", "pbkdf2", "password", "salt", "verify password", "hash password"),
        "crypto.kdf" to listOf("hkdf", "pbkdf2", "scrypt", "argon2", "derive key", "key stretching", "salt", "password based"),
        "crypto.symmetric" to listOf("aes", "gcm", "cbc", "ctr", "chacha20", "encrypt", "decrypt", "cipher", "aead", "3des"),
        "crypto.asymmetric" to listOf("rsa", "oaep", "encrypt", "decrypt", "public key", "private key", "pkcs1", "elgamal"),
        "crypto.key-agreement" to listOf("ecdh", "x25519", "x448", "diffie-hellman", "dh", "shared secret", "key exchange"),
        "crypto.key-encapsulation" to listOf("kem", "ml-kem", "kyber", "post-quantum", "encapsulate", "decapsulate", "shared secret"),
        "crypto.signature" to listOf("rsa", "ecdsa", "ed25519", "eddsa", "ml-dsa", "dsa", "sign", "verify", "pss"),
        "crypto.jwe" to listOf("json web encryption", "encrypt token", "decrypt token", "a128gcm", "rsa-oaep", "jose", "token"),
        "crypto.jws" to listOf("json web signature", "sign token", "verify token", "hs256", "rs256", "es256", "eddsa", "jose"),
        "crypto.jwt" to listOf("json web token", "token", "claims", "bearer", "sign token", "validate token", "hs256", "rs256"),
        "crypto.jwk" to listOf("json web key", "jwks", "key set", "pem to jwk", "convert key", "public key", "thumbprint", "pkcs8", "pkcs#8", "rsa key check", "rsa private key consistency", "ec key check", "ec private key consistency", "dsa key check", "dsa private key consistency"),
        "crypto.jose-decode" to listOf("decode token", "jws", "jwe", "jwt", "token", "header", "payload", "no key"),
        "crypto.encoding" to listOf("hex", "base32", "base58", "base64", "base85", "ascii85", "quoted-printable", "uuencode", "encode", "decode"),
        "crypto.random" to listOf("random bytes", "csprng", "secure random", "entropy", "key material", "nonce", "iv", "random key"),
        "crypto.keygen" to listOf("generate key", "aes", "rsa", "ecdsa", "ed25519", "x25519", "ml-kem", "ml-dsa", "pem", "jwk", "key pair", "genpkey", "certificate signing request", "csr generator", "self-signed certificate")
    )
}
