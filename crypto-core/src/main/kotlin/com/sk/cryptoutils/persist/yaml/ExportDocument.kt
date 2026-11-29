package com.sk.cryptoutils.persist.yaml

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import java.time.Instant

@JsonPropertyOrder("formatVersion", "appVersion", "exportedAt", "configurations")
data class ExportDocument @JsonCreator(mode = JsonCreator.Mode.PROPERTIES) constructor(
    @param:JsonProperty("formatVersion") val formatVersion: Int,
    @param:JsonProperty("appVersion") val appVersion: String,
    @param:JsonProperty("exportedAt") val exportedAt: Instant,
    @param:JsonProperty("configurations") val configurations: List<ExportConfiguration>
)

@JsonPropertyOrder(
    "name",
    "description",
    "category",
    "algorithmId",
    "keyId",
    "parameters",
    "publicKey",
    "secrets",
    "createdAt",
    "modifiedAt"
)
data class ExportConfiguration @JsonCreator(mode = JsonCreator.Mode.PROPERTIES) constructor(
    @param:JsonProperty("name") val name: String,
    @param:JsonProperty("description") val description: String?,
    @param:JsonProperty("category") val category: String,
    @param:JsonProperty("algorithmId") val algorithmId: String,
    @param:JsonProperty("keyId") val keyId: String?,
    @param:JsonProperty("parameters") val parameters: Map<String, ExportParameter>,
    @param:JsonProperty("publicKey") val publicKey: ExportPublicKey?,
    @param:JsonProperty("secrets") val secrets: Map<String, ExportSecret>,
    @param:JsonProperty("createdAt") val createdAt: Instant,
    @param:JsonProperty("modifiedAt") val modifiedAt: Instant
)

@JsonPropertyOrder("type", "value", "encoding")
data class ExportParameter @JsonCreator(mode = JsonCreator.Mode.PROPERTIES) constructor(
    @param:JsonProperty("type") val type: String,
    @param:JsonProperty("value") val value: String,
    @param:JsonProperty("encoding") val encoding: String? = null
)

@JsonPropertyOrder("format", "value", "fingerprintSha256")
data class ExportPublicKey @JsonCreator(mode = JsonCreator.Mode.PROPERTIES) constructor(
    @param:JsonProperty("format") val format: String,
    @param:JsonProperty("value") val value: String,
    @param:JsonProperty("fingerprintSha256") val fingerprintSha256: String
)

@JsonPropertyOrder("present", "protection", "format", "value", "kdfSalt", "nonce")
data class ExportSecret @JsonCreator(mode = JsonCreator.Mode.PROPERTIES) constructor(
    @param:JsonProperty("present") val present: Boolean,
    @param:JsonProperty("protection") val protection: String?,
    @param:JsonProperty("format") val format: String?,
    @param:JsonProperty("value") val value: String?,
    @param:JsonProperty("kdfSalt") val kdfSalt: String?,
    @param:JsonProperty("nonce") val nonce: String?
)
