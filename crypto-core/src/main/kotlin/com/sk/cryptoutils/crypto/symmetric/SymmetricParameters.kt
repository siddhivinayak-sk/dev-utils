package com.sk.cryptoutils.crypto.symmetric

import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter

internal object SymmetricParameters {

    const val IV = "iv"
    const val OUTPUT_LAYOUT = "outputLayout"
    const val PADDING = "padding"
    const val AAD = "aad"
    const val TAG_BITS = "tagBits"
    const val PBE_KDF = "pbeKdf"
    const val PBE_SALT = "pbeSalt"
    const val PBE_ITERATIONS = "pbeIterations"
    const val KEY_BITS = "keyBits"

    const val LAYOUT_PREPEND = "prepend"
    const val LAYOUT_SEPARATE = "separate"

    const val PADDING_PKCS7 = "PKCS7"
    const val PADDING_ISO10126 = "ISO10126"
    const val PADDING_ISO7816 = "ISO7816-4"
    const val PADDING_ZERO = "ZeroByte"
    const val PADDING_NONE = "NoPadding"

    const val KDF_PBKDF2 = "PBKDF2"
    const val KDF_ARGON2 = "Argon2id"

    const val PBE_SALT_BYTES = 16
    private const val DEFAULT_PBE_ITERATIONS = 600000L
    private const val ARGON2_MEMORY_KB = 65536
    private const val ARGON2_PASSES = 3
    private const val ARGON2_PARALLELISM = 4

    fun schemaFor(algorithm: SymmetricAlgorithm): ParameterSchema {
        val definitions = mutableListOf<ParameterDefinition>()
        if (algorithm.ivRequired) {
            definitions.add(ivDefinition(algorithm))
            definitions.add(outputLayoutDefinition())
        }
        if (algorithm.supportsPadding) {
            definitions.add(paddingDefinition())
        }
        if (algorithm.authenticated) {
            if (algorithm.allowedTagBits.size > 1) {
                definitions.add(tagBitsDefinition(algorithm))
            }
            definitions.add(aadDefinition())
        }
        definitions.add(pbeKdfDefinition())
        definitions.add(pbeSaltDefinition())
        definitions.add(pbeIterationsDefinition())
        definitions.add(keyBitsDefinition(algorithm))
        return ParameterSchema(definitions)
    }

    fun iterationsOrDefault(value: Long?): Int = value?.toInt() ?: DEFAULT_PBE_ITERATIONS.toInt()

    fun deriveKey(
        kdf: String,
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyBytes: Int
    ): ByteArray =
        if (kdf == KDF_ARGON2) {
            argon2(password, salt, keyBytes)
        } else {
            pbkdf2(password, salt, iterations, keyBytes)
        }

    private fun argon2(password: ByteArray, salt: ByteArray, keyBytes: Int): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(ARGON2_MEMORY_KB)
            .withIterations(ARGON2_PASSES)
            .withParallelism(ARGON2_PARALLELISM)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(parameters)
        val output = ByteArray(keyBytes)
        generator.generateBytes(password, output)
        return output
    }

    private fun pbkdf2(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyBytes: Int
    ): ByteArray {
        val generator = PKCS5S2ParametersGenerator(SHA256Digest())
        generator.init(password, salt, iterations)
        return (generator.generateDerivedParameters(keyBytes * 8) as KeyParameter).key
    }

    private fun ivDefinition(algorithm: SymmetricAlgorithm): ParameterDefinition =
        ParameterDefinition(
            IV,
            "IV or nonce",
            ParameterKind.BYTES,
            false,
            allowedByteLengths = listOf(algorithm.ivLengthBytes),
            description = "IV or nonce of ${algorithm.ivLengthBytes} bytes, generated when left empty"
        )

    private fun outputLayoutDefinition(): ParameterDefinition =
        ParameterDefinition(
            OUTPUT_LAYOUT,
            "Output layout",
            ParameterKind.CHOICE,
            false,
            ParameterValue.Choice(LAYOUT_PREPEND),
            choices = listOf(LAYOUT_PREPEND, LAYOUT_SEPARATE),
            description = "Prepend the IV to the ciphertext or report it separately"
        )

    private fun paddingDefinition(): ParameterDefinition =
        ParameterDefinition(
            PADDING,
            "Padding",
            ParameterKind.CHOICE,
            false,
            ParameterValue.Choice(PADDING_PKCS7),
            choices = listOf(
                PADDING_PKCS7,
                PADDING_ISO10126,
                PADDING_ISO7816,
                PADDING_ZERO,
                PADDING_NONE
            ),
            description = "Block padding scheme"
        )

    private fun aadDefinition(): ParameterDefinition =
        ParameterDefinition(
            AAD,
            "Additional authenticated data",
            ParameterKind.BYTES,
            false,
            description = "Optional data authenticated but not encrypted"
        )

    private fun tagBitsDefinition(algorithm: SymmetricAlgorithm): ParameterDefinition =
        ParameterDefinition(
            TAG_BITS,
            "Tag length (bits)",
            ParameterKind.CHOICE,
            false,
            ParameterValue.Choice(algorithm.defaultTagBits.toString()),
            choices = algorithm.allowedTagBits.map { it.toString() },
            description = "Authentication tag length in bits"
        )

    private fun pbeKdfDefinition(): ParameterDefinition =
        ParameterDefinition(
            PBE_KDF,
            "Password key derivation",
            ParameterKind.CHOICE,
            false,
            ParameterValue.Choice(KDF_PBKDF2),
            choices = listOf(KDF_PBKDF2, KDF_ARGON2),
            description = "Derivation used when the key is a password"
        )

    private fun pbeSaltDefinition(): ParameterDefinition =
        ParameterDefinition(
            PBE_SALT,
            "Password salt",
            ParameterKind.BYTES,
            false,
            description = "Fixed salt for password derivation, random when absent"
        )

    private fun pbeIterationsDefinition(): ParameterDefinition =
        ParameterDefinition(
            PBE_ITERATIONS,
            "PBKDF2 iterations",
            ParameterKind.INTEGER,
            false,
            ParameterValue.Integer(DEFAULT_PBE_ITERATIONS),
            minimum = 1,
            description = "Iteration count for PBKDF2 derivation"
        )

    private fun keyBitsDefinition(algorithm: SymmetricAlgorithm): ParameterDefinition =
        ParameterDefinition(
            KEY_BITS,
            "Derived key length (bits)",
            ParameterKind.INTEGER,
            false,
            ParameterValue.Integer(algorithm.defaultKeyBits.toLong()),
            minimum = (algorithm.minimumKeyBits ?: algorithm.keyBitLengths.minOrNull() ?: 0).toLong(),
            maximum = (algorithm.maximumKeyBits ?: algorithm.keyBitLengths.maxOrNull() ?: 0).toLong(),
            description = "Key length derived from a password"
        )
}
