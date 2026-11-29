package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.encoding.EncodingCodec
import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationProvider
import com.sk.cryptoutils.crypto.spi.OperationRequest
import com.sk.cryptoutils.crypto.spi.OperationResult
import com.sk.cryptoutils.crypto.spi.Outcome
import com.sk.cryptoutils.crypto.spi.ParameterValues
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.spi.ValidationFinding
import java.security.SecureRandom
import java.util.UUID
import kotlin.math.ln

class RandomGeneratorProvider(
    private val random: SecureRandom = SecureRandomFactory.shared()
) : OperationProvider {

    override val category: OperationCategory = OperationCategory.RANDOM

    override fun algorithms(): List<AlgorithmDescriptor> = RandomCatalog.descriptors

    override fun streamingSupported(algorithmId: String): Boolean = false

    override fun validate(request: OperationRequest): List<ValidationFinding> {
        val descriptor = RandomCatalog.descriptorsById[request.algorithmId]
            ?: return listOf(
                ValidationFinding(
                    field = "algorithmId",
                    reason = "Unknown generator '${request.algorithmId}'",
                    allowedValues = RandomCatalog.descriptorsById.keys.toList()
                )
            )
        val findings = mutableListOf<ValidationFinding>()
        val count = request.parameters.integerValue(COUNT_PARAMETER) ?: MIN_VALUE_COUNT.toLong()
        if (count < MIN_VALUE_COUNT || count > MAX_VALUE_COUNT) {
            findings += rangeFinding(COUNT_PARAMETER, MIN_VALUE_COUNT, MAX_VALUE_COUNT)
        }
        when (descriptor.id) {
            RANDOM_BYTES_ID -> validateBytes(request.parameters, findings)
            PASSWORD_ID -> validatePassword(request.parameters, findings)
        }
        return findings
    }

    override fun execute(request: OperationRequest): OperationResult {
        val descriptor = RandomCatalog.descriptorsById[request.algorithmId]
            ?: return failure("Unknown generator '${request.algorithmId}'")
        val findings = validate(request)
        if (findings.isNotEmpty()) return failure(findings.first().reason)
        val count = (request.parameters.integerValue(COUNT_PARAMETER) ?: MIN_VALUE_COUNT.toLong()).toInt()
        return when (descriptor.id) {
            RANDOM_BYTES_ID -> generateBytes(request.parameters, count, request.progress)
            UUID_V4_ID -> generateUuids(4, count, request.progress)
            UUID_V7_ID -> generateUuids(7, count, request.progress)
            PASSWORD_ID -> generatePasswords(request.parameters, count, request.progress)
            else -> failure("Unknown generator '${descriptor.id}'")
        }
    }

    private fun validateBytes(parameters: ParameterValues, findings: MutableList<ValidationFinding>) {
        val length = parameters.integerValue(LENGTH_PARAMETER) ?: DEFAULT_RANDOM_BYTES.toLong()
        if (length < MIN_RANDOM_BYTES || length > MAX_RANDOM_BYTES) {
            findings += rangeFinding(LENGTH_PARAMETER, MIN_RANDOM_BYTES, MAX_RANDOM_BYTES)
        }
        val encoding = parameters.choiceValue(OUTPUT_ENCODING_PARAMETER)
        if (encoding != null && resolveEncoding(encoding) == null) {
            findings += ValidationFinding(
                field = OUTPUT_ENCODING_PARAMETER,
                reason = "Unsupported output encoding '$encoding'",
                allowedValues = BYTE_ENCODINGS.map { it.name }
            )
        }
    }

    private fun validatePassword(parameters: ParameterValues, findings: MutableList<ValidationFinding>) {
        val length = parameters.integerValue(LENGTH_PARAMETER) ?: DEFAULT_PASSWORD_LENGTH.toLong()
        val lengthInRange = length in MIN_PASSWORD_LENGTH.toLong()..MAX_PASSWORD_LENGTH.toLong()
        if (!lengthInRange) {
            findings += rangeFinding(LENGTH_PARAMETER, MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH)
        }
        val classes = selectedClasses(parameters)
        if (classes.isEmpty()) {
            findings += ValidationFinding(
                field = LOWERCASE_PARAMETER,
                reason = "Select at least one character class",
                allowedValues = listOf(
                    LOWERCASE_PARAMETER,
                    UPPERCASE_PARAMETER,
                    DIGITS_PARAMETER,
                    SYMBOLS_PARAMETER
                )
            )
        } else if (lengthInRange && length < classes.size) {
            findings += ValidationFinding(
                field = LENGTH_PARAMETER,
                reason = "Length must be at least the number of selected classes (${classes.size})",
                allowedValues = listOf(classes.size.toString(), MAX_PASSWORD_LENGTH.toString())
            )
        }
    }

    private fun generateBytes(parameters: ParameterValues, count: Int, progress: ProgressSink): OperationResult {
        val length = (parameters.integerValue(LENGTH_PARAMETER) ?: DEFAULT_RANDOM_BYTES.toLong()).toInt()
        val scheme = resolveEncoding(parameters.choiceValue(OUTPUT_ENCODING_PARAMETER)) ?: EncodingScheme.HEX
        val values = ArrayList<String>(count)
        for (index in 0 until count) {
            val buffer = ByteArray(length)
            random.nextBytes(buffer)
            values += EncodingCodec.encode(buffer, scheme)
            progress.report((index + 1) * 100 / count)
        }
        val details = mapOf(
            "count" to count.toString(),
            "bytesPerValue" to length.toString(),
            "encoding" to scheme.displayName,
            "totalBytes" to (length.toLong() * count).toString()
        )
        return success(values, details)
    }

    private fun generateUuids(version: Int, count: Int, progress: ProgressSink): OperationResult {
        val values = ArrayList<String>(count)
        for (index in 0 until count) {
            values += if (version == 7) uuidV7() else uuidV4()
            progress.report((index + 1) * 100 / count)
        }
        val details = mapOf("count" to count.toString(), "version" to version.toString())
        return success(values, details)
    }

    private fun generatePasswords(parameters: ParameterValues, count: Int, progress: ProgressSink): OperationResult {
        val length = (parameters.integerValue(LENGTH_PARAMETER) ?: DEFAULT_PASSWORD_LENGTH.toLong()).toInt()
        val classes = selectedClasses(parameters)
        val values = ArrayList<String>(count)
        for (index in 0 until count) {
            values += composePassword(length, classes)
            progress.report((index + 1) * 100 / count)
        }
        val poolSize = classes.sumOf { it.alphabet.length }
        val entropyBits = length * ln(poolSize.toDouble()) / ln(2.0)
        val details = mapOf(
            "count" to count.toString(),
            "length" to length.toString(),
            "poolSize" to poolSize.toString(),
            "entropyBits" to "%.1f".format(entropyBits),
            "classes" to classes.joinToString(", ") { it.name }
        )
        return success(values, details)
    }

    private fun composePassword(length: Int, classes: List<CharacterClass>): String {
        val characters = CharArray(length)
        for (index in classes.indices) {
            characters[index] = randomCharacter(classes[index].alphabet)
        }
        val pool = classes.joinToString("") { it.alphabet }
        for (index in classes.size until length) {
            characters[index] = randomCharacter(pool)
        }
        shuffle(characters)
        return String(characters)
    }

    private fun selectedClasses(parameters: ParameterValues): List<CharacterClass> =
        CHARACTER_CLASSES.filter { parameters.boolValue(it.name) ?: true }

    private fun randomCharacter(alphabet: String): Char = alphabet[random.nextInt(alphabet.length)]

    private fun shuffle(characters: CharArray) {
        for (index in characters.size - 1 downTo 1) {
            val target = random.nextInt(index + 1)
            val swapped = characters[index]
            characters[index] = characters[target]
            characters[target] = swapped
        }
    }

    private fun uuidV4(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        return formatUuid(bytes)
    }

    private fun uuidV7(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val millis = System.currentTimeMillis()
        bytes[0] = (millis ushr 40).toByte()
        bytes[1] = (millis ushr 32).toByte()
        bytes[2] = (millis ushr 24).toByte()
        bytes[3] = (millis ushr 16).toByte()
        bytes[4] = (millis ushr 8).toByte()
        bytes[5] = millis.toByte()
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        return formatUuid(bytes)
    }

    private fun formatUuid(bytes: ByteArray): String {
        var mostSignificant = 0L
        var leastSignificant = 0L
        for (index in 0 until 8) {
            mostSignificant = (mostSignificant shl 8) or (bytes[index].toLong() and 0xFF)
        }
        for (index in 8 until 16) {
            leastSignificant = (leastSignificant shl 8) or (bytes[index].toLong() and 0xFF)
        }
        return UUID(mostSignificant, leastSignificant).toString()
    }

    private fun resolveEncoding(name: String?): EncodingScheme? {
        if (name == null) return null
        return BYTE_ENCODINGS.firstOrNull { it.name == name }
    }

    private fun success(values: List<String>, details: Map<String, String>): OperationResult =
        OperationResult(values.joinToString("\n").toByteArray(Charsets.UTF_8), Outcome.SUCCEEDED, details)

    private fun failure(reason: String): OperationResult =
        OperationResult(ByteArray(0), Outcome.FAILED, mapOf("error" to reason))

    private fun rangeFinding(field: String, minimum: Int, maximum: Int): ValidationFinding =
        ValidationFinding(
            field = field,
            reason = "$field must be between $minimum and $maximum",
            allowedValues = listOf(minimum.toString(), maximum.toString())
        )
}

private data class CharacterClass(val name: String, val alphabet: String)

private val CHARACTER_CLASSES = listOf(
    CharacterClass(LOWERCASE_PARAMETER, "abcdefghijklmnopqrstuvwxyz"),
    CharacterClass(UPPERCASE_PARAMETER, "ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    CharacterClass(DIGITS_PARAMETER, "0123456789"),
    CharacterClass(SYMBOLS_PARAMETER, "!@#\$%^&*()-_=+[]{};:,.?/")
)
