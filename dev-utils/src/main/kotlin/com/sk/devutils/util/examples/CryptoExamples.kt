package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object CryptoExamples {

    private const val HMAC_SHA256_EXPECTED = "7a284e5025f32a846fa3e6957d10278eb5726dd4e0b04c8e0259defcd2cd0eb1"
    private const val MAC_MESSAGE = "The quick brown fox"
    private const val KDF_SALT_HEX = "000102030405060708090a0b0c"
    private const val KDF_INFO_HEX = "f0f1f2f3f4f5f6f7f8f9"
    private const val GCM_IV_HEX = "000102030405060708090a0b"
    private const val CBC_IV_HEX = "000102030405060708090a0b0c0d0e0f"
    private const val KW_KEY_HEX = "000102030405060708090a0b0c0d0e0f"

    val all: Map<String, List<UtilityExample>> by lazy {
        mapOf(
            examplesOf("crypto.hash") {
                add(
                    "sha256-text",
                    "hello world",
                    options = mapOf("algorithm" to "SHA-256", "inputEncoding" to "RAW", "outputEncoding" to "HEX")
                )
                add(
                    "shake128-16-bytes",
                    "hello world",
                    options = mapOf(
                        "algorithm" to "SHAKE128",
                        "inputEncoding" to "RAW",
                        "outputEncoding" to "HEX",
                        "param.outputLength" to "16"
                    )
                )
            },
            examplesOf("crypto.mac") {
                add(
                    "hmac-sha256-sign",
                    MAC_MESSAGE,
                    options = mapOf(
                        "algorithm" to "HmacSHA256",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "outputEncoding" to "HEX",
                        "key" to "secret",
                        "keyEncoding" to "RAW"
                    )
                )
                add(
                    "hmac-sha256-verify",
                    MAC_MESSAGE,
                    options = mapOf(
                        "algorithm" to "HmacSHA256",
                        "direction" to "REVERSE",
                        "inputEncoding" to "RAW",
                        "key" to "secret",
                        "keyEncoding" to "RAW",
                        "expectedValue" to HMAC_SHA256_EXPECTED,
                        "expectedEncoding" to "HEX"
                    )
                )
            },
            examplesOf("crypto.password-hash") {
                add(
                    "bcrypt-hash",
                    "correct horse battery staple",
                    options = mapOf("algorithm" to "bcrypt", "direction" to "FORWARD", "param.cost" to "4")
                )
            },
            examplesOf("crypto.kdf") {
                add(
                    "hkdf-sha256",
                    "input key material",
                    options = mapOf(
                        "algorithm" to "HKDF-SHA256",
                        "outputEncoding" to "HEX",
                        "bytesEncoding" to "HEX",
                        "param.salt" to KDF_SALT_HEX,
                        "param.info" to KDF_INFO_HEX,
                        "param.outputLength" to "32"
                    )
                )
                add(
                    "pbkdf2-sha256",
                    "correct horse battery staple",
                    options = mapOf(
                        "algorithm" to "PBKDF2-HMAC-SHA256",
                        "outputEncoding" to "HEX",
                        "bytesEncoding" to "HEX",
                        "param.salt" to "73616c7473616c74",
                        "param.iterations" to "1000",
                        "param.outputLength" to "32"
                    )
                )
            },
            examplesOf("crypto.symmetric") {
                add(
                    "aes-gcm-encrypt",
                    "Meet me at noon.",
                    options = mapOf(
                        "algorithm" to "AES/GCM",
                        "direction" to "FORWARD",
                        "inputEncoding" to "AUTO",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleSamples.AES_KEY_HEX,
                        "keyEncoding" to "HEX",
                        "bytesEncoding" to "HEX",
                        "param.iv" to GCM_IV_HEX,
                        "param.outputLayout" to "prepend",
                        "param.tagBits" to "128"
                    )
                )
                add(
                    "aes-cbc-encrypt",
                    "Meet me at noon.",
                    options = mapOf(
                        "algorithm" to "AES/CBC",
                        "direction" to "FORWARD",
                        "inputEncoding" to "AUTO",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleSamples.AES_KEY_HEX,
                        "keyEncoding" to "HEX",
                        "bytesEncoding" to "HEX",
                        "param.iv" to CBC_IV_HEX,
                        "param.padding" to "PKCS7"
                    )
                )
            },
            examplesOf("crypto.asymmetric") {
                add(
                    "rsa-oaep-encrypt",
                    "Secret message",
                    options = mapOf(
                        "algorithm" to "RSA-OAEP",
                        "direction" to "FORWARD",
                        "inputEncoding" to "AUTO",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleSamples.RSA_PUBLIC_KEY,
                        "keyEncoding" to "AUTO",
                        "param.hash" to "SHA-256",
                        "param.mgfHash" to "SHA-256"
                    )
                )
            },
            examplesOf("crypto.key-agreement") {
                add(
                    "x25519-shared-secret",
                    options = mapOf(
                        "algorithm" to "X25519",
                        "outputEncoding" to "HEX",
                        "key" to ExampleSamples.X25519_PRIVATE_KEY,
                        "keyEncoding" to "AUTO",
                        "bytesEncoding" to "BASE64",
                        "param.peerPublicKey" to ExampleSamples.X25519_PEER_PUBLIC_KEY_DER_BASE64,
                        "param.deriveKey" to "false"
                    )
                )
                add(
                    "x25519-derived-key",
                    options = mapOf(
                        "algorithm" to "X25519",
                        "outputEncoding" to "HEX",
                        "key" to ExampleSamples.X25519_PRIVATE_KEY,
                        "keyEncoding" to "AUTO",
                        "bytesEncoding" to "BASE64",
                        "param.peerPublicKey" to ExampleSamples.X25519_PEER_PUBLIC_KEY_DER_BASE64,
                        "param.deriveKey" to "true",
                        "param.hkdfHash" to "SHA-256",
                        "param.hkdfLength" to "32"
                    )
                )
            },
            examplesOf("crypto.key-encapsulation") {
                add(
                    "ml-kem-768-encapsulate",
                    options = mapOf(
                        "algorithm" to "ML-KEM-768",
                        "direction" to "FORWARD",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleKemKey.ML_KEM_768_PUBLIC_KEY,
                        "keyEncoding" to "AUTO"
                    )
                )
            },
            examplesOf("crypto.signature") {
                add(
                    "ed25519-sign",
                    ExampleSamples.SIGNED_MESSAGE,
                    options = mapOf(
                        "algorithm" to "Ed25519",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "outputEncoding" to "BASE64",
                        "key" to ExampleSamples.ED25519_PRIVATE_KEY,
                        "keyEncoding" to "AUTO"
                    )
                )
                add(
                    "ed25519-verify",
                    ExampleSamples.SIGNED_MESSAGE,
                    options = mapOf(
                        "algorithm" to "Ed25519",
                        "direction" to "REVERSE",
                        "inputEncoding" to "RAW",
                        "key" to ExampleSamples.ED25519_PUBLIC_KEY,
                        "keyEncoding" to "AUTO",
                        "expectedValue" to ExampleSamples.ED25519_SIGNATURE,
                        "expectedEncoding" to "BASE64"
                    )
                )
            },
            examplesOf("crypto.jwe") {
                add(
                    "a128kw-a128gcm-encrypt",
                    ExampleSamples.CLAIMS,
                    options = mapOf(
                        "algorithm" to "jwe",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "key" to KW_KEY_HEX,
                        "keyEncoding" to "AUTO",
                        "param.alg" to "A128KW",
                        "param.enc" to "A128GCM",
                        "param.serialization" to "COMPACT"
                    )
                )
            },
            examplesOf("crypto.jws") {
                add(
                    "hs256-sign",
                    ExampleSamples.CLAIMS,
                    options = mapOf(
                        "algorithm" to "HS256",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "key" to ExampleSamples.SECRET,
                        "keyEncoding" to "RAW",
                        "param.typ" to "JWT",
                        "param.serialization" to "COMPACT"
                    )
                )
                add(
                    "hs256-verify",
                    ExampleSamples.TOKEN,
                    options = mapOf(
                        "algorithm" to "HS256",
                        "direction" to "REVERSE",
                        "inputEncoding" to "RAW",
                        "key" to ExampleSamples.SECRET,
                        "keyEncoding" to "RAW"
                    )
                )
            },
            examplesOf("crypto.jwt") {
                add(
                    "signed-hs256",
                    ExampleSamples.CLAIMS,
                    options = mapOf(
                        "algorithm" to "jwt",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "key" to ExampleSamples.SECRET,
                        "keyEncoding" to "RAW",
                        "param.mode" to "SIGNED",
                        "param.signAlgorithm" to "HS256",
                        "param.iss" to "https://issuer.example.com",
                        "param.expMode" to "OFFSET",
                        "param.expValue" to "3600"
                    )
                )
            },
            examplesOf("crypto.jwk") {
                add(
                    "public-key-to-jwk",
                    options = mapOf(
                        "algorithm" to "jwk-convert",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleSamples.ED25519_PUBLIC_KEY,
                        "keyEncoding" to "AUTO",
                        "param.targetFormat" to "JWK",
                        "param.kid" to "sample-key"
                    )
                )
                add(
                    "jwk-thumbprint",
                    options = mapOf(
                        "algorithm" to "jwk-thumbprint",
                        "outputEncoding" to "AUTO",
                        "key" to ExampleSamples.ED25519_PUBLIC_KEY,
                        "keyEncoding" to "AUTO",
                        "param.hash" to "SHA-256"
                    )
                )
            },
            examplesOf("crypto.jose-decode") {
                add("decode-token", ExampleSamples.TOKEN, options = mapOf("algorithm" to "jose-decode"))
            },
            examplesOf("crypto.encoding") {
                add(
                    "text-to-base64",
                    "Hello, Dev Utils!",
                    options = mapOf(
                        "algorithm" to "convert",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "param.scheme" to "BASE64"
                    )
                )
                add(
                    "text-to-hex",
                    "Hello, Dev Utils!",
                    options = mapOf(
                        "algorithm" to "convert",
                        "direction" to "FORWARD",
                        "inputEncoding" to "RAW",
                        "param.scheme" to "HEX"
                    )
                )
                add("detect-encoding", "SGVsbG8sIERldiBVdGlscyE=", options = mapOf("algorithm" to "auto-detect"))
            },
            examplesOf("crypto.hash-identifier") {
                add("md5-digest", "5d41402abc4b2a76b9719d911017c592", options = mapOf("algorithm" to "hash-identifier"))
            },
            examplesOf("crypto.jwt-analyzer") {
                add("analyze-token", ExampleSamples.TOKEN, options = mapOf("algorithm" to "jwt-analyzer"))
            },
            examplesOf("crypto.certificate-viewer") {
                add(
                    "pem-certificate",
                    ExampleSamples.CERTIFICATE,
                    options = mapOf("algorithm" to "certificate-viewer", "param.format" to "AUTO")
                )
            },
            examplesOf("crypto.random") {
                add(
                    "random-bytes-hex",
                    options = mapOf("algorithm" to "random-bytes", "param.length" to "32", "param.outputEncoding" to "HEX")
                )
                add("uuid-v4", options = mapOf("algorithm" to "uuid-v4", "param.count" to "3"))
                add(
                    "password",
                    options = mapOf(
                        "algorithm" to "password",
                        "param.length" to "24",
                        "param.lowercase" to "true",
                        "param.uppercase" to "true",
                        "param.digits" to "true",
                        "param.symbols" to "true"
                    )
                )
            },
            examplesOf("crypto.keygen") {
                add("aes-256-hex", options = mapOf("keyType" to "AES_256", "symmetricFormat" to "HEX"))
                add("ed25519-pem", options = mapOf("keyType" to "ED25519", "format" to "PEM"))
                add("ed25519-csr", options = mapOf(
                    "keyType" to "ED25519", "format" to "PEM", "document" to "CSR", "subject" to "CN=example.test,O=Example"
                ))
                add("rsa-2048-jwk", options = mapOf("keyType" to "RSA_2048", "format" to "JWK", "kid" to "sample-key"))
            }
        )
    }
}
