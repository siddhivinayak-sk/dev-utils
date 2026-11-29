package com.sk.cryptoutils.persist.yaml

import org.snakeyaml.engine.v2.api.LoadSettings
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.dataformat.yaml.YAMLWriteFeature

class ExportYamlMapper {

    private val mapper: YAMLMapper = buildMapper()

    fun write(document: ExportDocument): String = mapper.writeValueAsString(document)

    fun read(text: String): ExportDocument = mapper.readValue(text, ExportDocument::class.java)

    companion object {
        const val FORMAT_VERSION = 1
        const val MAX_DOCUMENT_BYTES = 10 * 1024 * 1024
        const val MAX_ALIAS_EXPANSION = 50

        private fun buildMapper(): YAMLMapper {
            val loadSettings = LoadSettings.builder()
                .setCodePointLimit(MAX_DOCUMENT_BYTES)
                .setMaxAliasesForCollections(MAX_ALIAS_EXPANSION)
                .setAllowRecursiveKeys(false)
                .build()
            val factory = YAMLFactory.builder()
                .loadSettings(loadSettings)
                .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
                .disable(YAMLWriteFeature.USE_NATIVE_TYPE_ID)
                .build()
            return YAMLMapper.builder(factory)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build()
        }
    }
}
