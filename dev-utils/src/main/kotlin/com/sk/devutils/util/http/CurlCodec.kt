package com.sk.devutils.util.http

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Paths
import java.util.Base64
import kotlin.math.ceil

class CurlParseException(message: String) : RuntimeException(message)

enum class ShellDialect { BASH, POWERSHELL, CMD }

data class CurlImport(val request: HttpRequestModel, val warnings: List<String>)

object ShellQuoting {
    private val SAFE = Regex("[A-Za-z0-9_./:=+,-]+")

    fun quote(value: String, dialect: ShellDialect): String {
        if (SAFE.matches(value) && !value.startsWith("-")) return value
        return when (dialect) {
            ShellDialect.BASH -> "'" + value.replace("'", "'\\''") + "'"
            ShellDialect.POWERSHELL -> "'" + value.replace("'", "''").replace("\"", "\\\"") + "'"
            ShellDialect.CMD -> cmdQuote(value)
        }
    }

    private fun cmdQuote(value: String): String {
        val sb = StringBuilder("\"")
        var backslashes = 0
        for (c in value.replace("%", "%%")) {
            when (c) {
                '\\' -> {
                    backslashes++
                    sb.append(c)
                }
                '"' -> {
                    repeat(backslashes + 1) { sb.append('\\') }
                    sb.append('"')
                    backslashes = 0
                }
                else -> {
                    backslashes = 0
                    sb.append(c)
                }
            }
        }
        repeat(backslashes) { sb.append('\\') }
        return sb.append('"').toString()
    }

    internal fun lineJoin(dialect: ShellDialect): String = when (dialect) {
        ShellDialect.BASH -> " \\\n  "
        ShellDialect.POWERSHELL -> " `\n  "
        ShellDialect.CMD -> " ^\n  "
    }
}

internal object UrlParts {
    fun encode(text: String): String {
        val sb = StringBuilder()
        var last = 0
        for (match in VariableResolver.REFERENCE.findAll(text)) {
            sb.append(URLEncoder.encode(text.substring(last, match.range.first), Charsets.UTF_8))
            sb.append(match.value)
            last = match.range.last + 1
        }
        sb.append(URLEncoder.encode(text.substring(last), Charsets.UTF_8))
        return sb.toString()
    }

    fun decode(text: String): String = runCatching { URLDecoder.decode(text, Charsets.UTF_8) }.getOrDefault(text)

    fun pair(name: String, value: String): String = encode(name) + "=" + encode(value)

    fun withQuery(url: String, pairs: List<String>): String {
        if (pairs.isEmpty()) return url
        val hash = url.indexOf('#')
        val base = if (hash < 0) url else url.substring(0, hash)
        val fragment = if (hash < 0) "" else url.substring(hash)
        val separator = when {
            !base.contains('?') -> "?"
            base.endsWith("?") || base.endsWith("&") -> ""
            else -> "&"
        }
        return base + separator + pairs.joinToString("&") + fragment
    }

    fun build(model: HttpRequestModel): String {
        val pairs = model.query.filter { it.enabled }.map { pair(it.name, it.value) }.toMutableList()
        val key = model.auth as? HttpAuth.ApiKey
        if (key != null && key.inQuery) pairs += pair(key.name, key.value)
        return withQuery(model.url, pairs)
    }

    fun formString(fields: List<HttpField>): String =
        fields.filter { it.enabled }.joinToString("&") { pair(it.name, it.value) }
}

object CurlCodec {
    private val DEFAULT_OPTIONS = HttpRequestOptions()

