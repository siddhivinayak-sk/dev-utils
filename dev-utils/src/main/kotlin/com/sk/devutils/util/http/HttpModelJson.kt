package com.sk.devutils.util.http

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.nio.file.Paths

object HttpModelJson {
    val mapper: ObjectMapper = ObjectMapper()

    fun toJson(model: HttpRequestModel, includeSecrets: Boolean): ObjectNode {
        val source = if (includeSecrets) model else SecretMasker.mask(model)
        val node = mapper.createObjectNode()
        node.put("name", source.name)
        node.put("method", source.method)
        node.put("url", source.url)
        node.set<JsonNode>("query", fields(source.query))
        node.set<JsonNode>("headers", fields(source.headers))
        node.set<JsonNode>("cookies", fields(source.cookies))
        node.set<JsonNode>("auth", authJson(source.auth))
        node.set<JsonNode>("body", bodyJson(source.body))
        node.put("version", source.version.name)
        node.set<JsonNode>("options", optionsJson(source.options, includeSecrets))
        node.set<JsonNode>("extractions", extractionsJson(source.extractions))
        node.set<JsonNode>("assertions", assertionsJson(source.assertions))
        return node
    }

    fun fromJson(node: JsonNode): HttpRequestModel = HttpRequestModel(
        name = text(node, "name"),
        method = text(node, "method").ifEmpty { "GET" },
        url = text(node, "url"),
        query = readFields(node.get("query")),
        headers = readFields(node.get("headers")),
        cookies = readFields(node.get("cookies")),
        auth = readAuth(node.get("auth")),
        body = readBody(node.get("body")),
        version = text(node, "version").let { name -> HttpVersionChoice.entries.firstOrNull { it.name == name } }
            ?: HttpVersionChoice.HTTP_2,
        options = readOptions(node.get("options")),
        extractions = readExtractions(node.get("extractions")),
        assertions = readAssertions(node.get("assertions"))
    )

    fun environmentsToJson(set: EnvironmentSet, includeSecrets: Boolean): ObjectNode {
        val source = if (includeSecrets) set else SecretMasker.mask(set)
        val node = mapper.createObjectNode()
        node.put("active", source.activeName)
        val array = node.putArray("environments")
        source.environments.forEach { env ->
            val item = array.addObject()
            item.put("name", env.name)
            val variables = item.putArray("variables")
            env.variables.forEach {
                variables.addObject().put("name", it.name).put("value", it.value).put("secret", it.secret)
            }
        }
        return node
    }

    fun environmentsFromJson(node: JsonNode): EnvironmentSet {
        val environments = node.get("environments")?.map { env ->
            HttpEnvironment(
                text(env, "name"),
                env.get("variables")?.map {
                    EnvVariable(text(it, "name"), text(it, "value"), it.get("secret")?.asBoolean() ?: false)
                }.orEmpty()
            )
        }.orEmpty()
        val active = node.get("active")?.takeIf { !it.isNull }?.asText()
        return EnvironmentSet(environments, active?.takeIf { name -> environments.any { it.name == name } })
    }

    private fun text(node: JsonNode, name: String): String {
        val value = node.get(name)?.takeIf { !it.isNull }?.asText().orEmpty()
        return if (value == SecretMasker.MASK) "" else value
    }

    private fun optionalText(node: JsonNode, name: String): String? =
        node.get(name)?.takeIf { !it.isNull }?.asText()?.let { if (it == SecretMasker.MASK) "" else it }

    private fun fields(list: List<HttpField>): ArrayNode {
        val array = mapper.createArrayNode()
        list.forEach { array.addObject().put("name", it.name).put("value", it.value).put("enabled", it.enabled) }
        return array
    }

    private fun readFields(node: JsonNode?): List<HttpField> =
        node?.map { HttpField(text(it, "name"), text(it, "value"), it.get("enabled")?.asBoolean() ?: true) }.orEmpty()

