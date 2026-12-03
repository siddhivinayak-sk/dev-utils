package com.sk.devutils.util

import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWEObject
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.DirectEncrypter
import com.nimbusds.jose.crypto.MACSigner
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.app.UtilityCatalogAssembly
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A secret shared as base64url text (the JWK `k` form, for example `Vc89HYnJ…bOb6`) must work in every utility
 * that takes a key, with that utility's default key format: tokens and MACs made with the decoded bytes verify,
 * and JWEs made with them decrypt.
 */
class Base64UrlKeyAcrossUtilitiesTest {
    private val operations = OperationRegistry.createDefault()
    private val engine = ExecutionEngine(operations, 2)
    private val registry = UtilityCatalogAssembly(operations, engine).assemble()

    @AfterTest
    fun close() = engine.close()

    private fun run(id: String, input: String, options: Map<String, String>): String {
        val result = runCatching {
            registry.get(id).run(UtilityRequest(input.toByteArray(), null, options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED))
        }
        return result.fold(
            { "verdict=${it.verdict} warnings=${it.warnings} out=${String(it.output).take(300)}" },
            { "FAILED ${it.javaClass.simpleName}: ${it.message}" }
        )
    }

    private fun check(failures: MutableList<String>, name: String, outcome: String, expect: (String) -> Boolean) {
        println("[b64url] $name -> $outcome")
        if (!expect(outcome)) failures += "$name -> $outcome"
    }

