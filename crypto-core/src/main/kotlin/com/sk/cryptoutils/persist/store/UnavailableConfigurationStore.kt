package com.sk.cryptoutils.persist.store

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId

class UnavailableConfigurationStore(val cause: Throwable) : ConfigurationRepository {

    override fun schemaVersion(): Int = SchemaMigrator.CURRENT_SCHEMA_VERSION

    override fun loadAll(): ConfigurationLoad = ConfigurationLoad(emptyList(), emptyList())

    override fun findById(id: ConfigurationId): Configuration? = null

    override fun findByCategory(category: OperationCategory): List<Configuration> = emptyList()

    override fun save(configuration: Configuration): Configuration = throw unavailable()

    override fun delete(id: ConfigurationId) = throw unavailable()

    override fun close() = Unit

    private fun unavailable(): IllegalStateException =
        IllegalStateException(UNAVAILABLE_MESSAGE, cause)

    companion object {
        const val UNAVAILABLE_MESSAGE: String =
            "The configuration store is unavailable because the DuckDB native library could not be loaded"
    }
}
