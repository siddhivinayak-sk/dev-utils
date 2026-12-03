package com.sk.devutils.util.http

import com.sk.devutils.util.format.JsonYamlDocuments
import com.sk.devutils.util.http.ImportSupport.elements
import com.sk.devutils.util.http.ImportSupport.flag
import com.sk.devutils.util.http.ImportSupport.scalar
import com.sk.devutils.util.http.ImportSupport.text
import java.net.URLDecoder
import java.nio.file.Path
import tools.jackson.databind.JsonNode

data class OpenApiImport(val collection: HttpCollection, val report: ImportReport)

class OpenApiImporter(private val maxBytes: Long = ImportLimits.DEFAULT_MAX_BYTES) {

    fun import(path: Path): OpenApiImport = import(ImportSupport.readFile(path, maxBytes))

    fun import(document: String): OpenApiImport {
        val root = ImportSupport.parseYamlOrJson(document, maxBytes)
        if (!root.isObject) throw ImportException("Not an OpenAPI document: the top-level value is ${ImportSupport.typeName(root)}")
        if (root.has("swagger")) throw ImportException("OpenAPI 2.0 (Swagger) is not supported")
        val version = text(root, "openapi") ?: throw ImportException("Not an OpenAPI document: the \"openapi\" field is missing")
        if (!version.startsWith("3.")) throw ImportException("Unsupported OpenAPI version $version")
        return Run(root, ReportBuilder()).execute()
    }

    private class Run(val root: JsonNode, val report: ReportBuilder) {
        private val schemes = mutableSetOf<String>()

        fun execute(): OpenApiImport {
            val title = text(root.get("info"), "title").orEmpty().ifBlank { "Imported API" }
            val baseUrl = baseUrl()
            val folders = linkedMapOf<String, MutableList<CollectionItem>>()
            val loose = mutableListOf<CollectionItem>()
            val paths = root.get("paths")
            if (paths != null && paths.isObject) {
                for ((path, rawItem) in paths.properties()) {
                    val item = resolve(rawItem) ?: continue
                    for (method in METHODS) {
                        val operation = resolve(item.get(method)) ?: continue
                        val model = request(baseUrl, path, method, item, operation)
                        val tag = elements(operation.get("tags")).firstNotNullOfOrNull { scalar(it) }
                        val target = if (tag == null) loose else folders.getOrPut(tag) { mutableListOf() }
                        target += CollectionItem.Request(model)
                        report.imported("${method.uppercase()} $path")
                    }
                }
            }
            if (root.has("webhooks")) report.ignored("webhooks", "webhooks are not imported")
            val items = folders.map { (tag, list) -> CollectionItem.Folder(tag, list) } + loose
            return OpenApiImport(HttpCollection(title, items), report.build())
        }

        private fun baseUrl(): String {
            val server = elements(root.get("servers")).firstOrNull()
            val url = text(server, "url") ?: return "{{baseUrl}}"
            val variables = server?.get("variables")
            val filled = if (variables != null && variables.isObject) {
                variables.properties().fold(url) { acc, (name, v) -> acc.replace("{$name}", text(v, "default").orEmpty()) }
            } else {
                url
            }
            return filled.trimEnd('/')
        }

        private fun resolve(node: JsonNode?): JsonNode? {
            var current = node ?: return null
            val seen = mutableSetOf<String>()
            while (true) {
                val ref = current.get("\$ref")
                if (ref == null || !ref.isString) return current
                val target = ref.stringValue()
                if (!seen.add(target) || seen.size > MAX_REF_DEPTH) {
                    report.ignored(target, "circular reference")
                    return null
                }
                if (!target.startsWith("#")) {
                    report.ignored(target, "external reference is not fetched")
                    return null
                }
                current = pointer(target) ?: run {
                    report.ignored(target, "reference cannot be resolved")
                    return null
                }
            }
        }

        private fun pointer(ref: String): JsonNode? {
            var node: JsonNode = root
            val parts = ref.removePrefix("#").split('/').filter { it.isNotEmpty() }
            for (part in parts) {
                val key = runCatching { URLDecoder.decode(part, Charsets.UTF_8) }.getOrDefault(part)
                    .replace("~1", "/").replace("~0", "~")
                node = (if (node.isArray) key.toIntOrNull()?.let { node.get(it) } else node.get(key)) ?: return null
            }
            return node
        }

        private fun request(baseUrl: String, path: String, method: String, item: JsonNode, operation: JsonNode): HttpRequestModel {
            val params = linkedMapOf<String, JsonNode>()
            for (list in listOf(item.get("parameters"), operation.get("parameters"))) {
                for (raw in elements(list)) {
                    val p = resolve(raw) ?: continue
                    params["${text(p, "in")}:${text(p, "name")}"] = p
                }
            }
            var url = path
            val query = mutableListOf<HttpField>()
            val headers = mutableListOf<HttpField>()
            val cookies = mutableListOf<HttpField>()
            for (p in params.values) {
                val name = text(p, "name") ?: continue
                val value = valueOf(p)
                val field = HttpField(name, value?.let(::plain).orEmpty(), enabled = value != null || flag(p, "required"))
                when (text(p, "in")) {
                    "query" -> query += field
                    "header" -> headers += field
                    "cookie" -> cookies += field
                    "path" -> url = url.replace("{$name}", if (value != null) plain(value) else "{{$name}}")
                }
            }
            val body = operation.get("requestBody")?.let { resolve(it) }?.let { body(it) } ?: HttpBody.None
            val summary = text(operation, "summary") ?: text(operation, "operationId") ?: "${method.uppercase()} $path"
            return HttpRequestModel(
                name = summary,
                method = method.uppercase(),
                url = baseUrl + url,
                query = query,
                headers = headers,
                cookies = cookies,
                auth = auth(operation),
                body = body
            )
        }

