package com.sk.devutils.util.http

import com.sk.devutils.util.http.ImportSupport.elements
import com.sk.devutils.util.http.ImportSupport.flag
import com.sk.devutils.util.http.ImportSupport.scalar
import com.sk.devutils.util.http.ImportSupport.text
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths
import tools.jackson.databind.JsonNode

data class PostmanCollectionImport(
    val collection: HttpCollection,
    val variables: HttpEnvironment,
    val report: ImportReport
)

data class PostmanEnvironmentImport(val environment: HttpEnvironment, val report: ImportReport)

class PostmanImporter(private val maxBytes: Long = ImportLimits.DEFAULT_MAX_BYTES) {

    fun importCollection(path: Path): PostmanCollectionImport = importCollection(ImportSupport.readFile(path, maxBytes))

    fun importEnvironment(path: Path): PostmanEnvironmentImport = importEnvironment(ImportSupport.readFile(path, maxBytes))

    fun importCollection(document: String): PostmanCollectionImport {
        val root = ImportSupport.parseJson(document, maxBytes)
        if (!root.isObject) throw ImportException("Not a Postman collection: the top-level value is ${ImportSupport.typeName(root)}")
        val info = root.get("info")
        if (info == null || !info.isObject) {
            if (root.has("requests") || root.has("order")) throw ImportException("Postman Collection v1 is not supported")
            throw ImportException("Not a Postman collection: the \"info\" object is missing")
        }
        checkSchema(text(info, "schema"))
        val report = ReportBuilder()
        report.note(SCRIPTS_NOTE)
        val variables = linkedMapOf<String, EnvVariable>()
        readVariables(root.get("variable"), variables, report, "collection variable")
        reportEvents(root, "collection", report)
        val context = Context(report, variables)
        val name = text(info, "name").orEmpty().ifBlank { "Imported collection" }
        val items = readItems(root.get("item"), root.get("auth"), "", context)
        val environment = HttpEnvironment("$name variables", variables.values.toList())
        return PostmanCollectionImport(HttpCollection(name, items), environment, report.build())
    }

    fun importEnvironment(document: String): PostmanEnvironmentImport {
        val root = ImportSupport.parseJson(document, maxBytes)
        if (!root.isObject) throw ImportException("Not a Postman environment: the top-level value is ${ImportSupport.typeName(root)}")
        if (root.has("info")) {
            throw ImportException("Not a Postman environment: found a collection with schema ${text(root.get("info"), "schema") ?: "unknown"}")
        }
        val values = root.get("values")
        if (values == null || !values.isArray) throw ImportException("Not a Postman environment: the \"values\" array is missing")
        val report = ReportBuilder()
        val variables = linkedMapOf<String, EnvVariable>()
        readVariables(values, variables, report, "variable")
        val name = text(root, "name").orEmpty().ifBlank { "Imported environment" }
        return PostmanEnvironmentImport(HttpEnvironment(name, variables.values.toList()), report.build())
    }

    private class Context(val report: ReportBuilder, val variables: MutableMap<String, EnvVariable>) {
        var sawDescription = false
    }

    private fun checkSchema(schema: String?) {
        if (schema == null) throw ImportException("Not a Postman collection: info.schema is missing")
        val match = SCHEMA_VERSION.find(schema) ?: throw ImportException("Not a Postman collection: unknown schema $schema")
        val major = match.groupValues[1].toInt()
        val minor = match.groupValues[2].toInt()
        if (major == 1) throw ImportException("Postman Collection v1 is not supported")
        if (major != 2 || minor > 1) throw ImportException("Unsupported Postman collection schema $schema")
    }

    private fun readVariables(
        array: JsonNode?,
        into: MutableMap<String, EnvVariable>,
        report: ReportBuilder,
        label: String
    ) {
        for (entry in elements(array)) {
            val key = text(entry, "key") ?: text(entry, "id")
            if (key == null) {
                report.ignored(label, "entry without a key")
                continue
            }
            if (flag(entry, "disabled") || (entry.has("enabled") && !flag(entry, "enabled"))) {
                report.ignored("$label $key", "disabled")
                continue
            }
            val secret = text(entry, "type") == "secret"
            into[key] = EnvVariable(key, text(entry, "value").orEmpty(), secret)
            report.imported("$label $key" + if (secret) " (secret)" else "")
        }
    }

    private fun reportEvents(node: JsonNode, where: String, report: ReportBuilder) {
        for (event in elements(node.get("event"))) {
            val kind = when (text(event, "listen")) {
                "prerequest" -> "pre-request script"
                "test" -> "test script"
                else -> "script"
            }
            report.ignored("$where $kind", "scripts are not executed")
        }
    }

    private fun readItems(array: JsonNode?, inheritedAuth: JsonNode?, parent: String, context: Context): List<CollectionItem> =
        elements(array).mapNotNull { item ->
            val name = text(item, "name").orEmpty()
            val path = if (parent.isEmpty()) name else "$parent/$name"
            if (item.has("item")) {
                val auth = item.get("auth") ?: inheritedAuth
                readVariables(item.get("variable"), context.variables, context.report, "folder variable")
                reportEvents(item, path, context.report)
                context.report.imported("folder $path")
                CollectionItem.Folder(name, readItems(item.get("item"), auth, path, context))
            } else {
                readRequest(item, name, path, inheritedAuth, context)
            }
        }

