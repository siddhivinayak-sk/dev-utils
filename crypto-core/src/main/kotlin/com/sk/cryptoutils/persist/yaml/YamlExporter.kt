package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.app.VersionInfo
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.model.Configuration
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant

data class ExportOptions(
    val includeSecrets: Boolean,
    val encryptSecrets: Boolean,
    val passphrase: CharArray?
)

data class ExportSummary(
    val configurationCount: Int,
    val secretsIncluded: Boolean,
    val secretsEncrypted: Boolean
)

class YamlExporter(
    private val mapper: ExportYamlMapper = ExportYamlMapper(),
    private val appVersion: String = VersionInfo.applicationVersion,
    private val clock: Clock = Clock.systemUTC(),
    private val random: SecureRandom = SecureRandomFactory.shared()
) {

    fun export(configurations: List<Configuration>, options: ExportOptions): String =
        mapper.write(buildDocument(configurations, options))

    fun buildDocument(configurations: List<Configuration>, options: ExportOptions): ExportDocument {
        validate(options)
        val salt = if (options.encryptSecrets) ConfigurationExportMapping.newKdfSalt(random) else null
        val key = if (salt != null) ConfigurationExportMapping.deriveExportKey(options.passphrase!!, salt) else null
        try {
            val exported = configurations.map { exportConfiguration(it, options, key, salt) }
            return ExportDocument(
                formatVersion = ExportYamlMapper.FORMAT_VERSION,
                appVersion = appVersion,
                exportedAt = Instant.now(clock),
                configurations = exported
            )
        } finally {
            key?.fill(0)
        }
    }

    fun summarize(configurations: List<Configuration>, options: ExportOptions): ExportSummary =
        ExportSummary(
            configurationCount = configurations.size,
            secretsIncluded = options.includeSecrets,
            secretsEncrypted = options.includeSecrets && options.encryptSecrets
        )

    private fun validate(options: ExportOptions) {
        if (options.encryptSecrets) {
            require(options.includeSecrets) { "Encrypt Secrets requires Include Secrets" }
            val passphrase = options.passphrase
            require(passphrase != null && passphrase.size >= MIN_PASSPHRASE_LENGTH) {
                "Export passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
            }
        }
    }

    private fun exportConfiguration(
        configuration: Configuration,
        options: ExportOptions,
        key: ByteArray?,
        salt: ByteArray?
    ): ExportConfiguration =
        ExportConfiguration(
            name = configuration.name,
            description = configuration.description,
            category = configuration.category.name,
            algorithmId = configuration.algorithmId,
            keyId = configuration.keyId,
            parameters = ConfigurationExportMapping.toExportParameters(configuration.parameters),
            publicKey = ConfigurationExportMapping.toExportPublicKey(configuration.keyMaterial),
            secrets = exportSecrets(configuration, options, key, salt),
            createdAt = configuration.createdAt,
            modifiedAt = configuration.modifiedAt
        )

    private fun exportSecrets(
        configuration: Configuration,
        options: ExportOptions,
        key: ByteArray?,
        salt: ByteArray?
    ): Map<String, ExportSecret> {
        val result = sortedMapOf<String, ExportSecret>()
        for (entry in ConfigurationExportMapping.secretRoles(configuration.keyMaterial)) {
            result[entry.role] = when {
                !options.includeSecrets -> ConfigurationExportMapping.excludedSecret()
                options.encryptSecrets ->
                    ConfigurationExportMapping.encryptedSecret(entry.secret, key!!, salt!!, random)
                else -> ConfigurationExportMapping.plaintextSecret(entry.secret)
            }
        }
        return result
    }

    companion object {
        const val MIN_PASSPHRASE_LENGTH = 12
    }
}
