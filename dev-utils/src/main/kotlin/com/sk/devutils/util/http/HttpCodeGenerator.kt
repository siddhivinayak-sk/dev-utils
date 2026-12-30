package com.sk.devutils.util.http

enum class CodeLanguage(val label: String) {
    CURL("cURL"),
    JAVASCRIPT_FETCH("JavaScript fetch"),
    PYTHON_REQUESTS("Python requests"),
    JAVA_HTTP_CLIENT("Java HttpClient"),
    KOTLIN("Kotlin"),
    GO("Go"),
    CSHARP("C#"),
    PHP("PHP"),
    RUST("Rust")
}

internal sealed interface GenBody {
    data object None : GenBody
    data class Text(val text: String) : GenBody
    data class File(val path: String) : GenBody
}

internal data class GenRequest(
    val method: String,
    val url: String,
    val headers: List<Pair<String, String>>,
    val body: GenBody,
    val insecure: Boolean,
    val followRedirects: Boolean,
    val http1: Boolean
)

object HttpCodeGenerator {
    private const val BOUNDARY = "----DevUtilsBoundary"

    fun generate(
        model: HttpRequestModel,
        language: CodeLanguage,
        includeSecrets: Boolean = false,
        shell: ShellDialect = ShellDialect.BASH
    ): String {
        if (language == CodeLanguage.CURL) return CurlCodec.render(model, shell, includeSecrets)
        val r = prepare(model, includeSecrets)
        return when (language) {
            CodeLanguage.JAVASCRIPT_FETCH -> javascript(r)
            CodeLanguage.PYTHON_REQUESTS -> python(r)
            CodeLanguage.JAVA_HTTP_CLIENT -> java(r)
            CodeLanguage.KOTLIN -> kotlin(r)
            CodeLanguage.GO -> go(r)
            CodeLanguage.CSHARP -> csharp(r)
            CodeLanguage.PHP -> php(r)
            CodeLanguage.RUST -> rust(r)
            CodeLanguage.CURL -> ""
        }
    }

    private fun prepare(source: HttpRequestModel, includeSecrets: Boolean): GenRequest {
        val m = if (includeSecrets) source else SecretMasker.mask(source)
        val url = UrlParts.build(m).let { if (includeSecrets) it else SecretMasker.maskUrl(it) }
        val headers = m.headers.filter { it.enabled }.map { it.name to it.value }.toMutableList()
        when (val a = m.auth) {
            is HttpAuth.Basic -> headers += "Authorization" to
                if (includeSecrets) CurlCodec.basicHeader(a.username, a.password) else "Basic ${SecretMasker.MASK}"
            is HttpAuth.Bearer -> headers += "Authorization" to "Bearer ${a.token}"
            is HttpAuth.ApiKey -> if (!a.inQuery) headers += a.name to a.value
            is HttpAuth.CustomHeader -> headers += a.name to a.value
            is HttpAuth.Digest -> headers += "Authorization" to "Digest <computed per challenge>"
            is HttpAuth.OAuth1 -> headers += "Authorization" to "OAuth <computed signature>"
            is HttpAuth.Hawk -> headers += "Authorization" to "Hawk <computed signature>"
            is HttpAuth.EdgeGrid -> headers += "Authorization" to "EG1-HMAC-SHA256 <computed signature>"
            is HttpAuth.AwsSigV4 -> headers += "Authorization" to "AWS4-HMAC-SHA256 <computed signature>"
            is HttpAuth.JwtBearer -> headers += "Authorization" to "Bearer <JWT>"
            is HttpAuth.Asap -> headers += "Authorization" to "Bearer <ASAP JWT>"
            HttpAuth.None -> Unit
            is HttpAuth.OAuth2 -> headers += "Authorization" to "Bearer <OAuth 2.0 access token>"
            is HttpAuth.BrowserCookie -> headers += "Cookie" to "<browser session cookies>"
        }
        val cookies = m.cookies.filter { it.enabled }
        if (cookies.isNotEmpty()) headers += "Cookie" to cookies.joinToString("; ") { "${it.name}=${it.value}" }
        val hasType = { headers.any { h -> h.first.equals("Content-Type", ignoreCase = true) } }
        val body: GenBody = when (val b = m.body) {
            HttpBody.None -> GenBody.None
            is HttpBody.Raw -> {
                if (!hasType()) headers += "Content-Type" to b.contentType
                GenBody.Text(b.text)
            }
            is HttpBody.Form -> {
                if (!hasType()) headers += "Content-Type" to "application/x-www-form-urlencoded"
                GenBody.Text(UrlParts.formString(b.fields))
            }
            is HttpBody.GraphQl -> {
                if (!hasType()) headers += "Content-Type" to "application/json"
                GenBody.Text(CurlCodec.graphQlJson(b))
            }
            is HttpBody.Binary -> {
                if (!hasType()) headers += "Content-Type" to b.contentType
                GenBody.File(b.file.toString())
            }
            is HttpBody.Multipart -> {
                headers.removeAll { it.first.equals("Content-Type", ignoreCase = true) }
                headers += "Content-Type" to "multipart/form-data; boundary=$BOUNDARY"
                GenBody.Text(multipartText(b))
            }
        }
        return GenRequest(
            method = m.method.uppercase(),
            url = url,
            headers = headers,
            body = body,
            insecure = m.tls.trustAll,
            followRedirects = m.options.followRedirects,
            http1 = m.version == HttpVersionChoice.HTTP_1_1
        )
    }