    private val ARG_FLAGS = mapOf(
        "-X" to "request", "--request" to "request",
        "-H" to "header", "--header" to "header",
        "-d" to "data", "--data" to "data", "--data-ascii" to "data",
        "--data-raw" to "dataraw",
        "--data-binary" to "binary",
        "--data-urlencode" to "urlencode",
        "-F" to "form", "--form" to "form",
        "--form-string" to "formstring",
        "-u" to "user", "--user" to "user",
        "-b" to "cookie", "--cookie" to "cookie",
        "-A" to "agent", "--user-agent" to "agent",
        "-e" to "referer", "--referer" to "referer",
        "-m" to "maxtime", "--max-time" to "maxtime",
        "--connect-timeout" to "connect",
        "--max-redirs" to "maxredirs",
        "--url" to "url",
        "--retry" to "retry",
        "--retry-delay" to "retrydelay",
        "--aws-sigv4" to "sigv4",
        "--oauth2-bearer" to "bearer"
    )
    private val BOOL_FLAGS = mapOf(
        "-L" to "location", "--location" to "location",
        "-k" to "insecure", "--insecure" to "insecure",
        "--compressed" to "compressed",
        "-I" to "head", "--head" to "head",
        "-G" to "get", "--get" to "get",
        "--http1.1" to "http1",
        "--http2" to "http2",
        "--digest" to "digest"
    )
    private val IGNORED_BOOL = setOf(
        "-s", "--silent", "-S", "--show-error", "-v", "--verbose", "-i", "--include", "-f", "--fail",
        "-#", "--progress-bar", "--basic", "-g", "--globoff", "-N", "--no-buffer"
    )
    private val IGNORED_ARG = setOf("-o", "--output", "-w", "--write-out")
    private val UNSUPPORTED_ARG = setOf(
        "-x", "--proxy", "--cacert", "--cert", "-E", "--key", "-T", "--upload-file", "--resolve", "-K", "--config",
        "--proxy-user", "-U", "--interface", "--limit-rate", "-r", "--range", "-c", "--cookie-jar", "-D",
        "--dump-header", "--ciphers", "--capath", "--pinnedpubkey"
    )

    private sealed interface Piece {
        data class Text(val value: String) : Piece
        data class Encoded(val name: String, val value: String) : Piece
        data class File(val path: String) : Piece
    }

    private class State {
        var method: String? = null
        var url: String? = null
        val positional = mutableListOf<String>()
        val headers = mutableListOf<HttpField>()
        val pieces = mutableListOf<Piece>()
        val forms = mutableListOf<MultipartPart>()
        var user: String? = null
        var cookies = mutableListOf<HttpField>()
        var location = false
        var insecure = false
        var compressed = false
        var head = false
        var get = false
        var http1 = false
        var http2 = false
        var digest = false
        var maxTime: Long? = null
        var connect: Long? = null
        var maxRedirs: Int? = null
        var retry: Int? = null
        var retryDelay: Long? = null
        var sigv4: String? = null
        var bearer: String? = null
        val warnings = mutableListOf<String>()
    }

    fun parse(command: String, dialect: ShellDialect = ShellDialect.BASH): CurlImport {
        val tokens = tokenize(command, dialect)
        if (tokens.isEmpty()) throw CurlParseException("The command is empty")
        if (tokens.first().lowercase() !in setOf("curl", "curl.exe")) {
            throw CurlParseException("The command does not start with curl")
        }
        val state = State()
        var index = 1
        fun value(flag: String): String {
            if (index >= tokens.size) throw CurlParseException("Flag $flag needs a value")
            return tokens[index++]
        }
        while (index < tokens.size) {
            val token = tokens[index++]
            when {
                token == "--" -> {
                    while (index < tokens.size) state.positional += tokens[index++]
                }
                token.startsWith("--") -> applyFlag(state, token, null, ::value)
                token.length > 1 && token[0] == '-' && token != "-#" -> parseCluster(state, token, ::value)
                token == "-#" -> Unit
                else -> state.positional += token
            }
        }
        return CurlImport(build(state), state.warnings)
    }

    private fun parseCluster(state: State, token: String, value: (String) -> String) {
        var k = 1
        while (k < token.length) {
            val flag = "-" + token[k]
            if (flag in ARG_FLAGS || flag in IGNORED_ARG || flag in UNSUPPORTED_ARG) {
                val inline = if (k + 1 < token.length) token.substring(k + 1) else null
                applyFlag(state, flag, inline, value)
                return
            }
            applyFlag(state, flag, null, value)
            k++
        }
    }

    private fun applyFlag(state: State, flag: String, inline: String?, next: (String) -> String) {
        fun arg() = inline ?: next(flag)
        val name = ARG_FLAGS[flag]
        if (name != null) {
            handleArg(state, name, arg())
            return
        }
        val bool = BOOL_FLAGS[flag]
        when {
            bool != null -> when (bool) {
                "location" -> state.location = true
                "insecure" -> state.insecure = true
                "compressed" -> state.compressed = true
                "head" -> state.head = true
                "get" -> state.get = true
                "http1" -> state.http1 = true
                "http2" -> state.http2 = true
                "digest" -> state.digest = true
            }
            flag in IGNORED_BOOL -> Unit
            flag in IGNORED_ARG -> arg()
            flag in UNSUPPORTED_ARG -> {
                arg()
                state.warnings += "Unsupported flag $flag was ignored"
            }
            else -> state.warnings += "Unrecognized flag $flag was ignored"
        }
    }

