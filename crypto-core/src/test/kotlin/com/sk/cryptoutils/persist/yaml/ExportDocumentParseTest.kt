package com.sk.cryptoutils.persist.yaml

import java.time.Instant
import kotlin.test.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@DisplayName("Property 5: Export document parse round-trip (Validates: Requirements 19.6)")
class ExportDocumentParseTest {

    private val mapper = ExportYamlMapper()

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun writeThenReadYieldsEqualDocument(case: DocumentCase) {
        val text = mapper.write(case.document)
        val parsed = mapper.read(text)
        assertEquals(case.document, parsed)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    fun writeIsReproducibleWithStableKeyOrder(case: DocumentCase) {
        val text = mapper.write(case.document)
        val reparsed = mapper.read(text)
        val rewritten = mapper.write(reparsed)
        assertEquals(text, rewritten)
        assertEquals(mapper.write(mapper.read(text)), text)
    }

    data class DocumentCase(val label: String, val document: ExportDocument) {
        override fun toString(): String = label
    }

    companion object {

        private val created = Instant.parse("2026-01-02T03:04:05Z")
        private val modified = Instant.parse("2026-02-03T04:05:06Z")
        private val exportedAt = Instant.parse("2026-03-04T05:06:07Z")

        private fun absentSecret(): ExportSecret =
            ExportSecret(
                present = false,
                protection = null,
                format = null,
                value = null,
                kdfSalt = null,
                nonce = null
            )

        private fun plaintextSecret(value: String): ExportSecret =
            ExportSecret(
                present = true,
                protection = ConfigurationExportMapping.PROTECTION_PLAINTEXT,
                format = "RAW_BASE64",
                value = value,
                kdfSalt = null,
                nonce = null
            )

        private fun sealedSecret(value: String, salt: String, nonce: String): ExportSecret =
            ExportSecret(
                present = true,
                protection = ConfigurationExportMapping.PROTECTION_AESGCM,
                format = "RAW_BASE64",
                value = value,
                kdfSalt = salt,
                nonce = nonce
            )

        private fun publicKey(value: String, fingerprint: String): ExportPublicKey =
            ExportPublicKey(format = "DER", value = value, fingerprintSha256 = fingerprint)

        private fun textParam(value: String): ExportParameter =
            ExportParameter(type = "text", value = value)

        private fun intParam(value: Int): ExportParameter =
            ExportParameter(type = "int", value = value.toString())

        private fun boolParam(value: Boolean): ExportParameter =
            ExportParameter(type = "bool", value = value.toString())

        private fun choiceParam(value: String): ExportParameter =
            ExportParameter(type = "choice", value = value)

        private fun bytesParam(value: String, encoding: String): ExportParameter =
            ExportParameter(type = "bytes", value = value, encoding = encoding)

        private fun configuration(
            name: String,
            description: String?,
            category: String,
            algorithmId: String,
            keyId: String?,
            parameters: Map<String, ExportParameter>,
            publicKey: ExportPublicKey?,
            secrets: Map<String, ExportSecret>
        ): ExportConfiguration =
            ExportConfiguration(
                name = name,
                description = description,
                category = category,
                algorithmId = algorithmId,
                keyId = keyId,
                parameters = parameters,
                publicKey = publicKey,
                secrets = secrets,
                createdAt = created,
                modifiedAt = modified
            )

        private fun document(vararg configurations: ExportConfiguration): ExportDocument =
            ExportDocument(
                formatVersion = ExportYamlMapper.FORMAT_VERSION,
                appVersion = "1.4.2",
                exportedAt = exportedAt,
                configurations = configurations.toList()
            )

        private fun case(label: String, vararg configurations: ExportConfiguration): DocumentCase =
            DocumentCase(label, document(*configurations))

        private val macPlaintext =
            configuration(
                name = "mac-hmac",
                description = "request signing",
                category = "MAC",
                algorithmId = "HmacSHA256",
                keyId = "hmac-2026",
                parameters = mapOf(
                    "outputEncoding" to choiceParam("Base64"),
                    "truncateBits" to intParam(256),
                    "salt" to bytesParam("AQIDBA==", "HEX")
                ),
                publicKey = null,
                secrets = mapOf("SYMMETRIC" to plaintextSecret("CQgHBgUEAwI="))
            )

        private val symmetricSealed =
            configuration(
                name = "aes-gcm",
                description = null,
                category = "SYMMETRIC_CIPHER",
                algorithmId = "AES/GCM/NoPadding",
                keyId = "aes-key",
                parameters = mapOf(
                    "iv" to bytesParam("CwwNDg==", "BASE64"),
                    "tagBits" to intParam(128),
                    "randomIv" to boolParam(true)
                ),
                publicKey = null,
                secrets = mapOf(
                    "SYMMETRIC" to sealedSecret("z9h7Qw==", "c2FsdHNhbHQ=", "bm9uY2Vub25jZQ==")
                )
            )

        private val signaturePair =
            configuration(
                name = "ed25519",
                description = "document signer",
                category = "SIGNATURE",
                algorithmId = "Ed25519",
                keyId = "ed-key",
                parameters = mapOf("prehash" to boolParam(false)),
                publicKey = publicKey("MzQ1Ng==", "fingerprint-ed"),
                secrets = mapOf("PRIVATE" to sealedSecret("cHJpdg==", "c2FsdA==", "bm9uY2U="))
            )

        private val publicOnlyAbsentSecret =
            configuration(
                name = "x25519",
                description = "peer public key",
                category = "KEY_AGREEMENT",
                algorithmId = "X25519",
                keyId = "peer-key",
                parameters = emptyMap(),
                publicKey = publicKey("cHVibGljS2V5", "fingerprint-x"),
                secrets = emptyMap()
            )

        private val passwordPlaintext =
            configuration(
                name = "argon2",
                description = null,
                category = "PASSWORD_HASH",
                algorithmId = "argon2id",
                keyId = null,
                parameters = mapOf(
                    "memoryKib" to intParam(65536),
                    "iterations" to intParam(3),
                    "info" to textParam("session-key")
                ),
                publicKey = null,
                secrets = mapOf("PASSWORD" to plaintextSecret("cGFzc3dvcmQ="))
            )

        private val certificateSealed =
            configuration(
                name = "cert",
                description = "leaf certificate",
                category = "CERTIFICATE",
                algorithmId = "X.509",
                keyId = "cert-key",
                parameters = emptyMap(),
                publicKey = publicKey("W1tbW10=", ""),
                secrets = mapOf("CERTIFICATE" to sealedSecret("a2V5Qnl0ZXM=", "c2FsdHk=", "bm9uY2V5"))
            )

        private val privateOnlyAbsent =
            configuration(
                name = "ecdsa",
                description = "ecdsa signer",
                category = "SIGNATURE",
                algorithmId = "SHA256withECDSA",
                keyId = null,
                parameters = mapOf("encoding" to choiceParam("DER")),
                publicKey = null,
                secrets = mapOf("PRIVATE" to absentSecret())
            )

        private val allParamTypes =
            configuration(
                name = "all-params",
                description = "every parameter kind",
                category = "KDF",
                algorithmId = "HKDF-SHA256",
                keyId = "hkdf-key",
                parameters = mapOf(
                    "label" to textParam("derive"),
                    "length" to intParam(32),
                    "extract" to boolParam(true),
                    "hash" to choiceParam("SHA-256"),
                    "salt" to bytesParam("AAECAwQF", "BASE64")
                ),
                publicKey = null,
                secrets = mapOf("SYMMETRIC" to plaintextSecret("c3ltbWV0cmlj"))
            )

        private val unicodeFields =
            configuration(
                name = "clé-signature",
                description = "accentué: café — naïve 😀",
                category = "JWS",
                algorithmId = "HS256",
                keyId = "clé-2026",
                parameters = mapOf("serialization" to choiceParam("COMPACT")),
                publicKey = null,
                secrets = mapOf("SYMMETRIC" to plaintextSecret("dW5pY29kZQ=="))
            )

        private val specialYamlChars =
            configuration(
                name = "edge: name #1",
                description = "value with: colon, - dash, and \"quotes\"",
                category = "MAC",
                algorithmId = "HmacSHA512",
                keyId = "k: v",
                parameters = mapOf(
                    "note" to textParam("line1\nline2\ttabbed"),
                    "empty" to textParam(""),
                    "numeric" to textParam("0123")
                ),
                publicKey = null,
                secrets = mapOf("SYMMETRIC" to plaintextSecret("ZWRnZQ=="))
            )

        @JvmStatic
        fun cases(): List<DocumentCase> = listOf(
            case("empty configurations"),
            case("mac plaintext secret", macPlaintext),
            case("symmetric sealed secret", symmetricSealed),
            case("signature pair sealed private", signaturePair),
            case("public only absent secret", publicOnlyAbsentSecret),
            case("password plaintext secret", passwordPlaintext),
            case("certificate sealed secret", certificateSealed),
            case("private only absent secret", privateOnlyAbsent),
            case("all parameter types", allParamTypes),
            case("unicode fields", unicodeFields),
            case("special yaml characters", specialYamlChars),
            case("mixed multiple configurations", macPlaintext, publicOnlyAbsentSecret, certificateSealed),
            case("two sealed configurations", symmetricSealed, signaturePair),
            case("plaintext and absent mix", passwordPlaintext, privateOnlyAbsent),
            case("broad mixed set", allParamTypes, unicodeFields, specialYamlChars, symmetricSealed)
        )
    }
}
