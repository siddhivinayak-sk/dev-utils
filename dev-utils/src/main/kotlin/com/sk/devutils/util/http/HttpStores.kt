package com.sk.devutils.util.http

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

data class HttpHistoryEntry(
    val id: String,
    val timestamp: Instant,
    val request: HttpRequestModel,
    val status: Int?,
    val failure: HttpFailure?,
    val elapsedMillis: Long
)

class HttpHistory(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    private val items = ArrayDeque<HttpHistoryEntry>()

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    @Synchronized
    fun record(
        request: HttpRequestModel,
        status: Int?,
        failure: HttpFailure?,
        elapsedMillis: Long,
        timestamp: Instant = Instant.now()
    ): HttpHistoryEntry {
        val entry = HttpHistoryEntry(UUID.randomUUID().toString(), timestamp, request, status, failure, elapsedMillis)
        items.addFirst(entry)
        while (items.size > maxEntries) items.removeLast()
        return entry
    }

    @Synchronized
    fun entries(includeSecrets: Boolean = false): List<HttpHistoryEntry> =
        items.map { if (includeSecrets) it else it.copy(request = SecretMasker.mask(it.request)) }

    @Synchronized
    fun remove(id: String) {
        items.removeAll { it.id == id }
    }

    @Synchronized
    fun clear() = items.clear()

    @Synchronized
    fun save(path: Path, includeSecrets: Boolean = false) {
        writeText(path, toJson(includeSecrets).toPrettyString())
    }

    @Synchronized
    fun toJson(includeSecrets: Boolean = false): com.fasterxml.jackson.databind.node.ObjectNode {
        val root = HttpModelJson.mapper.createObjectNode()
        root.put("format", HISTORY_FORMAT)
        val array = root.putArray("entries")
        entries(includeSecrets).forEach { entry ->
            val node = array.addObject()
            node.put("id", entry.id).put("timestamp", entry.timestamp.toString())
            node.put("elapsedMillis", entry.elapsedMillis)
            entry.status?.let { node.put("status", it) }
            entry.failure?.let { node.put("failureStage", it.stage.name).put("failureMessage", it.message) }
            node.set<com.fasterxml.jackson.databind.JsonNode>("request", HttpModelJson.toJson(entry.request, includeSecrets))
        }
        return root
    }

    @Synchronized
    fun load(path: Path) {
        val root = HttpModelJson.mapper.readTree(Files.readString(path, StandardCharsets.UTF_8))
        readJson(root)
    }

    @Synchronized
    fun readJson(root: com.fasterxml.jackson.databind.JsonNode) {
        require(root.get("format")?.asText() == HISTORY_FORMAT) { "Not a Dev Utils HTTP history file" }
        items.clear()
        root.get("entries")?.forEach { node ->
            val stage = node.get("failureStage")?.asText()?.let { name -> FailureStage.entries.firstOrNull { it.name == name } }
            items.addLast(
                HttpHistoryEntry(
                    id = node.get("id")?.asText() ?: UUID.randomUUID().toString(),
                    timestamp = Instant.parse(node.get("timestamp").asText()),
                    request = HttpModelJson.fromJson(node.get("request")),
                    status = node.get("status")?.asInt(),
                    failure = stage?.let { HttpFailure(it, node.get("failureMessage")?.asText().orEmpty()) },
                    elapsedMillis = node.get("elapsedMillis")?.asLong() ?: 0
                )
            )
        }
        while (items.size > maxEntries) items.removeLast()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 500
        private const val HISTORY_FORMAT = "devutils-http-history"
    }
}

sealed interface CollectionItem {
    val name: String

    data class Folder(override val name: String, val items: List<CollectionItem> = emptyList()) : CollectionItem
    data class Request(val model: HttpRequestModel) : CollectionItem {
        override val name: String get() = model.name
    }
}

data class HttpCollection(val name: String, val items: List<CollectionItem> = emptyList()) {
    fun requests(): List<HttpRequestModel> = flatten(items)

    private fun flatten(list: List<CollectionItem>): List<HttpRequestModel> = list.flatMap {
        when (it) {
            is CollectionItem.Folder -> flatten(it.items)
            is CollectionItem.Request -> listOf(it.model)
        }
    }
}

object CollectionFiles {
    private const val FORMAT = "devutils-http-collection"

    fun write(path: Path, collection: HttpCollection, includeSecrets: Boolean = false) {
        val root = HttpModelJson.mapper.createObjectNode()
        root.put("format", FORMAT).put("version", 1).put("name", collection.name)
        val array = root.putArray("items")
        collection.items.forEach { array.add(itemJson(it, includeSecrets)) }
        writeText(path, root.toPrettyString())
    }

    fun read(path: Path): HttpCollection {
        val root = HttpModelJson.mapper.readTree(Files.readString(path, StandardCharsets.UTF_8))
        require(root.get("format")?.asText() == FORMAT) { "Not a Dev Utils HTTP collection file" }
        return HttpCollection(root.get("name")?.asText().orEmpty(), root.get("items")?.map(::readItem).orEmpty())
    }

    internal fun itemJson(item: CollectionItem, includeSecrets: Boolean): com.fasterxml.jackson.databind.node.ObjectNode {
        val node = HttpModelJson.mapper.createObjectNode()
        when (item) {
            is CollectionItem.Folder -> {
                node.put("type", "folder").put("name", item.name)
                val array = node.putArray("items")
                item.items.forEach { array.add(itemJson(it, includeSecrets)) }
            }
            is CollectionItem.Request -> {
                node.put("type", "request")
                node.set<com.fasterxml.jackson.databind.JsonNode>("request", HttpModelJson.toJson(item.model, includeSecrets))
            }
        }
        return node
    }

    internal fun readItem(node: com.fasterxml.jackson.databind.JsonNode): CollectionItem =
        if (node.get("type")?.asText() == "folder") {
            CollectionItem.Folder(node.get("name")?.asText().orEmpty(), node.get("items")?.map(::readItem).orEmpty())
        } else {
            CollectionItem.Request(HttpModelJson.fromJson(node.get("request")))
        }
}

object EnvironmentFiles {
    private const val FORMAT = "devutils-http-environments"

    fun write(path: Path, set: EnvironmentSet, includeSecrets: Boolean = false) {
        val root = HttpModelJson.environmentsToJson(set, includeSecrets)
        root.put("format", FORMAT)
        writeText(path, root.toPrettyString())
    }

    fun read(path: Path): EnvironmentSet {
        val root = HttpModelJson.mapper.readTree(Files.readString(path, StandardCharsets.UTF_8))
        require(root.get("format")?.asText() == FORMAT) { "Not a Dev Utils HTTP environments file" }
        return HttpModelJson.environmentsFromJson(root)
    }
}

private fun writeText(path: Path, text: String) {
    path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
    Files.writeString(path, text, StandardCharsets.UTF_8)
}
