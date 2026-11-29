package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId

interface ConfigurationRepository : AutoCloseable {

    fun schemaVersion(): Int

    fun loadAll(): ConfigurationLoad

    fun findById(id: ConfigurationId): Configuration?

    fun findByCategory(category: OperationCategory): List<Configuration>

    fun save(configuration: Configuration): Configuration

    fun delete(id: ConfigurationId)
}