    private fun authJson(auth: HttpAuth): ObjectNode {
        val node = mapper.createObjectNode()
        when (auth) {
            HttpAuth.None -> node.put("type", "none")
            is HttpAuth.OAuth2 -> node.put("type", "oauth2").put("profileId", auth.profileId)
            is HttpAuth.BrowserCookie -> node.put("type", "browser-cookie").put("checkUrl", auth.checkUrl)
            is HttpAuth.Basic -> node.put("type", "basic").put("username", auth.username).put("password", auth.password)
            is HttpAuth.Bearer -> node.put("type", "bearer").put("token", auth.token)
            is HttpAuth.ApiKey -> node.put("type", "apikey").put("name", auth.name).put("value", auth.value)
                .put("inQuery", auth.inQuery)
            is HttpAuth.CustomHeader -> node.put("type", "custom").put("name", auth.name).put("value", auth.value)
            is HttpAuth.Digest -> node.put("type", "digest").put("username", auth.username).put("password", auth.password)
            is HttpAuth.OAuth1 -> node.put("type", "oauth1").put("consumerKey", auth.consumerKey)
                .put("consumerSecret", auth.consumerSecret).put("token", auth.token).put("tokenSecret", auth.tokenSecret)
                .put("signatureMethod", auth.signatureMethod)
            is HttpAuth.Hawk -> node.put("type", "hawk").put("id", auth.id).put("key", auth.key)
                .put("algorithm", auth.algorithm).put("extension", auth.extension).put("hashPayload", auth.hashPayload)
            is HttpAuth.EdgeGrid -> {
                node.put("type", "edgegrid").put("clientToken", auth.clientToken)
                    .put("clientSecret", auth.clientSecret).put("accessToken", auth.accessToken)
                    .put("maxBodyBytes", auth.maxBodyBytes)
                val headers = node.putArray("headersToSign")
                auth.headersToSign.forEach(headers::add)
            }
            is HttpAuth.AwsSigV4 -> node.put("type", "awssigv4").put("accessKey", auth.accessKey)
                .put("secretKey", auth.secretKey).put("region", auth.region).put("service", auth.service)
                .put("sessionToken", auth.sessionToken)
            is HttpAuth.JwtBearer -> {
                node.put("type", "jwt").put("signAlgorithm", auth.signAlgorithm).put("issuer", auth.issuer)
                    .put("subject", auth.subject).put("keyId", auth.keyId).put("customClaimsJson", auth.customClaimsJson)
                auth.expiresInSeconds?.let { node.put("expiresInSeconds", it) }
                val audience = node.putArray("audience")
                auth.audience.forEach(audience::add)
            }
            is HttpAuth.Asap -> {
                node.put("type", "asap")
                node.set<ObjectNode>("jwt", authJson(auth.jwt))
            }
        }
        return node
    }

    private fun readAuth(node: JsonNode?): HttpAuth {
        if (node == null) return HttpAuth.None
        return when (text(node, "type")) {
            "oauth2" -> HttpAuth.OAuth2(text(node, "profileId"))
            "browser-cookie" -> HttpAuth.BrowserCookie(text(node, "checkUrl"))
            "basic" -> HttpAuth.Basic(text(node, "username"), text(node, "password"))
            "bearer" -> HttpAuth.Bearer(text(node, "token"))
            "apikey" -> HttpAuth.ApiKey(text(node, "name"), text(node, "value"), node.get("inQuery")?.asBoolean() ?: false)
            "custom" -> HttpAuth.CustomHeader(text(node, "name"), text(node, "value"))
            "digest" -> HttpAuth.Digest(text(node, "username"), text(node, "password"))
            "oauth1" -> HttpAuth.OAuth1(
                text(node, "consumerKey"), text(node, "consumerSecret"), text(node, "token"), text(node, "tokenSecret"),
                text(node, "signatureMethod").ifEmpty { "HMAC-SHA1" }
            )
            "hawk" -> HttpAuth.Hawk(
                text(node, "id"), text(node, "key"), text(node, "algorithm").ifEmpty { "sha256" },
                text(node, "extension"), node.get("hashPayload")?.asBoolean() ?: false
            )
            "edgegrid" -> HttpAuth.EdgeGrid(
                text(node, "clientToken"), text(node, "clientSecret"), text(node, "accessToken"),
                node.get("headersToSign")?.map { it.asText() }.orEmpty(),
                node.get("maxBodyBytes")?.asInt() ?: 131072
            )
            "asap" -> HttpAuth.Asap(
                readAuth(node.get("jwt")) as? HttpAuth.JwtBearer
                    ?: throw IllegalArgumentException("ASAP JWT configuration is invalid")
            )
            "awssigv4" -> HttpAuth.AwsSigV4(
                text(node, "accessKey"), text(node, "secretKey"), text(node, "region"), text(node, "service"),
                optionalText(node, "sessionToken")
            )
            "jwt" -> HttpAuth.JwtBearer(
                signAlgorithm = text(node, "signAlgorithm").ifEmpty { "HS256" },
                issuer = optionalText(node, "issuer"),
                subject = optionalText(node, "subject"),
                audience = node.get("audience")?.map { it.asText() }.orEmpty(),
                expiresInSeconds = node.get("expiresInSeconds")?.takeIf { it.isNumber }?.asLong(),
                customClaimsJson = optionalText(node, "customClaimsJson"),
                keyId = optionalText(node, "keyId")
            )
            else -> HttpAuth.None
        }
    }

