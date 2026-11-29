package com.sk.cryptoutils.crypto.analysis

import com.sk.cryptoutils.crypto.encoding.EncodingScheme
import com.sk.cryptoutils.crypto.spi.AlgorithmDescriptor
import com.sk.cryptoutils.crypto.spi.KeyRequirement
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterDefinition
import com.sk.cryptoutils.crypto.spi.ParameterKind
import com.sk.cryptoutils.crypto.spi.ParameterSchema
import com.sk.cryptoutils.crypto.spi.ParameterValue
import com.sk.cryptoutils.crypto.spi.SecurityStatus

internal const val RANDOM_BYTES_ID = "random-bytes"
internal const val UUID_V4_ID = "uuid-v4"
internal const val UUID_V7_ID = "uuid-v7"
internal const val PASSWORD_ID = "password"

internal const val LENGTH_PARAMETER = "length"
internal const val COUNT_PARAMETER = "count"
internal const val OUTPUT_ENCODING_PARAMETER = "outputEncoding"
internal const val LOWERCASE_PARAMETER = "lowercase"
internal const val UPPERCASE_PARAMETER = "uppercase"
internal const val DIGITS_PARAMETER = "digits"
internal const val SYMBOLS_PARAMETER = "symbols"

internal const val MIN_RANDOM_BYTES = 1
internal const val MAX_RANDOM_BYTES = 65536
internal const val MIN_PASSWORD_LENGTH = 8
internal const val MAX_PASSWORD_LENGTH = 256
internal const val MIN_VALUE_COUNT = 1
internal const val MAX_VALUE_COUNT = 1000
internal const val DEFAULT_RANDOM_BYTES = 32
internal const val DEFAULT_PASSWORD_LENGTH = 16

internal val BYTE_ENCODINGS = listOf(
    EncodingScheme.HEX,
    EncodingScheme.BASE64,
    EncodingScheme.BASE64URL,
    EncodingScheme.BASE32,
    EncodingScheme.BASE58,
    EncodingScheme.BINARY_STRING
)

internal object RandomCatalog {

    val descriptors: List<AlgorithmDescriptor> = listOf(
        AlgorithmDescriptor(
            id = RANDOM_BYTES_ID,
            displayName = "Random bytes",
            category = OperationCategory.RANDOM,
            standardReference = "NIST SP 800-90A (SecureRandom)",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = LENGTH_PARAMETER,
                        displayName = "Length (bytes)",
                        kind = ParameterKind.INTEGER,
                        required = true,
                        defaultValue = ParameterValue.Integer(DEFAULT_RANDOM_BYTES.toLong()),
                        minimum = MIN_RANDOM_BYTES.toLong(),
                        maximum = MAX_RANDOM_BYTES.toLong(),
                        description = "Number of random bytes per value"
                    ),
                    countDefinition(),
                    ParameterDefinition(
                        name = OUTPUT_ENCODING_PARAMETER,
                        displayName = "Output encoding",
                        kind = ParameterKind.CHOICE,
                        required = true,
                        defaultValue = ParameterValue.Choice(EncodingScheme.HEX.name),
                        choices = BYTE_ENCODINGS.map { it.name },
                        description = "Encoding used to render each value"
                    )
                )
            ),
            supportsDirection = false
        ),
        AlgorithmDescriptor(
            id = UUID_V4_ID,
            displayName = "UUID version 4",
            category = OperationCategory.RANDOM,
            standardReference = "RFC 9562 section 5.4",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(listOf(countDefinition())),
            supportsDirection = false
        ),
        AlgorithmDescriptor(
            id = UUID_V7_ID,
            displayName = "UUID version 7",
            category = OperationCategory.RANDOM,
            standardReference = "RFC 9562 section 5.7",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(listOf(countDefinition())),
            supportsDirection = false
        ),
        AlgorithmDescriptor(
            id = PASSWORD_ID,
            displayName = "Password",
            category = OperationCategory.RANDOM,
            standardReference = "NIST SP 800-63B",
            securityStatus = SecurityStatus.SECURE,
            keyRequirement = KeyRequirement.NONE,
            parameterSchema = ParameterSchema(
                listOf(
                    ParameterDefinition(
                        name = LENGTH_PARAMETER,
                        displayName = "Length (characters)",
                        kind = ParameterKind.INTEGER,
                        required = true,
                        defaultValue = ParameterValue.Integer(DEFAULT_PASSWORD_LENGTH.toLong()),
                        minimum = MIN_PASSWORD_LENGTH.toLong(),
                        maximum = MAX_PASSWORD_LENGTH.toLong(),
                        description = "Password length in characters"
                    ),
                    countDefinition(),
                    classDefinition(LOWERCASE_PARAMETER, "Lowercase letters"),
                    classDefinition(UPPERCASE_PARAMETER, "Uppercase letters"),
                    classDefinition(DIGITS_PARAMETER, "Digits"),
                    classDefinition(SYMBOLS_PARAMETER, "Symbols")
                )
            ),
            supportsDirection = false
        )
    )

    val descriptorsById: Map<String, AlgorithmDescriptor> = descriptors.associateBy { it.id }
}

private fun countDefinition(): ParameterDefinition =
    ParameterDefinition(
        name = COUNT_PARAMETER,
        displayName = "Number of values",
        kind = ParameterKind.INTEGER,
        required = true,
        defaultValue = ParameterValue.Integer(MIN_VALUE_COUNT.toLong()),
        minimum = MIN_VALUE_COUNT.toLong(),
        maximum = MAX_VALUE_COUNT.toLong(),
        description = "How many values to generate in one run"
    )

private fun classDefinition(name: String, displayName: String): ParameterDefinition =
    ParameterDefinition(
        name = name,
        displayName = displayName,
        kind = ParameterKind.BOOLEAN,
        required = false,
        defaultValue = ParameterValue.Bool(true),
        description = "Include $displayName in generated passwords"
    )
