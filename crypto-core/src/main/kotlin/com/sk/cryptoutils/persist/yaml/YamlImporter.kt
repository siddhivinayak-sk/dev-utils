package com.sk.cryptoutils.persist.yaml

import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.model.Configuration
import com.sk.cryptoutils.model.ConfigurationId
import com.sk.cryptoutils.persist.secret.WrongPassphraseException
import com.sk.cryptoutils.persist.store.ConfigurationStore
import tools.jackson.core.JacksonException

class YamlImporter(
    private val mapper: ExportYamlMapper = ExportYamlMapper(),
    private val supportedVersion: Int = ExportYamlMapper.FORMAT_VERSION
) {

    fun preview(text: String): ImportPreview =
        when (val parsed = parse(text)) {
            is ParseResult.Bad -> ImportPreview.Malformed(parsed.line, parsed.column, parsed.reason)
            is ParseResult.Ok -> previewDocument(parsed.document)
        }

    fun decode(text: String, passphrase: CharArray? = null): DecodeOutcome {
        val document = when (val parsed = parse(text)) {
            is ParseResult.Bad -> return DecodeOutcome.Malformed(parsed.line, parsed.column, parsed.reason)
            is ParseResult.Ok -> parsed.document
        }
        if (document.formatVersion > supportedVersion) {
            return DecodeOutcome.UnsupportedVersion(document.formatVersion, supportedVersion)
        }
        if (hasEncryptedSecrets(document) && passphrase == null) {
            return DecodeOutcome.PassphraseRequired(document.configurations.size)
        }
        val key = deriveKey(document, passphrase)
        try {
            val built = ArrayList<Configuration>()
            val invalid = ArrayList<InvalidConfiguration>()
            for (entry in document.configurations) {
                try {
                    built.add(buildConfiguration(entry, key))
                } catch (failure: WrongPassphraseException) {
                    throw failure
                } catch (failure: Exception) {
                    invalid.add(InvalidConfiguration(entry.name, failure.message ?: failure.toString()))
                }
            }
            return DecodeOutcome.Decoded(built, invalid)
        } catch (failure: WrongPassphraseException) {
            return DecodeOutcome.IntegrityFailure("Wrong export passphrase or corrupted secret material")
        } finally {
            key?.fill(0)
        }
    }

    fun import(
        text: String,
        store: ConfigurationStore,
        resolution: DuplicateResolution,
        passphrase: CharArray? = null
    ): ImportResult =
        when (val outcome = decode(text, passphrase)) {
            is DecodeOutcome.Malformed -> ImportResult.Malformed(outcome.line, outcome.column, outcome.reason)
            is DecodeOutcome.UnsupportedVersion ->
                ImportResult.UnsupportedVersion(outcome.fileVersion, outcome.supportedVersion)
            is DecodeOutcome.PassphraseRequired -> ImportResult.PassphraseRequired(outcome.entryCount)
            is DecodeOutcome.IntegrityFailure -> ImportResult.IntegrityFailure(outcome.reason)
            is DecodeOutcome.Decoded -> storeDecoded(outcome, store, resolution)
        }

    private fun storeDecoded(
        decoded: DecodeOutcome.Decoded,
        store: ConfigurationStore,
        resolution: DuplicateResolution
    ): ImportResult {
        val existing = store.loadAll().configurations.associateBy { it.name }
        val taken = HashSet(existing.keys)
        val invalid = ArrayList(decoded.invalid)
        val toStore = ArrayList<ImportedConfiguration>()
        val skipped = ArrayList<ImportedConfiguration>()
        for (configuration in decoded.built) {
            val reason = validate(configuration)
            if (reason != null) {
                invalid.add(InvalidConfiguration(configuration.name, reason))
                continue
            }
            if (!taken.contains(configuration.name)) {
                taken.add(configuration.name)
                toStore.add(ImportedConfiguration(configuration, ImportDisposition.CREATED, configuration.name))
                continue
            }
            resolve(configuration, resolution, existing, taken, toStore, skipped)
        }
        if (toStore.isNotEmpty()) {
            store.inTransaction { transaction ->
                for (item in toStore) transaction.save(item.configuration)
            }
        }
        return ImportResult.Completed(toStore, skipped, invalid, summarize(decoded.built.size, toStore, skipped, invalid))
    }

    private fun resolve(
        configuration: Configuration,
        resolution: DuplicateResolution,
        existing: Map<String, Configuration>,
        taken: MutableSet<String>,
        toStore: MutableList<ImportedConfiguration>,
        skipped: MutableList<ImportedConfiguration>
    ) {
        when (resolution) {
            DuplicateResolution.SKIP ->
                skipped.add(ImportedConfiguration(configuration, ImportDisposition.SKIPPED, configuration.name))
            DuplicateResolution.OVERWRITE -> {
                val id = existing[configuration.name]?.id ?: configuration.id
                toStore.add(
                    ImportedConfiguration(
                        configuration.copy(id = id),
                        ImportDisposition.OVERWRITTEN,
                        configuration.name
                    )
                )
            }
            DuplicateResolution.RENAME -> {
                val renamed = uniqueName(configuration.name, taken)
                taken.add(renamed)
                toStore.add(
                    ImportedConfiguration(
                        configuration.copy(name = renamed),
                        ImportDisposition.RENAMED,
                        configuration.name
                    )
                )
            }
        }
    }

    private fun previewDocument(document: ExportDocument): ImportPreview {
        if (document.formatVersion > supportedVersion) {
            return ImportPreview.UnsupportedVersion(document.formatVersion, supportedVersion)
        }
        val entries = document.configurations.map { entry ->
            ImportEntry(
                name = entry.name,
                category = entry.category,
                algorithmId = entry.algorithmId,
                secretPresent = entry.secrets.values.any { it.present },
                secretEncrypted = entry.secrets.values.any {
                    it.protection == ConfigurationExportMapping.PROTECTION_AESGCM
                }
            )
        }
        return ImportPreview.Ready(
            formatVersion = document.formatVersion,
            appVersion = document.appVersion,
            exportedAt = document.exportedAt,
            entries = entries,
            secretsEncrypted = hasEncryptedSecrets(document)
        )
    }

    private fun buildConfiguration(entry: ExportConfiguration, key: ByteArray?): Configuration {
        val secrets = LinkedHashMap<String, SecretMaterial>()
        for ((role, secret) in entry.secrets) {
            if (!secret.present) continue
            secrets[role] = ConfigurationExportMapping.revealSecret(secret, key)
        }
        return Configuration(
            id = ConfigurationId.random(),
            name = entry.name,
            description = entry.description,
            category = OperationCategory.valueOf(entry.category),
            algorithmId = entry.algorithmId,
            parameters = ConfigurationExportMapping.fromExportParameters(entry.parameters),
            keyId = entry.keyId,
            keyMaterial = ConfigurationExportMapping.toKeyMaterial(entry.publicKey, secrets),
            createdAt = entry.createdAt,
            modifiedAt = entry.modifiedAt
        )
    }

    private fun validate(configuration: Configuration): String? {
        val name = configuration.name
        if (name.isBlank()) return "Name must not be blank"
        if (name.length > MAX_NAME_LENGTH) return "Name must be at most $MAX_NAME_LENGTH characters"
        if (configuration.algorithmId.isBlank()) return "Algorithm must not be blank"
        return null
    }

    private fun uniqueName(base: String, taken: Set<String>): String {
        var counter = 2
        while (true) {
            val suffix = " ($counter)"
            val room = MAX_NAME_LENGTH - suffix.length
            val head = if (base.length > room) base.substring(0, room) else base
            val candidate = head + suffix
            if (!taken.contains(candidate)) return candidate
            counter++
        }
    }

    private fun summarize(
        total: Int,
        toStore: List<ImportedConfiguration>,
        skipped: List<ImportedConfiguration>,
        invalid: List<InvalidConfiguration>
    ): ImportSummary =
        ImportSummary(
            total = total,
            created = toStore.count { it.disposition == ImportDisposition.CREATED },
            overwritten = toStore.count { it.disposition == ImportDisposition.OVERWRITTEN },
            renamed = toStore.count { it.disposition == ImportDisposition.RENAMED },
            skipped = skipped.size,
            invalid = invalid.size
        )

    private fun deriveKey(document: ExportDocument, passphrase: CharArray?): ByteArray? {
        val salt = firstExportSalt(document) ?: return null
        val provided = passphrase ?: return null
        return ConfigurationExportMapping.deriveExportKey(provided, salt)
    }

    private fun firstExportSalt(document: ExportDocument): ByteArray? {
        for (entry in document.configurations) {
            val salt = ConfigurationExportMapping.exportSaltOf(entry.secrets)
            if (salt != null) return salt
        }
        return null
    }

    private fun hasEncryptedSecrets(document: ExportDocument): Boolean =
        document.configurations.any { entry ->
            entry.secrets.values.any { it.protection == ConfigurationExportMapping.PROTECTION_AESGCM }
        }

    private fun parse(text: String): ParseResult =
        try {
            ParseResult.Ok(mapper.read(text))
        } catch (failure: JacksonException) {
            val location = failure.location
            ParseResult.Bad(location.lineNr, location.columnNr, failure.originalMessage ?: failure.toString())
        } catch (failure: Exception) {
            ParseResult.Bad(-1, -1, failure.message ?: failure.toString())
        }

    private sealed interface ParseResult {
        data class Ok(val document: ExportDocument) : ParseResult
        data class Bad(val line: Int, val column: Int, val reason: String) : ParseResult
    }

    companion object {
        const val MAX_NAME_LENGTH = 64
    }
}