    private fun bodyJson(body: HttpBody): ObjectNode {
        val node = mapper.createObjectNode()
        when (body) {
            HttpBody.None -> node.put("type", "none")
            is HttpBody.Raw -> node.put("type", "raw").put("text", body.text).put("contentType", body.contentType)
            is HttpBody.Form -> node.put("type", "form").set<JsonNode>("fields", fields(body.fields))
            is HttpBody.Binary -> node.put("type", "binary").put("file", body.file.toString())
                .put("contentType", body.contentType)
            is HttpBody.GraphQl -> node.put("type", "graphql").put("query", body.query)
                .put("variables", body.variables).put("operationName", body.operationName)
            is HttpBody.Multipart -> {
                node.put("type", "multipart")
                val parts = node.putArray("parts")
                body.parts.forEach {
                    parts.addObject().put("name", it.name).put("text", it.text).put("file", it.file?.toString())
                        .put("fileName", it.fileName).put("contentType", it.contentType)
                }
            }
        }
        return node
    }

    private fun readBody(node: JsonNode?): HttpBody {
        if (node == null) return HttpBody.None
        return when (text(node, "type")) {
            "raw" -> HttpBody.Raw(text(node, "text"), text(node, "contentType").ifEmpty { "text/plain" })
            "form" -> HttpBody.Form(readFields(node.get("fields")))
            "binary" -> HttpBody.Binary(
                Paths.get(text(node, "file")),
                text(node, "contentType").ifEmpty { "application/octet-stream" }
            )
            "graphql" -> HttpBody.GraphQl(text(node, "query"), text(node, "variables"), optionalText(node, "operationName"))
            "multipart" -> HttpBody.Multipart(
                node.get("parts")?.map {
                    MultipartPart(
                        name = text(it, "name"),
                        text = optionalText(it, "text"),
                        file = optionalText(it, "file")?.let { path -> Paths.get(path) },
                        fileName = optionalText(it, "fileName"),
                        contentType = optionalText(it, "contentType")
                    )
                }.orEmpty()
            )
            else -> HttpBody.None
        }
    }