    private fun readRequest(item: JsonNode, name: String, path: String, inheritedAuth: JsonNode?, context: Context): CollectionItem? {
        val request = item.get("request")
        if (request == null || request.isNull) {
            context.report.ignored(path, "item has no request")
            return null
        }
        reportEvents(item, path, context.report)
        if (item.has("protocolProfileBehavior")) context.report.ignored(path, "unsupported settings: protocolProfileBehavior")
        if (!context.sawDescription && (item.has("description") || request.has("description"))) {
            context.sawDescription = true
            context.report.note("Descriptions are not stored by the HTTP request model and were not imported")
        }
        val headers = readHeaders(request.get("header"))
        val authNode = request.get("auth") ?: inheritedAuth
        val (url, query) = readUrl(if (request.isString) request else request.get("url"))
        val model = HttpRequestModel(
            name = name,
            method = (if (request.isString) "GET" else text(request, "method") ?: "GET").uppercase(),
            url = url,
            query = query,
            headers = headers,
            auth = authNode?.let { readAuth(it, path, context.report) } ?: HttpAuth.None,
            body = request.get("body")?.let { readBody(it, headers, path, context.report) } ?: HttpBody.None
        )
        context.report.imported("request $path")
        return CollectionItem.Request(model)
    }

    private fun readHeaders(array: JsonNode?): List<HttpField> = elements(array).mapNotNull { entry ->
        val key = text(entry, "key") ?: return@mapNotNull null
        HttpField(key, text(entry, "value").orEmpty(), !flag(entry, "disabled"))
    }

    private fun readUrl(node: JsonNode?): Pair<String, List<HttpField>> {
        if (node == null || node.isNull) return "" to emptyList()
        if (node.isString) return node.stringValue() to emptyList()
        val raw = text(node, "raw") ?: buildRaw(node)
        val query = elements(node.get("query")).map { entry ->
            HttpField(text(entry, "key").orEmpty(), text(entry, "value").orEmpty(), !flag(entry, "disabled"))
        }
        if (query.isEmpty()) return raw to emptyList()
        return raw.substringBefore('?') to query
    }

    private fun buildRaw(node: JsonNode): String {
        val host = node.get("host").let { if (it != null && it.isArray) elements(it).joinToString(".") { part -> scalar(part).orEmpty() } else scalar(it).orEmpty() }
        val path = node.get("path").let { if (it != null && it.isArray) elements(it).joinToString("/") { part -> scalar(part).orEmpty() } else scalar(it).orEmpty() }
        val protocol = text(node, "protocol")?.let { "$it://" }.orEmpty()
        val port = text(node, "port")?.let { ":$it" }.orEmpty()
        return protocol + host + port + if (path.isEmpty()) "" else "/$path"
    }

    private fun contentTypeOf(headers: List<HttpField>): String? =
        headers.firstOrNull { it.enabled && it.name.equals("Content-Type", ignoreCase = true) }?.value

    private fun readBody(body: JsonNode, headers: List<HttpField>, path: String, report: ReportBuilder): HttpBody {
        val headerType = contentTypeOf(headers)
        return when (val mode = text(body, "mode")) {
            null -> HttpBody.None
            "raw" -> {
                val language = text(body.get("options")?.get("raw"), "language")
                HttpBody.Raw(text(body, "raw").orEmpty(), headerType ?: LANGUAGE_TYPES[language] ?: "text/plain")
            }
            "urlencoded" -> HttpBody.Form(readFields(body.get("urlencoded")))
            "formdata" -> HttpBody.Multipart(readParts(body.get("formdata"), path, report))
            "file" -> {
                val src = text(body.get("file"), "src")
                if (src.isNullOrEmpty()) {
                    report.ignored(path, "binary body without a file")
                    HttpBody.None
                } else {
                    toPath(src, path, report)?.let { HttpBody.Binary(it, headerType ?: "application/octet-stream") } ?: HttpBody.None
                }
            }
            "graphql" -> {
                val graphql = body.get("graphql")
                HttpBody.GraphQl(text(graphql, "query").orEmpty(), graphql?.get("variables")?.let { variablesText(it) }.orEmpty())
            }
            else -> {
                report.ignored(path, "unsupported body mode '$mode'")
                HttpBody.None
            }
        }
    }

    private fun variablesText(node: JsonNode): String =
        if (node.isString) node.stringValue() else com.sk.devutils.util.format.JsonYamlDocuments.writeJson(node, 2)

    private fun readFields(array: JsonNode?): List<HttpField> = elements(array).mapNotNull { entry ->
        val key = text(entry, "key") ?: return@mapNotNull null
        HttpField(key, text(entry, "value").orEmpty(), !flag(entry, "disabled"))
    }

