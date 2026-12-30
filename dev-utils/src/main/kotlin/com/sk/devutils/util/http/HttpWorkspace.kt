package com.sk.devutils.util.http

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.sk.devutils.util.http.oauth.OAuthTokenSet
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

class HttpOAuthProfile(
    val id: String = UUID.randomUUID().toString(),
    @Volatile var name: String,
    @Volatile var configuration: ObjectNode = HttpModelJson.mapper.createObjectNode()
) {
    @Volatile var tokens: OAuthTokenSet? = null
    @Volatile var tokenEnvironment: Map<String, String>? = null
    @Volatile var tokenConfiguration: ObjectNode? = null
    override fun toString(): String = name
}

internal object HttpWorkspace {
    const val SECRETS_KEY = "http-workspace-secrets"

    fun write(path: Path, session: HttpClientSession): ObjectNode {
        val root = json(session)
        Files.createDirectories(path.toAbsolutePath().parent)
        val temporary = Files.createTempFile(path.toAbsolutePath().parent, "http-workspace-", ".tmp")
        try {
            Files.writeString(temporary, root.toPrettyString())
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
        return secrets(root, json(session, true))
    }

    fun json(session: HttpClientSession, includeSecrets: Boolean = false): ObjectNode = HttpModelJson.mapper.createObjectNode().apply {
        put("format", "devutils-http-workspace")
        put("version", 1)
        set<JsonNode>("environments", HttpModelJson.environmentsToJson(session.environments, includeSecrets))
        set<JsonNode>("history", session.history.toJson(false))
        val groups = putArray("collections")
        session.collections.forEach { collection ->
            val group = groups.addObject().put("name", collection.name)
            val items = group.putArray("items")
            collection.items.forEach { items.add(CollectionFiles.itemJson(it, includeSecrets)) }
        }
        val profiles = putArray("oauthProfiles")
        session.oauthProfiles.forEach { profile ->
            profiles.addObject().put("id", profile.id).put("name", profile.name).set<JsonNode>("configuration",
                if (includeSecrets) profile.configuration.deepCopy().apply { remove(RUNTIME_FIELDS) }
                else persistentConfiguration(profile.configuration))
        }
    }

    fun secrets(safe: JsonNode, raw: JsonNode): ObjectNode =
        HttpModelJson.mapper.createObjectNode().also { collect(safe, raw, "", it) }

    private fun collect(safe: JsonNode, raw: JsonNode?, pointer: String, target: ObjectNode) {
        when {
            raw == null -> Unit
            safe.isObject -> safe.properties().forEach { (name, value) ->
                collect(value, raw.get(name), "$pointer/${name.replace("~", "~0").replace("/", "~1")}", target)
            }
            safe.isArray -> safe.forEachIndexed { index, item -> collect(item, raw.get(index), "$pointer/$index", target) }
            safe.isTextual && raw.isTextual && safe.asText() != raw.asText() ->
                target.putObject(pointer).put("masked", safe.asText()).put("value", raw.asText())
        }
    }

    private fun applySecrets(root: JsonNode, secrets: JsonNode) {
        secrets.properties().forEach { (pointer, secret) ->
            val separator = pointer.lastIndexOf('/')
            val parent = root.at(pointer.substring(0, separator))
            val name = pointer.substring(separator + 1).replace("~1", "/").replace("~0", "~")
            val masked = secret.path("masked").asText()
            val value = secret.path("value").asText()
            when {
                parent is ObjectNode && parent.path(name).isTextual && parent.path(name).asText() == masked -> parent.put(name, value)
                parent is ArrayNode && name.toIntOrNull()?.let { parent.path(it).asText(null) == masked } == true ->
                    parent.set(name.toInt(), parent.textNode(value))
            }
        }
    }

    fun read(path: Path, session: HttpClientSession, secrets: JsonNode? = null) {
        val root = HttpModelJson.mapper.readTree(Files.readString(path))
        secrets?.let { applySecrets(root, it) }
        require(root.path("format").asText() == "devutils-http-workspace" && root.path("version").asInt() == 1) {
            "Unsupported HTTP workspace file."
        }
        session.environments = HttpModelJson.environmentsFromJson(root.path("environments"))
        session.history.readJson(root.path("history"))
        session.collections.clear()
        root.path("collections").forEach {
            session.collections += HttpCollection(it.path("name").asText(), it.path("items").map(CollectionFiles::readItem))
        }
        session.oauthProfiles.clear()
        session.oauthProfiles += readProfiles(root.path("oauthProfiles"))
    }

    fun readProfiles(profiles: JsonNode): List<HttpOAuthProfile> {
        require(profiles.isArray) { "OAuth profiles must be a JSON array." }
        val result = profiles.map {
            val config = it.path("configuration")
            val id = it.path("id").asText()
            val name = it.path("name").asText()
            require(config.isObject && id.isNotBlank() && name.isNotBlank()) { "Invalid OAuth profile configuration." }
            HttpOAuthProfile(id, name, config.deepCopy<ObjectNode>())
        }
        require(result.map { it.id }.distinct().size == result.size && result.map { it.name }.distinct().size == result.size) {
            "OAuth profile names and IDs must be unique."
        }
        return result
    }

    fun persistentConfiguration(configuration: ObjectNode): ObjectNode = configuration.deepCopy().apply {
        remove(RUNTIME_FIELDS)
        listOf("issuer", "tokenUrl", "authorizationUrl", "deviceUrl", "revocationUrl", "introspectionUrl").forEach { name ->
            get(name)?.takeIf { it.isTextual }?.let { put(name, SecretMasker.maskUrl(it.asText())) }
        }
        listOf("clientSecret", "username", "password", "refreshToken", "subjectToken", "actorToken", "gatewayCookies").forEach { name ->
            get(name)?.takeIf { it.isTextual }?.let { put(name, SecretMasker.mask(it.asText()).takeUnless { value -> value == SecretMasker.MASK }.orEmpty()) }
        }
        listOf("tokenHeaders", "tokenFields", "tokenQuery", "authorizationParameters").forEach { group ->
            path(group).forEach { entry ->
                if (entry is ObjectNode) {
                    val field = HttpField(entry.path("name").asText(), entry.path("value").asText())
                    val safe = if (group == "tokenHeaders") SecretMasker.maskHeaders(listOf(field)).single().value
                        else SecretMasker.mask(HttpRequestModel(query = listOf(field))).query.single().value
                    entry.put("value", safe.takeUnless { it == SecretMasker.MASK }.orEmpty())
                }
            }
        }
    }

    private val RUNTIME_FIELDS = listOf("accessToken", "idToken", "tokens", "rawResponse")
}