    private fun multipartText(body: HttpBody.Multipart): String = buildString {
        body.parts.forEach { part ->
            append("--").append(BOUNDARY).append("\r\n")
            val file = part.file
            if (file != null) {
                append("Content-Disposition: form-data; name=\"").append(part.name).append("\"; filename=\"")
                    .append(part.fileName ?: file.fileName.toString()).append("\"\r\n")
                append("Content-Type: ").append(part.contentType ?: "application/octet-stream").append("\r\n\r\n")
                append("<contents of ").append(file).append(">")
            } else {
                append("Content-Disposition: form-data; name=\"").append(part.name).append("\"\r\n\r\n")
                append(part.text ?: "")
            }
            append("\r\n")
        }
        append("--").append(BOUNDARY).append("--\r\n")
    }

    private fun lit(s: String, dollar: Boolean = false, rust: Boolean = false): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '"' -> sb.append("\\\"")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c == '$' && dollar -> sb.append("\\$")
                c < ' ' -> sb.append(if (rust) "\\u{%x}".format(c.code) else "\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private fun phpLit(s: String): String = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"

    private fun javascript(r: GenRequest): String = buildString {
        append("const response = await fetch(").append(lit(r.url)).append(", {\n")
        append("  method: ").append(lit(r.method))
        if (!r.followRedirects) append(",\n  redirect: \"manual\"")
        if (r.headers.isNotEmpty()) {
            append(",\n  headers: {\n")
            append(r.headers.joinToString(",\n") { "    ${lit(it.first)}: ${lit(it.second)}" })
            append("\n  }")
        }
        when (val b = r.body) {
            GenBody.None -> Unit
            is GenBody.Text -> append(",\n  body: ").append(lit(b.text))
            is GenBody.File -> append(",\n  body: require(\"fs\").readFileSync(").append(lit(b.path)).append(")")
        }
        append("\n});\n")
        append("const text = await response.text();\n")
        append("console.log(response.status, text);\n")
    }

    private fun python(r: GenRequest): String = buildString {
        append("import requests\n\n")
        append("response = requests.request(\n")
        append("    ").append(lit(r.method)).append(",\n")
        append("    ").append(lit(r.url))
        if (r.headers.isNotEmpty()) {
            append(",\n    headers={\n")
            append(r.headers.joinToString(",\n") { "        ${lit(it.first)}: ${lit(it.second)}" })
            append("\n    }")
        }
        when (val b = r.body) {
            GenBody.None -> Unit
            is GenBody.Text -> append(",\n    data=").append(lit(b.text)).append(".encode(\"utf-8\")")
            is GenBody.File -> append(",\n    data=open(").append(lit(b.path)).append(", \"rb\")")
        }
        if (!r.followRedirects) append(",\n    allow_redirects=False")
        if (r.insecure) append(",\n    verify=False")
        append("\n)\n")
        append("print(response.status_code, response.text)\n")
    }

    private fun javaLike(r: GenRequest, kotlin: Boolean): String {
        val q = { s: String -> lit(s, dollar = kotlin) }
        val publisher = when (val b = r.body) {
            GenBody.None -> "HttpRequest.BodyPublishers.noBody()"
            is GenBody.Text -> "HttpRequest.BodyPublishers.ofString(${q(b.text)})"
            is GenBody.File -> "HttpRequest.BodyPublishers.ofFile(java.nio.file.Path.of(${q(b.path)}))"
        }
        val version = if (r.http1) "HttpClient.Version.HTTP_1_1" else "HttpClient.Version.HTTP_2"
        val redirect = if (r.followRedirects) "HttpClient.Redirect.NORMAL" else "HttpClient.Redirect.NEVER"
        val end = if (kotlin) "" else ";"
        val builder = buildString {
            append("HttpRequest.newBuilder()\n")
            append("        .uri(URI.create(").append(q(r.url)).append("))\n")
            r.headers.forEach { append("        .header(").append(q(it.first)).append(", ").append(q(it.second)).append(")\n") }
            append("        .method(").append(q(r.method)).append(", ").append(publisher).append(")\n")
            append("        .build()")
        }
        val imports = "import java.net.URI$end\nimport java.net.http.HttpClient$end\n" +
            "import java.net.http.HttpRequest$end\nimport java.net.http.HttpResponse$end\n"
        return if (kotlin) {
            imports + "\nfun main() {\n" +
                "    val client = HttpClient.newBuilder().version($version).followRedirects($redirect).build()\n" +
                "    val request = $builder\n" +
                "    val response = client.send(request, HttpResponse.BodyHandlers.ofString())\n" +
                "    println(\"\${response.statusCode()} \${response.body()}\")\n" +
                "}\n"
        } else {
            imports + "\npublic class Main {\n" +
                "    public static void main(String[] args) throws Exception {\n" +
                "        HttpClient client = HttpClient.newBuilder().version($version).followRedirects($redirect).build();\n" +
                "        HttpRequest request = $builder;\n" +
                "        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());\n" +
                "        System.out.println(response.statusCode() + \" \" + response.body());\n" +
                "    }\n" +
                "}\n"
        }
    }

    private fun java(r: GenRequest) = javaLike(r, kotlin = false)

    private fun kotlin(r: GenRequest) = javaLike(r, kotlin = true)

    private fun go(r: GenRequest): String {
        val imports = sortedSetOf("fmt", "io", "net/http")
        val bodyArg: String
        val prelude = StringBuilder()
        when (val b = r.body) {
            GenBody.None -> bodyArg = "nil"
            is GenBody.Text -> {
                imports += "strings"
                bodyArg = "strings.NewReader(${lit(b.text)})"
            }
            is GenBody.File -> {
                imports += "bytes"
                imports += "os"
                prelude.append("\tdata, err := os.ReadFile(${lit(b.path)})\n\tif err != nil {\n\t\tpanic(err)\n\t}\n")
                bodyArg = "bytes.NewReader(data)"
            }
        }
        if (r.insecure) imports += "crypto/tls"
        return buildString {
            append("package main\n\nimport (\n")
            imports.forEach { append("\t\"").append(it).append("\"\n") }
            append(")\n\nfunc main() {\n")
            append(prelude)
            append("\treq, err := http.NewRequest(${lit(r.method)}, ${lit(r.url)}, $bodyArg)\n")
            append("\tif err != nil {\n\t\tpanic(err)\n\t}\n")
            r.headers.forEach { append("\treq.Header.Add(${lit(it.first)}, ${lit(it.second)})\n") }
            append("\tclient := &http.Client{")
            val parts = mutableListOf<String>()
            if (r.insecure) {
                parts += "Transport: &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: true}}"
            }
            if (!r.followRedirects) {
                parts += "CheckRedirect: func(req *http.Request, via []*http.Request) error { return http.ErrUseLastResponse }"
            }
            append(parts.joinToString(", "))
            append("}\n")
            append("\tresp, err := client.Do(req)\n\tif err != nil {\n\t\tpanic(err)\n\t}\n")
            append("\tdefer resp.Body.Close()\n")
            append("\tout, _ := io.ReadAll(resp.Body)\n")
            append("\tfmt.Println(resp.StatusCode, string(out))\n}\n")
        }
    }

    private fun csharp(r: GenRequest): String = buildString {
        append("using System;\nusing System.IO;\nusing System.Net.Http;\nusing System.Text;\n\n")
        val handler = r.insecure || !r.followRedirects
        if (handler) {
            append("using var handler = new HttpClientHandler();\n")
            if (!r.followRedirects) append("handler.AllowAutoRedirect = false;\n")
            if (r.insecure) {
                append("handler.ServerCertificateCustomValidationCallback = HttpClientHandler.DangerousAcceptAnyServerCertificateValidator;\n")
            }
            append("using var client = new HttpClient(handler);\n")
        } else {
            append("using var client = new HttpClient();\n")
        }
        append("using var request = new HttpRequestMessage(new HttpMethod(${lit(r.method)}), ${lit(r.url)});\n")
        val hasBody = r.body !is GenBody.None
        when (val b = r.body) {
            GenBody.None -> Unit
            is GenBody.Text -> append("request.Content = new StringContent(${lit(b.text)}, Encoding.UTF8);\n")
            is GenBody.File -> append("request.Content = new ByteArrayContent(File.ReadAllBytes(${lit(b.path)}));\n")
        }
        r.headers.forEach { (name, value) ->
            val isContent = hasBody && name.lowercase().startsWith("content-")
            if (isContent) {
                append("request.Content.Headers.Remove(${lit(name)});\n")
                append("request.Content.Headers.TryAddWithoutValidation(${lit(name)}, ${lit(value)});\n")
            } else {
                append("request.Headers.TryAddWithoutValidation(${lit(name)}, ${lit(value)});\n")
            }
        }
        append("using var response = await client.SendAsync(request);\n")
        append("Console.WriteLine((int)response.StatusCode + \" \" + await response.Content.ReadAsStringAsync());\n")
    }

    private fun php(r: GenRequest): String = buildString {
        append("<?php\n\n\$ch = curl_init();\ncurl_setopt_array(\$ch, [\n")
        append("    CURLOPT_URL => ${phpLit(r.url)},\n")
        append("    CURLOPT_CUSTOMREQUEST => ${phpLit(r.method)},\n")
        append("    CURLOPT_RETURNTRANSFER => true,\n")
        append("    CURLOPT_FOLLOWLOCATION => ${r.followRedirects},\n")
        if (r.insecure) append("    CURLOPT_SSL_VERIFYPEER => false,\n    CURLOPT_SSL_VERIFYHOST => 0,\n")
        if (r.headers.isNotEmpty()) {
            append("    CURLOPT_HTTPHEADER => [\n")
            r.headers.forEach { append("        ${phpLit(it.first + ": " + it.second)},\n") }
            append("    ],\n")
        }
        when (val b = r.body) {
            GenBody.None -> Unit
            is GenBody.Text -> append("    CURLOPT_POSTFIELDS => ${phpLit(b.text)},\n")
            is GenBody.File -> append("    CURLOPT_POSTFIELDS => file_get_contents(${phpLit(b.path)}),\n")
        }
        append("]);\n\$response = curl_exec(\$ch);\ncurl_close(\$ch);\necho \$response;\n")
    }

    private fun rust(r: GenRequest): String = buildString {
        val q = { s: String -> lit(s, rust = true) }
        append("use reqwest::blocking::Client;\n\n")
        append("fn main() -> Result<(), Box<dyn std::error::Error>> {\n")
        append("    let client = Client::builder()\n")
        if (r.insecure) append("        .danger_accept_invalid_certs(true)\n")
        if (!r.followRedirects) append("        .redirect(reqwest::redirect::Policy::none())\n")
        append("        .build()?;\n")
        append("    let response = client\n")
        append("        .request(reqwest::Method::from_bytes(${q(r.method)}.as_bytes())?, ${q(r.url)})\n")
        r.headers.forEach { append("        .header(${q(it.first)}, ${q(it.second)})\n") }
        when (val b = r.body) {
            GenBody.None -> Unit
            is GenBody.Text -> append("        .body(${q(b.text)})\n")
            is GenBody.File -> append("        .body(std::fs::read(${q(b.path)})?)\n")
        }
        append("        .send()?;\n")
        append("    println!(\"{} {}\", response.status().as_u16(), response.text()?);\n")
        append("    Ok(())\n}\n")
    }
}
