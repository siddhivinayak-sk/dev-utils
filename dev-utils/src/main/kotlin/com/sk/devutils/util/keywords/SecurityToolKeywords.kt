package com.sk.devutils.util.keywords

internal object SecurityToolKeywords {

    val all: Map<String, List<String>> = mapOf(
        "hash-generator" to listOf("sha256", "sha512", "sha1", "md5", "sha3", "digest", "checksum", "hash text", "blake2"),
        "certificate-decoder" to listOf("x509", "x.509", "pem", "tls", "ssl", "csr", "certificate chain", "expiry", "public key", "fingerprint"),
        "jwt" to listOf("token", "bearer", "decode token", "claims", "json web token", "sign token", "hs256", "rs256", "jws", "oauth"),
        "jwt-inspector" to listOf("token", "jwt attack", "weak secret", "alg none", "audit", "vulnerability", "brute force", "bearer", "claims"),
        "hash-identifier" to listOf("identify hash", "hash type", "md5", "sha256", "bcrypt", "ntlm", "digest", "crack"),
        "magic-decoder" to listOf("auto decode", "detect encoding", "base64", "hex", "rot13", "unwrap", "deobfuscate", "cyberchef", "layers"),
        "ioc-extractor" to listOf("indicators of compromise", "ioc", "ip address", "domain", "url", "hash", "email", "threat intel", "extract"),
        "defang" to listOf("refang", "ioc", "neutralize url", "hxxp", "safe link", "obfuscate url", "threat intel", "sanitize")
    )
}