        private fun plain(node: JsonNode): String =
            if (node.isString) node.stringValue() else JsonYamlDocuments.writeJson(node, 0)

        private fun valueOf(p: JsonNode): JsonNode? {
            p.get("example")?.let { return it }
            firstExample(p.get("examples"))?.let { return it }
            return sample(p.get("schema"), 0)
        }

        private fun firstExample(examples: JsonNode?): JsonNode? {
            if (examples == null || !examples.isObject) return null
            val first = examples.properties().firstOrNull()?.value ?: return null
            return resolve(first)?.get("value")
        }

        private fun sample(schemaNode: JsonNode?, depth: Int): JsonNode? {
            val schema = resolve(schemaNode) ?: return null
            if (depth > MAX_SAMPLE_DEPTH) return null
            schema.get("example")?.let { return it }
            schema.get("default")?.let { return it }
            schema.get("enum")?.let { values -> elements(values).firstOrNull()?.let { return it } }
            val properties = schema.get("properties")
            if (properties != null && properties.isObject) {
                val result = ImportSupport.objectNode()
                for ((name, child) in properties.properties()) sample(child, depth + 1)?.let { result.set(name, it) }
                return result
            }
            val all = elements(schema.get("allOf"))
            if (all.isNotEmpty()) {
                val result = ImportSupport.objectNode()
                for (part in all) {
                    val s = sample(part, depth + 1)
                    if (s != null && s.isObject) s.properties().forEach { (k, v) -> result.set(k, v) }
                }
                return result
            }
            if (text(schema, "type") == "array") {
                val result = ImportSupport.arrayNode()
                sample(schema.get("items"), depth + 1)?.let { result.add(it) }
                return result
            }
            return null
        }

        private fun body(requestBody: JsonNode): HttpBody {
            val content = requestBody.get("content")
            if (content == null || !content.isObject) return HttpBody.None
            val entries = content.properties().toList()
            val chosen = entries.firstOrNull { it.key.contains("json") } ?: entries.firstOrNull() ?: return HttpBody.None
            val type = chosen.key
            val media = chosen.value
            val value = media.get("example") ?: firstExample(media.get("examples")) ?: sample(media.get("schema"), 0)
            return when {
                type.startsWith("application/x-www-form-urlencoded") -> HttpBody.Form(formFields(value))
                type.startsWith("multipart/") -> HttpBody.Multipart(
                    formFields(value).map { MultipartPart(it.name, text = it.value) }
                )
                value == null -> HttpBody.Raw("", type)
                else -> HttpBody.Raw(if (value.isString) value.stringValue() else JsonYamlDocuments.writeJson(value, 2), type)
            }
        }

        private fun formFields(value: JsonNode?): List<HttpField> =
            if (value != null && value.isObject) value.properties().map { (k, v) -> HttpField(k, plain(v)) } else emptyList()

        private fun auth(operation: JsonNode): HttpAuth {
            val requirements = operation.get("security") ?: root.get("security")
            val first = elements(requirements).firstOrNull() ?: return HttpAuth.None
            if (!first.isObject) return HttpAuth.None
            val name = first.properties().firstOrNull()?.key ?: return HttpAuth.None
            val scheme = resolve(root.get("components")?.get("securitySchemes")?.get(name))
            if (scheme == null) {
                report.ignored("security scheme $name", "scheme is not defined")
                return HttpAuth.None
            }
            val type = text(scheme, "type")
            if (schemes.add(name)) report.imported("security scheme $name ($type)")
            return when (type) {
                "http" -> when (text(scheme, "scheme")?.lowercase()) {
                    "basic" -> HttpAuth.Basic("", "")
                    "bearer" -> HttpAuth.Bearer("")
                    else -> unsupported(name, "http scheme ${text(scheme, "scheme")}")
                }
                "apiKey" -> when (text(scheme, "in")) {
                    "query" -> HttpAuth.ApiKey(text(scheme, "name").orEmpty(), "", true)
                    "header" -> HttpAuth.ApiKey(text(scheme, "name").orEmpty(), "", false)
                    else -> unsupported(name, "API key in ${text(scheme, "in")}")
                }
                "oauth2", "openIdConnect" -> {
                    if (schemes.add("$name#note")) report.ignored("security scheme $name", "token flow is not imported, a Bearer token is used")
                    HttpAuth.Bearer("")
                }
                else -> unsupported(name, "type $type")
            }
        }

        private fun unsupported(name: String, what: String): HttpAuth {
            report.ignored("security scheme $name", "unsupported: $what")
            return HttpAuth.None
        }
    }

    companion object {
        private val METHODS = listOf("get", "put", "post", "delete", "options", "head", "patch", "trace")
        private const val MAX_REF_DEPTH = 32
        private const val MAX_SAMPLE_DEPTH = 6
    }
}
