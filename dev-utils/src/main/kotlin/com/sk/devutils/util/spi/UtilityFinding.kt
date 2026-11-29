package com.sk.devutils.util.spi

data class UtilityFinding(
    val optionKey: String?,
    val reason: String,
    val allowedValues: List<String>,
    val position: TextPosition?
)