    private fun handleArg(state: State, name: String, v: String) {
        when (name) {
            "request" -> state.method = v.uppercase()
            "header" -> {
                val colon = v.indexOf(':')
                if (colon > 0) state.headers += HttpField(v.substring(0, colon).trim(), v.substring(colon + 1).trim())
            }
            "data" -> state.pieces += if (v.startsWith("@")) Piece.File(v.substring(1)) else Piece.Text(v)
            "dataraw" -> state.pieces += Piece.Text(v)
            "binary" -> state.pieces += if (v.startsWith("@")) Piece.File(v.substring(1)) else Piece.Text(v)
            "urlencode" -> {
                val eq = v.indexOf('=')
                state.pieces += if (eq < 0) Piece.Encoded("", v) else Piece.Encoded(v.substring(0, eq), v.substring(eq + 1))
            }
            "form" -> state.forms += parseFormPart(v)
            "formstring" -> {
                val eq = v.indexOf('=')
                if (eq > 0) state.forms += MultipartPart(v.substring(0, eq), text = v.substring(eq + 1))
            }
            "user" -> state.user = v
            "cookie" -> {
                if (v.contains('=')) {
                    v.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                        val eq = it.indexOf('=')
                        state.cookies += if (eq < 0) HttpField(it, "") else HttpField(it.substring(0, eq), it.substring(eq + 1))
                    }
                } else {
                    state.warnings += "Unsupported flag --cookie with a file was ignored"
                }
            }
            "agent" -> state.headers += HttpField("User-Agent", v)
            "referer" -> state.headers += HttpField("Referer", v)
            "maxtime" -> state.maxTime = seconds(v)
            "connect" -> state.connect = seconds(v)
            "maxredirs" -> state.maxRedirs = v.toIntOrNull() ?: throw CurlParseException("Invalid --max-redirs value")
            "url" -> state.url = v
            "retry" -> state.retry = v.toIntOrNull() ?: throw CurlParseException("Invalid --retry value")
            "retrydelay" -> state.retryDelay = seconds(v)
            "sigv4" -> state.sigv4 = v
            "bearer" -> state.bearer = v
        }
    }

    private fun seconds(v: String): Long =
        ceil(v.toDoubleOrNull() ?: throw CurlParseException("Invalid number: $v")).toLong()

    private fun parseFormPart(v: String): MultipartPart {
        val eq = v.indexOf('=')
        if (eq <= 0) throw CurlParseException("Invalid form field: $v")
        val name = v.substring(0, eq)
        val rest = v.substring(eq + 1)
        if (!rest.startsWith("@")) return MultipartPart(name, text = rest)
        val segments = rest.substring(1).split(';')
        var fileName: String? = null
        var type: String? = null
        segments.drop(1).forEach {
            when {
                it.startsWith("filename=") -> fileName = it.removePrefix("filename=")
                it.startsWith("type=") -> type = it.removePrefix("type=")
            }
        }
        return MultipartPart(name, file = Paths.get(segments.first()), fileName = fileName, contentType = type)
    }

    private fun build(s: State): HttpRequestModel {
        val url = s.url ?: s.positional.firstOrNull { it.contains("://") } ?: s.positional.firstOrNull()
            ?: throw CurlParseException("The command has no URL")
        val contentTypeHeader = s.headers.lastOrNull { it.name.equals("Content-Type", ignoreCase = true) }
        val contentType = contentTypeHeader?.value
        val isForm = contentType == null || contentType.startsWith("application/x-www-form-urlencoded", ignoreCase = true)
        var finalUrl = url
        var body: HttpBody = HttpBody.None
        var consumeContentType = false
        if (s.forms.isNotEmpty()) {
            body = HttpBody.Multipart(s.forms)
            consumeContentType = true
        } else if (s.pieces.isNotEmpty()) {
            val file = s.pieces.filterIsInstance<Piece.File>().firstOrNull()
            if (s.get) {
                val pairs = s.pieces.map {
                    when (it) {
                        is Piece.Text -> it.value
                        is Piece.Encoded -> if (it.name.isEmpty()) UrlParts.encode(it.value) else UrlParts.pair(it.name, it.value)
                        is Piece.File -> ""
                    }
                }.filter { it.isNotEmpty() }
                finalUrl = UrlParts.withQuery(url, pairs)
            } else if (file != null) {
                if (s.pieces.size > 1) s.warnings += "Only the first data file was imported"
                body = HttpBody.Binary(Paths.get(file.path), contentType ?: "application/octet-stream")
                consumeContentType = true
            } else if (isForm) {
                val fields = mutableListOf<HttpField>()
                s.pieces.forEach { piece ->
                    when (piece) {
                        is Piece.Text -> piece.value.split('&').filter { it.isNotEmpty() }.forEach {
                            val eq = it.indexOf('=')
                            fields += if (eq < 0) HttpField(UrlParts.decode(it)) else {
                                HttpField(UrlParts.decode(it.substring(0, eq)), UrlParts.decode(it.substring(eq + 1)))
                            }
                        }
                        is Piece.Encoded -> fields += HttpField(piece.name, piece.value)
                        is Piece.File -> Unit
                    }
                }
                body = HttpBody.Form(fields)
                consumeContentType = true
            } else {
                val text = s.pieces.filterIsInstance<Piece.Text>().joinToString("&") { it.value }
                body = HttpBody.Raw(text, contentType ?: "text/plain")
                consumeContentType = true
            }
        }
        val headers = if (consumeContentType) {
            s.headers.filterNot { it.name.equals("Content-Type", ignoreCase = true) }
        } else {
            s.headers.toList()
        }
        val method = s.method ?: when {
            s.head -> "HEAD"
            body !is HttpBody.None -> "POST"
            else -> "GET"
        }
        return HttpRequestModel(
            method = method,
            url = finalUrl,
            headers = headers,
            auth = buildAuth(s),
            cookies = s.cookies,
            body = body,
            version = if (s.http1 && !s.http2) HttpVersionChoice.HTTP_1_1 else HttpVersionChoice.HTTP_2,
            options = DEFAULT_OPTIONS.copy(
                followRedirects = s.location,
                maxRedirects = s.maxRedirs ?: DEFAULT_OPTIONS.maxRedirects,
                connectTimeoutSeconds = s.connect ?: DEFAULT_OPTIONS.connectTimeoutSeconds,
                totalTimeoutSeconds = s.maxTime ?: DEFAULT_OPTIONS.totalTimeoutSeconds,
                decompressResponse = s.compressed,
                retry = RetryPolicy(s.retry ?: 0, (s.retryDelay ?: 0) * 1000)
            ),
            tls = TlsOptions(trustAll = s.insecure)
        )
    }

    private fun buildAuth(s: State): HttpAuth {
        s.bearer?.let { return HttpAuth.Bearer(it) }
        val user = s.user ?: return HttpAuth.None
        val colon = user.indexOf(':')
        val name = if (colon < 0) user else user.substring(0, colon)
        val password = if (colon < 0) "" else user.substring(colon + 1)
        val sigv4 = s.sigv4
        if (sigv4 != null) {
            val parts = sigv4.split(':')
            if (parts.size >= 4) return HttpAuth.AwsSigV4(name, password, parts[2], parts[3])
            s.warnings += "The --aws-sigv4 value was not understood"
        }
        return if (s.digest) HttpAuth.Digest(name, password) else HttpAuth.Basic(name, password)
    }

    fun render(
        model: HttpRequestModel,
        dialect: ShellDialect = ShellDialect.BASH,
        includeSecrets: Boolean = false
    ): String {
        val m = if (includeSecrets) model else SecretMasker.mask(model)
        val q = { s: String -> ShellQuoting.quote(s, dialect) }
        val args = mutableListOf<String>()
        args += if (dialect == ShellDialect.POWERSHELL) "curl.exe" else "curl"
        val hasBody = m.body !is HttpBody.None
        val method = m.method.uppercase()
        when {
            method == "HEAD" -> args += "-I"
            method == "GET" && hasBody -> args += "-X GET"
            method == "POST" && hasBody -> Unit
            method != "GET" -> args += "-X " + q(method)
        }
        val url = UrlParts.build(m).let { if (includeSecrets) it else SecretMasker.maskUrl(it) }
        args += q(url)
        val o = m.options
        if (o.followRedirects) {
            args += "-L"
            if (o.maxRedirects != DEFAULT_OPTIONS.maxRedirects) args += "--max-redirs ${o.maxRedirects}"
        }
        if (m.tls.trustAll) args += "-k"
        if (o.decompressResponse) args += "--compressed"
        if (o.totalTimeoutSeconds != DEFAULT_OPTIONS.totalTimeoutSeconds) args += "-m ${o.totalTimeoutSeconds}"
        if (o.connectTimeoutSeconds != DEFAULT_OPTIONS.connectTimeoutSeconds) {
            args += "--connect-timeout ${o.connectTimeoutSeconds}"
        }
        if (o.retry.count > 0) {
            args += "--retry ${o.retry.count}"
            if (o.retry.delayMillis >= 1000) args += "--retry-delay ${o.retry.delayMillis / 1000}"
        }
        if (m.version == HttpVersionChoice.HTTP_1_1) args += "--http1.1"
        authArgs(m.auth, q).forEach { args += it }
        val explicitType = m.headers.any { it.enabled && it.name.equals("Content-Type", ignoreCase = true) }
        m.headers.filter { it.enabled }.forEach { args += "-H " + q("${it.name}: ${it.value}") }
        implicitHeaders(m.auth).forEach { args += "-H " + q("${it.first}: ${it.second}") }
        val typeHeader = bodyContentType(m.body)
        if (typeHeader != null && !explicitType) args += "-H " + q("Content-Type: $typeHeader")
        val cookies = m.cookies.filter { it.enabled }
        if (cookies.isNotEmpty()) args += "-b " + q(cookies.joinToString("; ") { "${it.name}=${it.value}" })
        bodyArgs(m.body, q).forEach { args += it }
        return args.joinToString(ShellQuoting.lineJoin(dialect))
    }

    private fun authArgs(auth: HttpAuth, q: (String) -> String): List<String> = when (auth) {
        is HttpAuth.Basic -> listOf("-u " + q("${auth.username}:${auth.password}"))
        is HttpAuth.Digest -> listOf("--digest", "-u " + q("${auth.username}:${auth.password}"))
        is HttpAuth.AwsSigV4 -> listOf(
            "--aws-sigv4 " + q("aws:amz:${auth.region}:${auth.service}"),
            "-u " + q("${auth.accessKey}:${auth.secretKey}")
        )
        else -> emptyList()
    }

    private fun implicitHeaders(auth: HttpAuth): List<Pair<String, String>> = when (auth) {
        is HttpAuth.OAuth2 -> listOf("Authorization" to "Bearer <OAuth 2.0 access token>")
        is HttpAuth.BrowserCookie -> listOf("Cookie" to "<browser session cookies>")
        is HttpAuth.Bearer -> listOf("Authorization" to "Bearer ${auth.token}")
        is HttpAuth.ApiKey -> if (auth.inQuery) emptyList() else listOf(auth.name to auth.value)
        is HttpAuth.CustomHeader -> listOf(auth.name to auth.value)
        is HttpAuth.JwtBearer -> listOf("Authorization" to "Bearer <JWT>")
        is HttpAuth.Asap -> listOf("Authorization" to "Bearer <ASAP JWT>")
        is HttpAuth.OAuth1 -> listOf("Authorization" to "OAuth <computed signature>")
        is HttpAuth.Hawk -> listOf("Authorization" to "Hawk <computed signature>")
        is HttpAuth.EdgeGrid -> listOf("Authorization" to "EG1-HMAC-SHA256 <computed signature>")
        is HttpAuth.AwsSigV4 -> auth.sessionToken?.let { listOf("x-amz-security-token" to it) } ?: emptyList()
        else -> emptyList()
    }

    private fun bodyContentType(body: HttpBody): String? = when (body) {
        is HttpBody.Raw -> body.contentType
        is HttpBody.Binary -> body.contentType
        is HttpBody.GraphQl -> "application/json"
        else -> null
    }

    private fun bodyArgs(body: HttpBody, q: (String) -> String): List<String> = when (body) {
        HttpBody.None -> emptyList()
        is HttpBody.Raw -> listOf("--data-raw " + q(body.text))
        is HttpBody.Form -> listOf("--data-raw " + q(UrlParts.formString(body.fields)))
        is HttpBody.Binary -> listOf("--data-binary " + q("@" + body.file))
        is HttpBody.GraphQl -> listOf("--data-raw " + q(graphQlJson(body)))
        is HttpBody.Multipart -> body.parts.map { part ->
            val file = part.file
            when {
                file != null -> {
                    val extras = buildString {
                        part.fileName?.let { append(";filename=").append(it) }
                        part.contentType?.let { append(";type=").append(it) }
                    }
                    "-F " + q("${part.name}=@$file$extras")
                }
                else -> {
                    val text = part.text ?: ""
                    if (text.startsWith("@") || text.startsWith("<") || text.contains(';')) {
                        "--form-string " + q("${part.name}=$text")
                    } else {
                        "-F " + q("${part.name}=$text")
                    }
                }
            }
        }
    }

    internal fun graphQlJson(body: HttpBody.GraphQl): String {
        val mapper = HttpModelJson.mapper
        val node = mapper.createObjectNode()
        node.put("query", body.query)
        if (body.variables.isNotBlank()) {
            val parsed = runCatching { mapper.readTree(body.variables) }.getOrNull()
            if (parsed != null) node.set<com.fasterxml.jackson.databind.JsonNode>("variables", parsed)
            else node.put("variables", body.variables)
        }
        body.operationName?.let { node.put("operationName", it) }
        return mapper.writeValueAsString(node)
    }

    internal fun basicHeader(username: String, password: String): String =
        "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    private fun isBreak(text: String, at: Int) = at < text.length && (text[at] == '\n' || text[at] == '\r')

    private fun skipBreak(text: String, at: Int) =
        if (text[at] == '\r' && at + 1 < text.length && text[at + 1] == '\n') at + 2 else at + 1

    private fun tokenize(text: String, d: ShellDialect): List<String> {
        val tokens = mutableListOf<String>()
        val sb = StringBuilder()
        var started = false
        var i = 0
        val esc = when (d) {
            ShellDialect.BASH -> '\\'
            ShellDialect.POWERSHELL -> '`'
            ShellDialect.CMD -> '^'
        }
        while (i < text.length) {
            val c = text[i]
            when {
                c == esc && isBreak(text, i + 1) -> i = skipBreak(text, i + 1)
                c.isWhitespace() -> {
                    if (started) {
                        tokens += sb.toString()
                        sb.setLength(0)
                        started = false
                    }
                    i++
                }
                c == '\'' && d != ShellDialect.CMD -> {
                    i = readSingle(text, i + 1, d, sb)
                    started = true
                }
                c == '"' -> {
                    i = readDouble(text, i + 1, d, sb)
                    started = true
                }
                d == ShellDialect.CMD && c == '%' && i + 1 < text.length && text[i + 1] == '%' -> {
                    sb.append('%')
                    started = true
                    i += 2
                }
                c == esc && i + 1 < text.length -> {
                    sb.append(text[i + 1])
                    started = true
                    i += 2
                }
                else -> {
                    sb.append(c)
                    started = true
                    i++
                }
            }
        }
        if (started) tokens += sb.toString()
        return tokens
    }

    private fun readSingle(text: String, start: Int, d: ShellDialect, sb: StringBuilder): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == '\'') {
                if (d == ShellDialect.POWERSHELL && i + 1 < text.length && text[i + 1] == '\'') {
                    sb.append('\'')
                    i += 2
                    continue
                }
                return i + 1
            }
            if (d == ShellDialect.POWERSHELL && c == '\\' && i + 1 < text.length && text[i + 1] == '"') {
                sb.append('"')
                i += 2
                continue
            }
            sb.append(c)
            i++
        }
        throw CurlParseException("Unterminated single quote")
    }

    private fun readDouble(text: String, start: Int, d: ShellDialect, sb: StringBuilder): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            when (d) {
                ShellDialect.BASH -> when {
                    c == '"' -> return i + 1
                    c == '\\' && i + 1 < text.length && text[i + 1] in "\"\\$`" -> {
                        sb.append(text[i + 1])
                        i += 2
                    }
                    c == '\\' && isBreak(text, i + 1) -> i = skipBreak(text, i + 1)
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
                ShellDialect.POWERSHELL -> when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        sb.append('"')
                        i += 2
                    }
                    c == '"' -> return i + 1
                    c == '`' && i + 1 < text.length -> {
                        sb.append(
                            when (val n = text[i + 1]) {
                                'n' -> '\n'
                                't' -> '\t'
                                'r' -> '\r'
                                '0' -> '\u0000'
                                else -> n
                            }
                        )
                        i += 2
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
                ShellDialect.CMD -> when {
                    c == '\\' -> {
                        var n = 0
                        while (i + n < text.length && text[i + n] == '\\') n++
                        if (i + n < text.length && text[i + n] == '"') {
                            repeat(n / 2) { sb.append('\\') }
                            if (n % 2 == 1) {
                                sb.append('"')
                                i += n + 1
                            } else {
                                return i + n + 1
                            }
                        } else {
                            repeat(n) { sb.append('\\') }
                            i += n
                        }
                    }
                    c == '"' -> return i + 1
                    c == '%' && i + 1 < text.length && text[i + 1] == '%' -> {
                        sb.append('%')
                        i += 2
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
        }
        throw CurlParseException("Unterminated double quote")
    }
}
