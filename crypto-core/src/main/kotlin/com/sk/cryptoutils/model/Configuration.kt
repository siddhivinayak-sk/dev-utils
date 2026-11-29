package com.sk.cryptoutils.model

import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.ParameterValues
import java.time.Instant

data class Configuration(
    val id: ConfigurationId,
    val name: String,
    val description: String?,
    val category: OperationCategory,
    val algorithmId: String,
    val parameters: ParameterValues,
    val keyId: String?,
    val keyMaterial: KeyMaterial?,
    val createdAt: Instant,
    val modifiedAt: Instant
)
