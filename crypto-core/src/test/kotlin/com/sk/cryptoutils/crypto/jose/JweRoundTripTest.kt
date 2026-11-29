package com.sk.cryptoutils.crypto.jose

import com.sk.cryptoutils.crypto.key.EcKeySpec
import com.sk.cryptoutils.crypto.key.KeyGenerationSpec
import com.sk.cryptoutils.crypto.key.KeyGenerator
import com.sk.cryptoutils.crypto.key.RsaKeySpec
import com.sk.cryptoutils.crypto.key.SymmetricAlgorithm
import com.sk.cryptoutils.crypto.key.SymmetricKeySpec
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import kotlin.test.assertContentEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JweRoundTripTest {

    private val service = JweService()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun decryptRestoresEncryptedPayload(case: JweRoundTripCase) {
        val encryptRequest = JweEncryptRequest(
            keyManagement = case.keyManagement,
            contentEncryption = case.contentEncryption,
            serialization = JweSerialization.COMPACT,
            header = JweHeaderOptions(),
            pbes2SaltLength = SALT_LENGTH,
            pbes2Count = PBES2_COUNT,
            payload = case.plaintext
        )
        val serialized = service.encrypt(case.keyMaterial, encryptRequest)

        val decryptRequest = JweDecryptRequest(
            keyManagement = case.keyManagement,
            contentEncryption = case.contentEncryption,
            maxPbes2Count = JweService.MAX_PBES2_COUNT,
            input = serialized
        )
        val decrypted = service.decrypt(case.keyMaterial, decryptRequest)
        assertContentEquals(case.plaintext, decrypted.payload, case.label)
    }

    data class JweRoundTripCase(
        val label: String,
        val keyManagement: String,
        val contentEncryption: String,
        val keyMaterial: KeyMaterial,
        val plaintext: ByteArray
    ) {
        override fun toString(): String = label
    }

    companion object {

        private const val SALT_LENGTH = 16
        private const val PBES2_COUNT = 10000

        private val plaintextSizes = listOf(0, 1, 64, 300)

        private val generator = KeyGenerator()

        private fun keyFrom(spec: KeyGenerationSpec): KeyMaterial =
            generator.generate(spec).keyMaterial

        private fun passwordKey(): KeyMaterial =
            KeyMaterial.Password(SecretMaterial(filledBytes(24, 5), KeyFormat.RAW_BASE64))

        private fun filledBytes(length: Int, seed: Int): ByteArray =
            ByteArray(length) { ((it + seed) % 251).toByte() }

        private fun casesFor(
            keyManagement: String,
            contentEncryption: String,
            keyMaterial: KeyMaterial
        ): List<JweRoundTripCase> =
            plaintextSizes.map { size ->
                JweRoundTripCase(
                    label = "$keyManagement+$contentEncryption payload $size bytes",
                    keyManagement = keyManagement,
                    contentEncryption = contentEncryption,
                    keyMaterial = keyMaterial,
                    plaintext = filledBytes(size, 1)
                )
            }

        @JvmStatic
        fun roundTripCases(): List<JweRoundTripCase> {
            val rsaKey = keyFrom(RsaKeySpec(2048))
            val aes256Key = keyFrom(SymmetricKeySpec(SymmetricAlgorithm.AES, 256))
            val ecKey = keyFrom(EcKeySpec("P-256"))
            return casesFor("RSA-OAEP-256", "A256GCM", rsaKey) +
                casesFor("A256KW", "A128CBC-HS256", aes256Key) +
                casesFor("dir", "A256GCM", aes256Key) +
                casesFor("PBES2-HS256+A128KW", "A256GCM", passwordKey()) +
                casesFor("ECDH-ES", "A256GCM", ecKey)
        }
    }
}
