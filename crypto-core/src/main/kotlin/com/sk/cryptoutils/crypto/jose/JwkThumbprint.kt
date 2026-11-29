package com.sk.cryptoutils.crypto.jose

import com.nimbusds.jose.jwk.JWK

enum class JwkThumbprintHash(val jcaName: String) {
    SHA_256("SHA-256"),
    SHA_384("SHA-384"),
    SHA_512("SHA-512"),
    SHA_1("SHA-1");

    companion object {
        fun fromId(id: String): JwkThumbprintHash =
            entries.firstOrNull { it.jcaName.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) }
                ?: throw IllegalArgumentException("Unsupported thumbprint hash '$id'")
    }
}

object JwkThumbprint {

    fun compute(jwk: JWK, hash: JwkThumbprintHash = JwkThumbprintHash.SHA_256): String =
        jwk.computeThumbprint(hash.jcaName).toString()
}
