package com.sk.devutils.util.http

import com.sk.devutils.util.format.JsonYamlDocuments
import java.util.Locale
import java.util.UUID
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

data class PostmanExport(val text: String, val report: ImportReport)

object PostmanExporter {
    const val SCHEMA = "https://schema.getpostman.com/json/collection/v2.1.0/collection.json"

    fun exportCollection(
        collection: HttpCollection,
        includeSecrets: Boolean = false,
        variables: HttpEnvironment? = null
    ): PostmanExport {
        val report = ReportBuilder()
        val root = ImportSupport.objectNode()
        val info = root.putObject("info")
        info.put("_postman_id", UUID.randomUUID().toString())
        info.put("name", collection.name)
        info.put("schema", SCHEMA)
        writeItems(root.putArray("item"), collection.items, "", includeSecrets, report)
        if (variables != null && variables.variables.isNotEmpty()) {
            val visible = if (includeSecrets) variables else SecretMasker.mask(variables)
            val array = root.putArray("variable")
            visible.variables.forEach { v ->
                val node = array.addObject()
                node.put("key", v.name)
                node.put("value", v.value)
                node.put("type", if (v.secret) "secret" else "default")
            }
        }
        return PostmanExport(JsonYamlDocuments.writeJson(root, 2), report.build())
    }

    fun exportEnvironment(environment: HttpEnvironment, includeSecrets: Boolean = false): PostmanExport {
        val visible = if (includeSecrets) environment else SecretMasker.mask(environment)
        val root = ImportSupport.objectNode()
        root.put("id", UUID.randomUUID().toString())
        root.put("name", visible.name)
        val values = root.putArray("values")
        val report = ReportBuilder()
        for (variable in visible.variables) {
            val node = values.addObject()
            node.put("key", variable.name)
            node.put("value", variable.value)
            node.put("type", if (variable.secret) "secret" else "default")
            node.put("enabled", true)
            report.imported("variable ${variable.name}")
        }
        root.put("_postman_variable_scope", "environment")
        return PostmanExport(JsonYamlDocuments.writeJson(root, 2), report.build())
    }

    private fun writeItems(target: ArrayNode, items: List<CollectionItem>, parent: String, includeSecrets: Boolean, report: ReportBuilder) {
        for (item in items) {
            val path = if (parent.isEmpty()) item.name else "$parent/${item.name}"
            val node = target.addObject()
            node.put("name", item.name)
            when (item) {
                is CollectionItem.Folder -> {
                    writeItems(node.putArray("item"), item.items, path, includeSecrets, report)
                    report.imported("folder $path")
                }
                is CollectionItem.Request -> {
                    writeRequest(node.putObject("request"), if (includeSecrets) item.model else SecretMasker.mask(item.model), path, report)
                    report.imported("request $path")
                }
            }
        }
    }

    private fun writeRequest(node: ObjectNode, model: HttpRequestModel, path: String, report: ReportBuilder) {
        node.put("method", model.method)
        val headers = model.headers.toMutableList()
        val body = model.body
        val expected = bodyContentType(body)
        if (expected != null && headers.none { it.name.equals("Content-Type", ignoreCase = true) } && languageOf(expected)?.second != expected) {
            headers += HttpField("Content-Type", expected)
        }
        val headerArray = node.putArray("header")
        headers.forEach { field ->
            val entry = headerArray.addObject()
            entry.put("key", field.name)
            entry.put("value", field.value)
            if (!field.enabled) entry.put("disabled", true)
        }
        writeAuth(node, model.auth, path, report)
        writeBody(node, body)
        writeUrl(node.putObject("url"), model)
        if (model.cookies.isNotEmpty()) report.ignored(path, "cookies are not exported")
        if (model.extractions.isNotEmpty()) report.ignored(path, "extraction rules are not exported")
        if (model.assertions.isNotEmpty()) report.ignored(path, "assertions are not exported")
    }

    private fun writeUrl(node: ObjectNode, model: HttpRequestModel) {
        val enabled = model.query.filter { it.enabled }
        val raw = if (enabled.isEmpty()) {
            model.url
        } else {
            val separator = if (model.url.contains('?')) "&" else "?"
            model.url + separator + enabled.joinToString("&") { "${it.name}=${it.value}" }
        }
        node.put("raw", raw)
        if (model.query.isNotEmpty()) {
            val array = node.putArray("query")
            model.query.forEach { field ->
                val entry = array.addObject()
                entry.put("key", field.name)
                entry.put("value", field.value)
                if (!field.enabled) entry.put("disabled", true)
            }
        }
    }

    private fun bodyContentType(body: HttpBody): String? = when (body) {
        is HttpBody.Raw -> body.contentType
        is HttpBody.Binary -> body.contentType.takeIf { it != "application/octet-stream" }
        else -> null
    }