    @Test
    fun `base64url secret works in every key-taking utility`() {
        val failures = mutableListOf<String>()
        val hs256 = JWSObject(JWSHeader(JWSAlgorithm.HS256), Payload(CLAIMS)).apply { sign(MACSigner(SECRET)) }.serialize()
        val jwe = { enc: EncryptionMethod ->
            JWEObject(JWEHeader(JWEAlgorithm.DIR, enc), Payload(CLAIMS)).apply { encrypt(DirectEncrypter(SecretKeySpec(SECRET, "AES"))) }.serialize()
        }
        val valid = { o: String -> !o.startsWith("FAILED") && !o.contains("valid=false") && o.contains("alice") }

        check(failures, "jwt verify HS256", run("jwt", hs256, mapOf("mode" to "VERIFY", "key" to KEY, "expectedAlgorithm" to "HS256")), valid)
        check(failures, "crypto.jws verify HS256", run("crypto.jws", hs256, mapOf("algorithm" to "HS256", "direction" to "REVERSE", "key" to KEY)), valid)
        check(failures, "crypto.jwt verify HS256", run("crypto.jwt", hs256, mapOf("algorithm" to "jwt", "direction" to "REVERSE", "key" to KEY, "param.mode" to "SIGNED", "param.signAlgorithm" to "HS256")), valid)
        check(failures, "jose-combo unwrap HS256", run("jose-combo", hs256, mapOf("mode" to "unwrap", "verificationKey" to KEY)), valid)
        for (enc in listOf(EncryptionMethod.A128CBC_HS256, EncryptionMethod.A256GCM)) {
            val token = jwe(enc)
            check(failures, "crypto.jwe decrypt dir/${enc.name}", run("crypto.jwe", token, mapOf("algorithm" to "jwe", "direction" to "REVERSE", "key" to KEY, "param.alg" to "dir", "param.enc" to enc.name)), valid)
            check(failures, "crypto.jwt decrypt dir/${enc.name}", run("crypto.jwt", token, mapOf("algorithm" to "jwt", "direction" to "REVERSE", "key" to KEY, "param.mode" to "ENCRYPTED", "param.alg" to "dir", "param.enc" to enc.name)), valid)
            check(failures, "jose-combo unwrap dir/${enc.name}", run("jose-combo", token, mapOf("mode" to "unwrap", "decryptionKey" to KEY)), valid)
        }
        check(failures, "jose-combo unwrap user token", run("jose-combo", USER_TOKEN, mapOf("mode" to "unwrap", "decryptionKey" to KEY)), { outcome ->
            !outcome.startsWith("FAILED") && !outcome.contains("must be") && !outcome.contains("Failed at stage decryption") &&
                (!outcome.contains("valid=false") || outcome.contains("The token expired")) && !outcome.endsWith("out=")
        })

        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SECRET, "HmacSHA256")) }.doFinal("hello".toByteArray())
        val macHex = mac.joinToString("") { "%02x".format(it) }
        check(failures, "crypto.mac HMAC-SHA256", run("crypto.mac", "hello", mapOf("algorithm" to "HmacSHA256", "direction" to "FORWARD", "key" to KEY, "outputEncoding" to "HEX")), { it.contains(macHex) })
        check(failures, "hash-generator HMAC base64url key", run("hash-generator", "hello", mapOf("hmac" to "true", "algorithms" to "SHA-256", "key" to KEY, "keyEncoding" to "BASE64URL")), { it.contains(macHex) })
        check(failures, "crypto.symmetric AES/GCM round trip", run("crypto.symmetric", "hello", mapOf("algorithm" to "AES/GCM", "direction" to "FORWARD", "key" to KEY)), { !it.startsWith("FAILED") })

        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `a correct key works whatever key format is selected, in both directions`() {
        val failures = mutableListOf<String>()
        val decrypted = { o: String -> !o.startsWith("FAILED") && !o.contains("valid=false") && o.contains("alice") }
        val produced = { o: String -> !o.startsWith("FAILED") && !o.endsWith("out=") }
        val hs256 = JWSObject(JWSHeader(JWSAlgorithm.HS256), Payload(CLAIMS)).apply { sign(MACSigner(SECRET)) }.serialize()
        for (enc in listOf("A128CBC-HS256", "A256GCM")) {
            val reference = JWEObject(JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.parse(enc)), Payload(CLAIMS))
                .apply { encrypt(DirectEncrypter(SecretKeySpec(SECRET, "AES"))) }.serialize()
            for (format in listOf("AUTO", "TEXT", "BASE64", "BASE64URL", "HEX")) {
                val wrapped = run("jose-combo", CLAIMS, mapOf(
                    "mode" to "wrap", "wrapOutput" to "JWE", "keyManagement" to "dir", "contentEncryption" to enc,
                    "encryptionKey" to KEY, "keyFormat" to format
                ))
                check(failures, "jose-combo wrap dir/$enc format=$format", wrapped, produced)
                val token = wrapped.substringAfter("out=")
                check(failures, "jose-combo unwrap own dir/$enc format=$format",
                    run("jose-combo", token, mapOf("mode" to "unwrap", "decryptionKey" to KEY, "keyFormat" to format)), decrypted)
                check(failures, "jose-combo unwrap reference dir/$enc format=$format",
                    run("jose-combo", reference, mapOf("mode" to "unwrap", "decryptionKey" to KEY, "keyFormat" to format)), decrypted)
            }
            for (encoding in listOf("AUTO", "RAW", "HEX", "BASE64", "BASE64URL")) {
                val options = mapOf("algorithm" to "jwe", "key" to KEY, "keyEncoding" to encoding, "param.alg" to "dir", "param.enc" to enc)
                val encrypted = run("crypto.jwe", CLAIMS, options + ("direction" to "FORWARD"))
                check(failures, "crypto.jwe encrypt dir/$enc keyEncoding=$encoding", encrypted, produced)
                check(failures, "crypto.jwe decrypt reference dir/$enc keyEncoding=$encoding",
                    run("crypto.jwe", reference, options + ("direction" to "REVERSE")), decrypted)
            }
        }
        for (encoding in listOf("AUTO", "RAW", "HEX", "BASE64", "BASE64URL")) {
            check(failures, "crypto.jws verify keyEncoding=$encoding",
                run("crypto.jws", hs256, mapOf("algorithm" to "HS256", "direction" to "REVERSE", "key" to KEY, "keyEncoding" to encoding)), decrypted)
            check(failures, "jwt verify keyFormat=$encoding",
                run("jwt", hs256, mapOf("mode" to "VERIFY", "key" to KEY, "keyFormat" to encoding, "expectedAlgorithm" to "HS256")), decrypted)
        }
        for (format in listOf("AUTO", "TEXT", "BASE64", "BASE64URL", "HEX")) {
            check(failures, "jose-combo verify HS256 format=$format",
                run("jose-combo", hs256, mapOf("mode" to "unwrap", "verificationKey" to KEY, "keyFormat" to format)), decrypted)
        }
        val wrongKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val reference = JWEObject(JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.A256GCM), Payload(CLAIMS))
            .apply { encrypt(DirectEncrypter(SecretKeySpec(SECRET, "AES"))) }.serialize()
        check(failures, "wrong key still fails in jose-combo",
            run("jose-combo", reference, mapOf("mode" to "unwrap", "decryptionKey" to wrongKey)), { !decrypted(it) })
        check(failures, "wrong key still fails in crypto.jwe",
            run("crypto.jwe", reference, mapOf("algorithm" to "jwe", "direction" to "REVERSE", "key" to wrongKey, "param.alg" to "dir", "param.enc" to "A256GCM")), { !decrypted(it) })
        check(failures, "wrong key still fails in crypto.jws",
            run("crypto.jws", hs256, mapOf("algorithm" to "HS256", "direction" to "REVERSE", "key" to wrongKey)), { !decrypted(it) })
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun details(id: String, input: String, options: Map<String, String>, secondary: String? = null): Map<String, String> =
        registry.get(id).run(
            UtilityRequest(input.toByteArray(), secondary?.toByteArray(), options, Charsets.UTF_8, CancellationToken.NEVER, ProgressSink.IGNORED)
        ).details

    @Test
    fun `utilities without a key format option accept every key text encoding`() {
        val failures = mutableListOf<String>()
        val decrypted = { o: String -> !o.startsWith("FAILED") && !o.contains("valid=false") && o.contains("alice") }
        val base32 = com.sk.cryptoutils.crypto.encoding.EncodingCodec.encode(SECRET, com.sk.cryptoutils.crypto.encoding.EncodingScheme.BASE32)
        val hex = SECRET.joinToString("") { "%02x".format(it) }
        val base64 = Base64.getEncoder().encodeToString(SECRET)
        val hs256 = JWSObject(JWSHeader(JWSAlgorithm.HS256), Payload(CLAIMS)).apply { sign(MACSigner(SECRET)) }.serialize()
        val jwe = JWEObject(JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.A256GCM), Payload(CLAIMS))
            .apply { encrypt(DirectEncrypter(SecretKeySpec(SECRET, "AES"))) }.serialize()
        for ((name, text) in listOf("base64url" to KEY, "base32" to base32, "hex" to hex, "base64" to base64)) {
            check(failures, "jose-combo unwrap jwe key=$name", run("jose-combo", jwe, mapOf("mode" to "unwrap", "decryptionKey" to text)), decrypted)
            check(failures, "jose-combo verify jws key=$name", run("jose-combo", hs256, mapOf("mode" to "unwrap", "verificationKey" to text)), decrypted)
            check(failures, "crypto.jwe decrypt key=$name",
                run("crypto.jwe", jwe, mapOf("algorithm" to "jwe", "direction" to "REVERSE", "key" to text, "param.alg" to "dir", "param.enc" to "A256GCM")), decrypted)
            check(failures, "crypto.jws verify key=$name",
                run("crypto.jws", hs256, mapOf("algorithm" to "HS256", "direction" to "REVERSE", "key" to text, "keyEncoding" to "RAW")), decrypted)
            check(failures, "jwt verify key=$name",
                run("jwt", hs256, mapOf("mode" to "VERIFY", "key" to text, "expectedAlgorithm" to "HS256")), decrypted)
            val found = details("jwt-inspector", hs256, emptyMap(), "wrong-secret\n$text\n")["secretFound"]
            check(failures, "jwt-inspector wordlist finds secret written as $name", "secretFound=$found", { it == "secretFound=true" })
        }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SECRET, "HmacSHA256")) }.doFinal("hello".toByteArray())
            .joinToString("") { "%02x".format(it) }
        check(failures, "hash-generator key encoding HEX with a base64url key",
            run("hash-generator", "hello", mapOf("hmac" to "true", "algorithms" to "SHA-256", "key" to KEY, "keyEncoding" to "HEX")), { it.contains(mac) })

        val peerDer = Base64.getDecoder().decode(com.sk.devutils.util.examples.ExampleSamples.X25519_PEER_PUBLIC_KEY_DER_BASE64)
        val peerPem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(peerDer) + "\n-----END PUBLIC KEY-----"
        val agreement = { peer: String, encoding: String ->
            run("crypto.key-agreement", "", mapOf(
                "algorithm" to "X25519", "key" to com.sk.devutils.util.examples.ExampleSamples.X25519_PRIVATE_KEY,
                "bytesEncoding" to encoding, "param.peerPublicKey" to peer, "outputEncoding" to "HEX"
            ))
        }
        val expected = agreement(com.sk.devutils.util.examples.ExampleSamples.X25519_PEER_PUBLIC_KEY_DER_BASE64, "BASE64")
        check(failures, "key-agreement reference", expected, { !it.startsWith("FAILED") })
        for ((name, peer) in listOf(
            "pem" to peerPem,
            "hex" to peerDer.joinToString("") { "%02x".format(it) },
            "base64url" to Base64.getUrlEncoder().withoutPadding().encodeToString(peerDer)
        )) {
            check(failures, "key-agreement peer key as $name with BASE64 selected", agreement(peer, "BASE64"), { it == expected })
        }
        val publicPem = com.sk.devutils.util.examples.ExampleSamples.ED25519_PUBLIC_KEY
        val publicDer = Base64.getDecoder().decode(publicPem.lineSequence().filterNot { it.startsWith("-----") }.joinToString(""))
        val eddsa = "eyJhbGciOiJFZERTQSJ9." + Base64.getUrlEncoder().withoutPadding().encodeToString(CLAIMS.toByteArray()) + ".c2ln"
        for ((name, text) in listOf("hex" to publicDer.joinToString("") { "%02x".format(it) }, "base64url" to Base64.getUrlEncoder().encodeToString(publicDer))) {
            val status = details("jwt-inspector", eddsa, mapOf("publicKey" to text))["publicKeyStatus"]
            check(failures, "jwt-inspector public key as $name DER", "publicKeyStatus=$status", { it == "publicKeyStatus=valid" })
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private companion object {
        const val KEY = "Vc89HYnJGB9vAL4dU0xuCHlqqcO_iBkcJ9hw9asbOb6"
        val SECRET: ByteArray = Base64.getUrlDecoder().decode(KEY)
        const val CLAIMS = """{"sub":"alice"}"""
        val USER_TOKEN: String by lazy {
            Base64UrlKeyAcrossUtilitiesTest::class.java.getResource("/jose/user-dir-a128cbc-hs256.jwe")?.readText()?.trim().orEmpty()
        }
    }
}
