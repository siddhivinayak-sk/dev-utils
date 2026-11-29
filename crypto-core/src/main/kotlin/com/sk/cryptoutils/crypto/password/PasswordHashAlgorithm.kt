package com.sk.cryptoutils.crypto.password

import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.SecurityStatus
import java.security.SecureRandom
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.OpenBSDBCrypt
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.generators.SCrypt
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter

internal class PasswordHashAlgorithm(
    val id: String,
    val displayName: String,
    val standardReference: String,
    val securityStatus: SecurityStatus,
    val parameterSchema: ParameterSchema,
    val recognizes: (String) -> Boolean,
    val hash: (ByteArray, ParameterValues, SecureRandom) -> String,
    val verify: (ByteArray, String) -> Boolean,
    val owaspWarnings: (ParameterValues) -> List<String>
) {

    fun descriptor(): AlgorithmDescriptor =
        AlgorithmDescriptor(
            id = id,
            displayName = displayName,
            category = OperationCategory.PASSWORD_HASH,
            standardReference = standardReference,
            securityStatus = securityStatus,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = parameterSchema,
            supportsDirection = true
        )
}

internal object PasswordHashAlgorithms {

    const val BCRYPT_ID = "bcrypt"
    const val SCRYPT_ID = "scrypt"
    const val ARGON2_ID = "argon2"
    const val PBKDF2_ID = "pbkdf2"
    const val SHA256CRYPT_ID = "sha256crypt"
    const val SHA512CRYPT_ID = "sha512crypt"

    const val PARAM_VERSION = "version"
    const val PARAM_COST = "cost"
    const val PARAM_SCRYPT_N = "n"
    const val PARAM_SCRYPT_R = "r"
    const val PARAM_SCRYPT_P = "p"
    const val PARAM_ARGON2_TYPE = "type"
    const val PARAM_MEMORY = "memory"
    const val PARAM_ITERATIONS = "iterations"
    const val PARAM_PARALLELISM = "parallelism"
    const val PARAM_HASH = "hash"
    const val PARAM_ROUNDS = "rounds"
    const val PARAM_SALT_LENGTH = "saltLength"
    const val PARAM_OUTPUT_LENGTH = "outputLength"

    private const val BCRYPT_MIN_COST = 10
    private const val SCRYPT_MIN_N = 131072
    private const val ARGON2_MIN_MEMORY = 19456
    private const val ARGON2_MIN_ITERATIONS = 2
    private const val PBKDF2_SHA1_MIN = 1300000
    private const val PBKDF2_SHA256_MIN = 600000
    private const val PBKDF2_SHA512_MIN = 210000

    val all: List<PasswordHashAlgorithm> = buildList {
        add(bcrypt())
        add(scrypt())
        add(argon2())
        add(pbkdf2())
        add(shaCrypt(SHA256CRYPT_ID, "SHA-256-crypt", false))
        add(shaCrypt(SHA512CRYPT_ID, "SHA-512-crypt", true))
    }

    private val byId: Map<String, PasswordHashAlgorithm> = all.associateBy { it.id }

    fun find(id: String): PasswordHashAlgorithm? = byId[id]

    fun descriptors(): List<AlgorithmDescriptor> = all.map { it.descriptor() }

    fun detect(encoded: String): PasswordHashAlgorithm? = all.firstOrNull { it.recognizes(encoded) }

    private fun integer(parameters: ParameterValues, name: String, fallback: Int): Int =
        parameters.integerValue(name)?.toInt() ?: fallback

    private fun choice(parameters: ParameterValues, name: String, fallback: String): String =
        parameters.choiceValue(name) ?: fallback

