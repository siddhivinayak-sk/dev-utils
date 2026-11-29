package com.sk.cryptoutils.model

import java.util.UUID

@JvmInline
value class ConfigurationId(val value: UUID) {

    override fun toString(): String = value.toString()

    companion object {
        fun random(): ConfigurationId = ConfigurationId(UUID.randomUUID())

        fun parse(text: String): ConfigurationId = ConfigurationId(UUID.fromString(text))
    }
}