    private fun readParts(array: JsonNode?, path: String, report: ReportBuilder): List<MultipartPart> =
        elements(array).mapNotNull { entry ->
            val key = text(entry, "key") ?: return@mapNotNull null
            if (flag(entry, "disabled")) {
                report.ignored("$path form-data $key", "disabled")
                return@mapNotNull null
            }
            if (text(entry, "type") == "file") {
                val src = entry.get("src").let { if (it != null && it.isArray) scalar(elements(it).firstOrNull()) else scalar(it) }
                if (src.isNullOrEmpty()) {
                    report.ignored("$path form-data $key", "file part without a file")
                    return@mapNotNull null
                }
                val file = toPath(src, path, report) ?: return@mapNotNull null
                MultipartPart(key, file = file, fileName = file.fileName?.toString(), contentType = text(entry, "contentType"))
            } else {
                MultipartPart(key, text = text(entry, "value").orEmpty(), contentType = text(entry, "contentType"))
            }
        }

    private fun toPath(src: String, path: String, report: ReportBuilder): Path? =
        try {
            Paths.get(src)
        } catch (failure: InvalidPathException) {
            report.ignored(path, "invalid file path '$src'")
            null
        }

    private fun attributes(auth: JsonNode, type: String): Map<String, String> {
        val node = auth.get(type) ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        if (node.isArray) {
            for (entry in elements(node)) text(entry, "key")?.let { result[it] = text(entry, "value").orEmpty() }
        } else if (node.isObject) {
            for ((key, value) in node.properties()) result[key] = scalar(value).orEmpty()
        }
        return result
    }

    private fun readAuth(auth: JsonNode, path: String, report: ReportBuilder): HttpAuth {
        val type = text(auth, "type") ?: return HttpAuth.None
        val a = attributes(auth, type)
        return when (type) {
            "noauth" -> HttpAuth.None
            "basic" -> HttpAuth.Basic(a["username"].orEmpty(), a["password"].orEmpty())
            "bearer" -> HttpAuth.Bearer(a["token"].orEmpty())
            "apikey" -> HttpAuth.ApiKey(a["key"].orEmpty(), a["value"].orEmpty(), a["in"] == "query")
            "digest" -> HttpAuth.Digest(a["username"].orEmpty(), a["password"].orEmpty())
            "oauth1" -> {
                if (a["addParamsToHeader"] == "false") {
                    report.ignored("$path authentication", "OAuth 1 parameters are sent in the Authorization header")
                }
                if (!a["realm"].isNullOrEmpty()) report.ignored("$path authentication", "OAuth 1 realm is not imported")
                HttpAuth.OAuth1(
                    a["consumerKey"].orEmpty(), a["consumerSecret"].orEmpty(), a["token"].orEmpty(),
                    a["tokenSecret"].orEmpty(), a["signatureMethod"].orEmpty().ifEmpty { "HMAC-SHA1" }
                )
            }
            "hawk" -> {
                listOf("nonce", "timestamp", "app", "delegation", "user").forEach { name ->
                    if (!a[name].isNullOrEmpty()) report.ignored("$path authentication", "Hawk $name is not imported")
                }
                HttpAuth.Hawk(
                    a["authId"].orEmpty(), a["authKey"].orEmpty(), a["algorithm"].orEmpty().ifEmpty { "sha256" },
                    a["extraData"].orEmpty(), a["includePayloadHash"].equals("true", ignoreCase = true)
                )
            }
            "edgegrid" -> {
                listOf("nonce", "timestamp", "baseURL").forEach { name ->
                    if (!a[name].isNullOrEmpty()) report.ignored("$path authentication", "EdgeGrid $name is not imported")
                }
                val maximum = a["maxBodySize"]
                val parsed = maximum?.toIntOrNull()
                if (!maximum.isNullOrEmpty() && (parsed == null || parsed < 0)) {
                    report.ignored("$path authentication", "Invalid EdgeGrid maxBodySize")
                }
                HttpAuth.EdgeGrid(
                    a["clientToken"].orEmpty(), a["clientSecret"].orEmpty(), a["accessToken"].orEmpty(),
                    a["headersToSign"].orEmpty().split(',').map(String::trim).filter(String::isNotEmpty),
                    parsed?.takeIf { it >= 0 } ?: 131072
                )
            }
            "awsv4" -> HttpAuth.AwsSigV4(
                a["accessKey"].orEmpty(),
                a["secretKey"].orEmpty(),
                a["region"].orEmpty(),
                a["service"].orEmpty(),
                a["sessionToken"]?.ifEmpty { null }
            )
            "oauth2" -> {
                report.ignored("$path authentication", "OAuth 2.0 grant settings are not imported, the access token is used as a Bearer token")
                HttpAuth.Bearer(a["accessToken"].orEmpty())
            }
            else -> {
                report.ignored("$path authentication", "unsupported authentication type '$type'")
                HttpAuth.None
            }
        }
    }

    companion object {
        const val SCRIPTS_NOTE = "Scripts, tests and pre-request scripts are ignored"
        private val SCHEMA_VERSION = Regex("""/collection/v(\d+)\.(\d+)""")
        private val LANGUAGE_TYPES = mapOf(
            "json" to "application/json",
            "xml" to "application/xml",
            "html" to "text/html",
            "javascript" to "application/javascript",
            "text" to "text/plain"
        )
    }
}
