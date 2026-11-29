package com.sk.cryptoutils.crypto.spi

sealed interface ParameterValue {
    data class Text(val value: String) : ParameterValue
    data class Integer(val value: Long) : ParameterValue
    data class Bool(val value: Boolean) : ParameterValue
    data class Bytes(val value: ByteArray, val encoding: DataEncoding) : ParameterValue
    data class Choice(val value: String) : ParameterValue
}

data class ParameterValues(val values: Map<String, ParameterValue> = emptyMap()) {

    operator fun get(name: String): ParameterValue? = values[name]

    fun textValue(name: String): String? = (values[name] as? ParameterValue.Text)?.value

    fun integerValue(name: String): Long? = (values[name] as? ParameterValue.Integer)?.value

    fun boolValue(name: String): Boolean? = (values[name] as? ParameterValue.Bool)?.value

    fun bytesValue(name: String): ParameterValue.Bytes? = values[name] as? ParameterValue.Bytes

    fun choiceValue(name: String): String? = (values[name] as? ParameterValue.Choice)?.value

    companion object {
        val EMPTY = ParameterValues()
    }
}
