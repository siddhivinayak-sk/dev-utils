package com.sk.devutils.util.spi

enum class InputKind(val acceptsBinary: Boolean) {
    TEXT(false),
    BINARY(true),
    TEXT_OR_FILE(true),
    IMAGE(true),
    DUAL_TEXT(false),
    NONE(false)
}