    private fun optionsJson(options: HttpRequestOptions, includeSecrets: Boolean): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("followRedirects", options.followRedirects)
        node.put("maxRedirects", options.maxRedirects)
        node.put("httpsOnlyRedirects", options.httpsOnlyRedirects)
        node.put("connectTimeoutSeconds", options.connectTimeoutSeconds)
        node.put("readTimeoutSeconds", options.readTimeoutSeconds)
        node.put("totalTimeoutSeconds", options.totalTimeoutSeconds)
        node.put("useCookieJar", options.useCookieJar)
        node.put("requestCompression", options.requestCompression.name)
        node.put("decompressResponse", options.decompressResponse)
        node.put("retryCount", options.retry.count)
        node.put("retryDelayMillis", options.retry.delayMillis)
        node.put("maxBodyBytes", options.maxBodyBytes)
        node.put("guardPrivateAddresses", options.guardPrivateAddresses)
        val proxy = node.putObject("proxy")
        when (val setting = options.proxy) {
            ProxySetting.None -> proxy.put("mode", "none")
            ProxySetting.System -> proxy.put("mode", "system")
            is ProxySetting.Manual -> {
                proxy.put("mode", "manual").put("host", setting.host).put("port", setting.port)
                    .put("username", setting.username)
                if (includeSecrets) proxy.put("password", setting.password?.concatToString())
                val hosts = proxy.putArray("noProxyHosts")
                setting.noProxyHosts.forEach(hosts::add)
            }
        }
        return node
    }

    private fun readOptions(node: JsonNode?): HttpRequestOptions {
        if (node == null) return HttpRequestOptions()
        val defaults = HttpRequestOptions()
        val proxyNode = node.get("proxy")
        val proxy = when (proxyNode?.let { text(it, "mode") }) {
            "system" -> ProxySetting.System
            "manual" -> ProxySetting.Manual(
                host = text(proxyNode, "host"),
                port = proxyNode.get("port")?.asInt() ?: 0,
                username = optionalText(proxyNode, "username"),
                password = optionalText(proxyNode, "password")?.takeIf { it.isNotEmpty() }?.toCharArray(),
                noProxyHosts = proxyNode.get("noProxyHosts")?.map { it.asText() }.orEmpty()
            )
            else -> ProxySetting.None
        }
        return HttpRequestOptions(
            followRedirects = node.get("followRedirects")?.asBoolean() ?: defaults.followRedirects,
            maxRedirects = node.get("maxRedirects")?.asInt() ?: defaults.maxRedirects,
            httpsOnlyRedirects = node.get("httpsOnlyRedirects")?.asBoolean() ?: defaults.httpsOnlyRedirects,
            connectTimeoutSeconds = node.get("connectTimeoutSeconds")?.asLong() ?: defaults.connectTimeoutSeconds,
            readTimeoutSeconds = node.get("readTimeoutSeconds")?.asLong() ?: defaults.readTimeoutSeconds,
            totalTimeoutSeconds = node.get("totalTimeoutSeconds")?.asLong() ?: defaults.totalTimeoutSeconds,
            proxy = proxy,
            useCookieJar = node.get("useCookieJar")?.asBoolean() ?: defaults.useCookieJar,
            requestCompression = RequestCompression.entries.firstOrNull { it.name == text(node, "requestCompression") }
                ?: RequestCompression.NONE,
            decompressResponse = node.get("decompressResponse")?.asBoolean() ?: defaults.decompressResponse,
            retry = RetryPolicy(
                node.get("retryCount")?.asInt() ?: 0,
                node.get("retryDelayMillis")?.asLong() ?: 0
            ),
            maxBodyBytes = node.get("maxBodyBytes")?.asLong() ?: defaults.maxBodyBytes,
            guardPrivateAddresses = node.get("guardPrivateAddresses")?.asBoolean() ?: defaults.guardPrivateAddresses
        )
    }

    private fun extractionsJson(rules: List<ExtractionRule>): ArrayNode {
        val array = mapper.createArrayNode()
        rules.forEach { rule ->
            val item = array.addObject().put("variable", rule.variable)
            when (val source = rule.source) {
                is ExtractionSource.JsonPathSource -> item.put("type", "jsonpath").put("expression", source.expression)
                is ExtractionSource.RegexSource -> item.put("type", "regex").put("pattern", source.pattern)
                    .put("group", source.group)
                is ExtractionSource.HeaderSource -> item.put("type", "header").put("name", source.name)
            }
        }
        return array
    }

    private fun readExtractions(node: JsonNode?): List<ExtractionRule> = node?.mapNotNull {
        val source = when (text(it, "type")) {
            "jsonpath" -> ExtractionSource.JsonPathSource(text(it, "expression"))
            "regex" -> ExtractionSource.RegexSource(text(it, "pattern"), it.get("group")?.asInt() ?: 1)
            "header" -> ExtractionSource.HeaderSource(text(it, "name"))
            else -> null
        }
        source?.let { s -> ExtractionRule(text(it, "variable"), s) }
    }.orEmpty()

    private fun assertionsJson(assertions: List<HttpAssertion>): ArrayNode {
        val array = mapper.createArrayNode()
        assertions.forEach { assertion ->
            val item = array.addObject()
            when (assertion) {
                is HttpAssertion.StatusEquals -> item.put("type", "status").put("expected", assertion.expected.toString())
                is HttpAssertion.HeaderEquals -> item.put("type", "header").put("name", assertion.name)
                    .put("expected", assertion.expected)
                is HttpAssertion.BodyContains -> item.put("type", "body").put("expected", assertion.text)
                is HttpAssertion.JsonPathEquals -> item.put("type", "jsonpath").put("name", assertion.path)
                    .put("expected", assertion.expected)
            }
        }
        return array
    }

    private fun readAssertions(node: JsonNode?): List<HttpAssertion> = node?.mapNotNull {
        when (text(it, "type")) {
            "status" -> text(it, "expected").toIntOrNull()?.let(HttpAssertion::StatusEquals)
            "header" -> HttpAssertion.HeaderEquals(text(it, "name"), text(it, "expected"))
            "body" -> HttpAssertion.BodyContains(text(it, "expected"))
            "jsonpath" -> HttpAssertion.JsonPathEquals(text(it, "name"), text(it, "expected"))
            else -> null
        }
    }.orEmpty()
}
