package com.sk.devutils.util.crypto
object CryptoOptionKeys {
    const val ALGORITHM = "algorithm"
    const val DIRECTION = "direction"
    const val INPUT_ENCODING = "inputEncoding"
    const val OUTPUT_ENCODING = "outputEncoding"
    const val KEY = "key"
    const val KEY_ENCODING = "keyEncoding"
    const val KEY_PASSWORD = "keyPassword"
    const val ADDITIONAL_DATA = "additionalData"
    const val ADDITIONAL_DATA_ENCODING = "additionalDataEncoding"
    const val EXPECTED_VALUE = "expectedValue"
    const val EXPECTED_ENCODING = "expectedEncoding"
    const val BYTES_ENCODING = "bytesEncoding"
    const val PARAMETER_PREFIX = "param."
    fun parameterKey(parameterName: String): String = PARAMETER_PREFIX + parameterName
}