    private fun bcrypt(): PasswordHashAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_VERSION,
                    "Version",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("2b"),
                    choices = listOf("2a", "2b", "2y"),
                    description = "bcrypt version tag"
                ),
                ParameterDefinition(
                    PARAM_COST,
                    "Cost",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(10),
                    minimum = 4,
                    maximum = 31,
                    description = "Logarithmic work factor, 4 to 31"
                )
            )
        )
        return PasswordHashAlgorithm(
            BCRYPT_ID,
            "bcrypt",
            "OpenBSD bcrypt",
            SecurityStatus.SECURE,
            schema,
            recognizes = { it.startsWith("\$2a\$") || it.startsWith("\$2b\$") || it.startsWith("\$2y\$") },
            hash = { password, parameters, random ->
                val version = choice(parameters, PARAM_VERSION, "2b")
                val cost = integer(parameters, PARAM_COST, 10)
                val salt = ByteArray(16).also { random.nextBytes(it) }
                OpenBSDBCrypt.generate(version, password, salt, cost)
            },
            verify = { password, encoded -> OpenBSDBCrypt.checkPassword(encoded, password) },
            owaspWarnings = { parameters ->
                val cost = integer(parameters, PARAM_COST, 10)
                if (cost < BCRYPT_MIN_COST) {
                    listOf("bcrypt cost $cost is below the OWASP minimum of $BCRYPT_MIN_COST")
                } else {
                    emptyList()
                }
            }
        )
    }

    private fun scrypt(): PasswordHashAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_SCRYPT_N,
                    "Cost (N)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(SCRYPT_MIN_N.toLong()),
                    minimum = 2,
                    maximum = 1073741824,
                    description = "CPU and memory cost, a power of two"
                ),
                ParameterDefinition(
                    PARAM_SCRYPT_R,
                    "Block size (r)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(8),
                    minimum = 1,
                    maximum = 1024,
                    description = "Block size parameter"
                ),
                ParameterDefinition(
                    PARAM_SCRYPT_P,
                    "Parallelism (p)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(1),
                    minimum = 1,
                    maximum = 1024,
                    description = "Parallelism parameter"
                ),
                saltLengthDefinition(),
                outputLengthDefinition()
            )
        )
        return PasswordHashAlgorithm(
            SCRYPT_ID,
            "scrypt",
            "RFC 7914",
            SecurityStatus.SECURE,
            schema,
            recognizes = { it.startsWith("\$scrypt\$") },
            hash = { password, parameters, random ->
                val costN = integer(parameters, PARAM_SCRYPT_N, SCRYPT_MIN_N)
                val blockSize = integer(parameters, PARAM_SCRYPT_R, 8)
                val parallelism = integer(parameters, PARAM_SCRYPT_P, 1)
                val saltLength = integer(parameters, PARAM_SALT_LENGTH, 16)
                val outputLength = integer(parameters, PARAM_OUTPUT_LENGTH, 32)
                val salt = ByteArray(saltLength).also { random.nextBytes(it) }
                val derived = SCrypt.generate(password, salt, costN, blockSize, parallelism, outputLength)
                val logN = Integer.numberOfTrailingZeros(costN)
                "\$scrypt\$ln=$logN,r=$blockSize,p=$parallelism\$" +
                    PasswordHashCodec.base64Encode(salt) + "\$" +
                    PasswordHashCodec.base64Encode(derived)
            },
            verify = { password, encoded ->
                val parts = encoded.split("\$")
                val parameterIndex = parts.indexOfFirst { it.startsWith("ln=") }
                if (parameterIndex < 0 || parameterIndex + 2 >= parts.size) {
                    false
                } else {
                    val fields = keyValues(parts[parameterIndex])
                    val logN = fields["ln"] ?: 0
                    val blockSize = fields["r"] ?: 0
                    val parallelism = fields["p"] ?: 0
                    val salt = PasswordHashCodec.base64Decode(parts[parameterIndex + 1])
                    val expected = PasswordHashCodec.base64Decode(parts[parameterIndex + 2])
                    val derived = SCrypt.generate(
                        password, salt, 1 shl logN, blockSize, parallelism, expected.size
                    )
                    PasswordHashCodec.constantTimeEquals(derived, expected)
                }
            },
            owaspWarnings = { parameters ->
                val costN = integer(parameters, PARAM_SCRYPT_N, SCRYPT_MIN_N)
                if (costN < SCRYPT_MIN_N) {
                    listOf("scrypt cost $costN is below the OWASP minimum of $SCRYPT_MIN_N")
                } else {
                    emptyList()
                }
            }
        )
    }

    private fun argon2(): PasswordHashAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_ARGON2_TYPE,
                    "Variant",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("id"),
                    choices = listOf("id", "i", "d"),
                    description = "Argon2 variant"
                ),
                ParameterDefinition(
                    PARAM_MEMORY,
                    "Memory (KiB)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(ARGON2_MIN_MEMORY.toLong()),
                    minimum = 8,
                    maximum = 4194304,
                    description = "Memory cost in kibibytes"
                ),
                ParameterDefinition(
                    PARAM_ITERATIONS,
                    "Iterations",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(ARGON2_MIN_ITERATIONS.toLong()),
                    minimum = 1,
                    maximum = 100,
                    description = "Number of passes"
                ),
                ParameterDefinition(
                    PARAM_PARALLELISM,
                    "Parallelism",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(1),
                    minimum = 1,
                    maximum = 64,
                    description = "Degree of parallelism"
                ),
                saltLengthDefinition(),
                outputLengthDefinition()
            )
        )
        return PasswordHashAlgorithm(
            ARGON2_ID,
            "Argon2",
            "RFC 9106",
            SecurityStatus.SECURE,
            schema,
            recognizes = { it.startsWith("\$argon2") },
            hash = { password, parameters, random ->
                val type = choice(parameters, PARAM_ARGON2_TYPE, "id")
                val memory = integer(parameters, PARAM_MEMORY, ARGON2_MIN_MEMORY)
                val iterations = integer(parameters, PARAM_ITERATIONS, ARGON2_MIN_ITERATIONS)
                val parallelism = integer(parameters, PARAM_PARALLELISM, 1)
                val saltLength = integer(parameters, PARAM_SALT_LENGTH, 16)
                val outputLength = integer(parameters, PARAM_OUTPUT_LENGTH, 32)
                val salt = ByteArray(saltLength).also { random.nextBytes(it) }
                val derived = argon2Raw(type, memory, iterations, parallelism, salt, outputLength, password)
                "\$argon2$type\$v=19\$m=$memory,t=$iterations,p=$parallelism\$" +
                    PasswordHashCodec.base64Encode(salt) + "\$" +
                    PasswordHashCodec.base64Encode(derived)
            },
            verify = { password, encoded ->
                val parts = encoded.split("\$")
                val parameterIndex = parts.indexOfFirst { it.startsWith("m=") }
                if (parts.size < 2 || parameterIndex < 0 || parameterIndex + 2 >= parts.size) {
                    false
                } else {
                    val type = parts[1].removePrefix("argon2")
                    val fields = keyValues(parts[parameterIndex])
                    val memory = fields["m"] ?: 0
                    val iterations = fields["t"] ?: 0
                    val parallelism = fields["p"] ?: 0
                    val salt = PasswordHashCodec.base64Decode(parts[parameterIndex + 1])
                    val expected = PasswordHashCodec.base64Decode(parts[parameterIndex + 2])
                    val derived =
                        argon2Raw(type, memory, iterations, parallelism, salt, expected.size, password)
                    PasswordHashCodec.constantTimeEquals(derived, expected)
                }
            },
            owaspWarnings = { parameters ->
                val warnings = mutableListOf<String>()
                val memory = integer(parameters, PARAM_MEMORY, ARGON2_MIN_MEMORY)
                val iterations = integer(parameters, PARAM_ITERATIONS, ARGON2_MIN_ITERATIONS)
                if (memory < ARGON2_MIN_MEMORY) {
                    warnings.add(
                        "Argon2 memory $memory KiB is below the OWASP minimum of $ARGON2_MIN_MEMORY KiB"
                    )
                }
                if (iterations < ARGON2_MIN_ITERATIONS) {
                    warnings.add(
                        "Argon2 iterations $iterations is below the OWASP minimum of $ARGON2_MIN_ITERATIONS"
                    )
                }
                warnings
            }
        )
    }

    private fun pbkdf2(): PasswordHashAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_HASH,
                    "Hash",
                    ParameterKind.CHOICE,
                    false,
                    ParameterValue.Choice("SHA256"),
                    choices = listOf("SHA1", "SHA256", "SHA512"),
                    description = "Underlying HMAC hash"
                ),
                ParameterDefinition(
                    PARAM_ITERATIONS,
                    "Iterations",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(PBKDF2_SHA256_MIN.toLong()),
                    minimum = 1,
                    maximum = 2147483647,
                    description = "Number of hashing iterations"
                ),
                saltLengthDefinition(),
                outputLengthDefinition()
            )
        )
        return PasswordHashAlgorithm(
            PBKDF2_ID,
            "PBKDF2",
            "RFC 8018",
            SecurityStatus.SECURE,
            schema,
            recognizes = { it.startsWith("\$pbkdf2\$") || it.startsWith("\$pbkdf2-sha256\$") || it.startsWith("\$pbkdf2-sha512\$") },
            hash = { password, parameters, random ->
                val hashName = choice(parameters, PARAM_HASH, "SHA256")
                val iterations = integer(parameters, PARAM_ITERATIONS, PBKDF2_SHA256_MIN)
                val saltLength = integer(parameters, PARAM_SALT_LENGTH, 16)
                val outputLength = integer(parameters, PARAM_OUTPUT_LENGTH, 32)
                val salt = ByteArray(saltLength).also { random.nextBytes(it) }
                val derived = pbkdf2Raw(hashName, password, salt, iterations, outputLength)
                "\$" + pbkdf2Label(hashName) + "\$" + iterations + "\$" +
                    PasswordHashCodec.base64Encode(salt) + "\$" +
                    PasswordHashCodec.base64Encode(derived)
            },
            verify = { password, encoded ->
                val parts = encoded.split("\$")
                if (parts.size < 5) {
                    false
                } else {
                    val hashName = pbkdf2HashName(parts[1])
                    val iterations = parts[2].toIntOrNull()
                    if (iterations == null) {
                        false
                    } else {
                        val salt = PasswordHashCodec.base64Decode(parts[3])
                        val expected = PasswordHashCodec.base64Decode(parts[4])
                        val derived = pbkdf2Raw(hashName, password, salt, iterations, expected.size)
                        PasswordHashCodec.constantTimeEquals(derived, expected)
                    }
                }
            },
            owaspWarnings = { parameters ->
                val warnings = mutableListOf<String>()
                val hashName = choice(parameters, PARAM_HASH, "SHA256")
                val iterations = integer(parameters, PARAM_ITERATIONS, PBKDF2_SHA256_MIN)
                val minimum = pbkdf2Minimum(hashName)
                if (iterations < minimum) {
                    warnings.add(
                        "PBKDF2 iterations $iterations is below the OWASP minimum of $minimum for $hashName"
                    )
                }
                if (hashName == "SHA1") {
                    warnings.add("PBKDF2 with HMAC-SHA1 is legacy and should be avoided for new systems")
                }
                warnings
            }
        )
    }

    private fun shaCrypt(id: String, displayName: String, sha512: Boolean): PasswordHashAlgorithm {
        val schema = ParameterSchema(
            listOf(
                ParameterDefinition(
                    PARAM_ROUNDS,
                    "Rounds",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(ShaCrypt.DEFAULT_ROUNDS.toLong()),
                    minimum = ShaCrypt.MIN_ROUNDS.toLong(),
                    maximum = ShaCrypt.MAX_ROUNDS.toLong(),
                    description = "Number of hashing rounds"
                ),
                ParameterDefinition(
                    PARAM_SALT_LENGTH,
                    "Salt length (bytes)",
                    ParameterKind.INTEGER,
                    false,
                    ParameterValue.Integer(ShaCrypt.MAX_SALT.toLong()),
                    minimum = 1,
                    maximum = ShaCrypt.MAX_SALT.toLong(),
                    description = "Salt length in characters, up to ${ShaCrypt.MAX_SALT}"
                )
            )
        )
        return PasswordHashAlgorithm(
            id,
            displayName,
            "crypt(3) SHA",
            SecurityStatus.LEGACY,
            schema,
            recognizes = {
                if (sha512) it.startsWith(ShaCrypt.SHA512_PREFIX) else it.startsWith(ShaCrypt.SHA256_PREFIX)
            },
            hash = { password, parameters, random ->
                val rounds = integer(parameters, PARAM_ROUNDS, ShaCrypt.DEFAULT_ROUNDS)
                val saltLength = integer(parameters, PARAM_SALT_LENGTH, ShaCrypt.MAX_SALT)
                val salt = ShaCrypt.randomSalt(saltLength, random)
                ShaCrypt.crypt(password, salt, rounds, sha512)
            },
            verify = { password, encoded -> ShaCrypt.verify(password, encoded) },
            owaspWarnings = { emptyList() }
        )
    }

    private fun saltLengthDefinition(): ParameterDefinition =
        ParameterDefinition(
            PARAM_SALT_LENGTH,
            "Salt length (bytes)",
            ParameterKind.INTEGER,
            false,
            ParameterValue.Integer(16),
            minimum = 8,
            maximum = 64,
            description = "Random salt length in bytes"
        )

    private fun outputLengthDefinition(): ParameterDefinition =
        ParameterDefinition(
            PARAM_OUTPUT_LENGTH,
            "Output length (bytes)",
            ParameterKind.INTEGER,
            false,
            ParameterValue.Integer(32),
            minimum = 16,
            maximum = 128,
            description = "Derived hash length in bytes"
        )

    private fun argon2Raw(
        type: String,
        memory: Int,
        iterations: Int,
        parallelism: Int,
        salt: ByteArray,
        outputLength: Int,
        password: ByteArray
    ): ByteArray {
        val parameters = Argon2Parameters.Builder(argon2TypeCode(type))
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(memory)
            .withIterations(iterations)
            .withParallelism(parallelism)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(parameters)
        val output = ByteArray(outputLength)
        generator.generateBytes(password, output)
        return output
    }

    private fun argon2TypeCode(type: String): Int = when (type) {
        "d" -> Argon2Parameters.ARGON2_d
        "i" -> Argon2Parameters.ARGON2_i
        else -> Argon2Parameters.ARGON2_id
    }

    private fun pbkdf2Raw(
        hashName: String,
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        outputLength: Int
    ): ByteArray {
        val generator = PKCS5S2ParametersGenerator(pbkdf2Digest(hashName))
        generator.init(password, salt, iterations)
        return (generator.generateDerivedParameters(outputLength * 8) as KeyParameter).key
    }

    private fun pbkdf2Digest(hashName: String): Digest = when (hashName) {
        "SHA1" -> SHA1Digest()
        "SHA512" -> SHA512Digest()
        else -> SHA256Digest()
    }

    private fun pbkdf2Label(hashName: String): String = when (hashName) {
        "SHA1" -> "pbkdf2"
        "SHA512" -> "pbkdf2-sha512"
        else -> "pbkdf2-sha256"
    }

    private fun pbkdf2HashName(label: String): String = when (label) {
        "pbkdf2" -> "SHA1"
        "pbkdf2-sha512" -> "SHA512"
        else -> "SHA256"
    }

    private fun pbkdf2Minimum(hashName: String): Int = when (hashName) {
        "SHA1" -> PBKDF2_SHA1_MIN
        "SHA512" -> PBKDF2_SHA512_MIN
        else -> PBKDF2_SHA256_MIN
    }

    private fun keyValues(segment: String): Map<String, Int> =
        segment.split(",").mapNotNull { entry ->
            val pair = entry.split("=")
            val number = pair.getOrNull(1)?.toIntOrNull()
            if (pair.size == 2 && number != null) pair[0] to number else null
        }.toMap()
}
