package com.sk.cryptoutils.crypto.spi

enum class ParameterKind {
    TEXT,
    INTEGER,
    BOOLEAN,
    BYTES,
    CHOICE
}

data class ParameterDefinition(
    val name: String,
    val displayName: String,
    val kind: ParameterKind,
    val required: Boolean,
    val defaultValue: ParameterValue? = null,
    val choices: List<String> = emptyList(),
    val minimum: Long? = null,
    val maximum: Long? = null,
    val allowedByteLengths: List<Int> = emptyList(),
    val securityStatus: SecurityStatus = SecurityStatus.SECURE,
    val description: String = "",
    val direction: OperationDirection? = null
)

data class ParameterSchema(val definitions: List<ParameterDefinition> = emptyList()) {

    fun definition(name: String): ParameterDefinition? = definitions.find { it.name == name }

    companion object {
        val EMPTY = ParameterSchema()
    }
}