    private fun languageOf(contentType: String): Pair<String, String>? {
        val media = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val language = when {
            media == "application/json" || media.endsWith("+json") -> "json" to "application/json"
            media == "application/xml" || media == "text/xml" || media.endsWith("+xml") -> "xml" to "application/xml"
            media == "text/html" -> "html" to "text/html"
            media == "application/javascript" -> "javascript" to "application/javascript"
            else -> "text" to "text/plain"
        }
        return language
    }

    private fun writeBody(node: ObjectNode, body: HttpBody) {
        when (body) {
            HttpBody.None -> Unit
            is HttpBody.Raw -> {
                val target = node.putObject("body")
                target.put("mode", "raw")
                target.put("raw", body.text)
                target.putObject("options").putObject("raw").put("language", languageOf(body.contentType)?.first ?: "text")
            }
            is HttpBody.Form -> {
                val target = node.putObject("body")
                target.put("mode", "urlencoded")
                val array = target.putArray("urlencoded")
                body.fields.forEach { field ->
                    val entry = array.addObject()
                    entry.put("key", field.name)
                    entry.put("value", field.value)
                    if (!field.enabled) entry.put("disabled", true)
                }
            }
            is HttpBody.Multipart -> {
                val target = node.putObject("body")
                target.put("mode", "formdata")
                val array = target.putArray("formdata")
                body.parts.forEach { part ->
                    val entry = array.addObject()
                    entry.put("key", part.name)
                    if (part.file != null) {
                        entry.put("type", "file")
                        entry.put("src", part.file.toString())
                    } else {
                        entry.put("type", "text")
                        entry.put("value", part.text.orEmpty())
                    }
                    part.contentType?.let { entry.put("contentType", it) }
                }
            }
            is HttpBody.Binary -> {
                val target = node.putObject("body")
                target.put("mode", "file")
                target.putObject("file").put("src", body.file.toString())
            }
            is HttpBody.GraphQl -> {
                val target = node.putObject("body")
                target.put("mode", "graphql")
                val graphql = target.putObject("graphql")
                graphql.put("query", body.query)
                graphql.put("variables", body.variables)
            }
        }
    }

    private fun writeAuth(node: ObjectNode, auth: HttpAuth, path: String, report: ReportBuilder) {
        fun block(type: String, vararg pairs: Pair<String, String>) {
            val target = node.putObject("auth")
            target.put("type", type)
            val array = target.putArray(type)
            pairs.forEach { (key, value) ->
                val entry = array.addObject()
                entry.put("key", key)
                entry.put("value", value)
                entry.put("type", "string")
            }
        }
        when (auth) {
            HttpAuth.None -> Unit
            is HttpAuth.OAuth2 -> report.ignored(path, "Global OAuth profile references require Dev Utils workspace export")
            is HttpAuth.BrowserCookie -> report.ignored(path, "Browser cookie authentication is not exported to Postman")
            is HttpAuth.Basic -> block("basic", "username" to auth.username, "password" to auth.password)
            is HttpAuth.Bearer -> block("bearer", "token" to auth.token)
            is HttpAuth.ApiKey -> block("apikey", "key" to auth.name, "value" to auth.value, "in" to if (auth.inQuery) "query" else "header")
            is HttpAuth.CustomHeader -> block("apikey", "key" to auth.name, "value" to auth.value, "in" to "header")
            is HttpAuth.Digest -> block("digest", "username" to auth.username, "password" to auth.password)
            is HttpAuth.OAuth1 -> block(
                "oauth1", "consumerKey" to auth.consumerKey, "consumerSecret" to auth.consumerSecret,
                "token" to auth.token, "tokenSecret" to auth.tokenSecret, "signatureMethod" to auth.signatureMethod,
                "addParamsToHeader" to "true"
            )
            is HttpAuth.AwsSigV4 -> block(
                "awsv4",
                "accessKey" to auth.accessKey,
                "secretKey" to auth.secretKey,
                "region" to auth.region,
                "service" to auth.service,
                "sessionToken" to auth.sessionToken.orEmpty()
            )
            is HttpAuth.JwtBearer -> report.ignored(path, "JWT bearer authentication has no Postman equivalent")
            is HttpAuth.Asap -> report.ignored(path, "ASAP authentication is not exported")
            is HttpAuth.Hawk -> block(
                "hawk", "authId" to auth.id, "authKey" to auth.key, "algorithm" to auth.algorithm,
                "extraData" to auth.extension, "includePayloadHash" to auth.hashPayload.toString()
            )
            is HttpAuth.EdgeGrid -> block(
                "edgegrid", "clientToken" to auth.clientToken, "clientSecret" to auth.clientSecret,
                "accessToken" to auth.accessToken, "headersToSign" to auth.headersToSign.joinToString(","),
                "maxBodySize" to auth.maxBodyBytes.toString()
            )
        }
    }
}
