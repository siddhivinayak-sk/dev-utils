package com.sk.devutils.util.keywords

internal object TextToolKeywords {

    val all: Map<String, List<String>> = mapOf(
        "html-entity" to listOf("html", "entities", "escape html", "ampersand", "named entity", "numeric entity", "encode", "decode"),
        "url" to listOf("percent encoding", "uri", "query string", "urlencode", "urldecode", "encode", "decode", "parameters"),
        "gzip" to listOf("compress", "decompress", "zlib", "deflate", "zip", "archive", "inflate", "compression ratio"),
        "base64" to listOf("encode", "decode", "base64url", "data uri", "mime", "binary to text", "image to base64"),
        "escape" to listOf("unescape", "backslash", "quote", "string literal", "unicode escape", "text to unicode", "unicode to text", "java", "json string", "csv", "regex escape"),
        "base-convert" to listOf("binary", "hex", "hexadecimal", "octal", "decimal", "radix", "bit", "integer", "twos complement"),
        "xml-format" to listOf("pretty print", "minify", "indent", "beautify", "prettify", "xml", "markup", "xsd generator"),
        "json-yaml" to listOf("convert", "yaml", "json", "yml", "toml", "typed xml", "transform", "serialization"),
        "json-format" to listOf("pretty print", "minify", "jsonpath", "json schema", "json schema generator", "validate", "beautify", "prettify", "sort keys", "lint"),
        "sql-format" to listOf("sql", "beautify", "pretty print", "query", "mysql", "postgres", "oracle", "tsql", "prettify"),
        "yaml-validate" to listOf("yml", "lint", "syntax check", "schema", "validate", "check", "duplicate keys"),
        "xml-validate" to listOf("xsd", "dtd", "well-formed", "namespace", "schema", "lint", "check", "validate"),
        "uuid" to listOf("guid", "unique identifier", "random id", "uuid v4", "uuid v7", "uuid v1", "identifier"),
        "image-compress" to listOf("png", "png compressor", "jpg", "jpeg", "optimize", "shrink", "reduce size", "image size", "metadata"),
        "image-convert" to listOf("png", "jpg", "jpeg", "gif", "bmp", "tiff", "webp", "resize", "image format"),
        "timestamp" to listOf("epoch", "unix time", "date", "time", "iso 8601", "milliseconds", "time zone", "utc", "datetime"),
        "password" to listOf("passphrase", "random password", "strong password", "secret", "entropy", "diceware", "pin"),
        "lorem" to listOf("placeholder", "dummy text", "filler text", "sample text", "paragraph", "ipsum", "random text"),
        "glob" to listOf("wildcard", "file pattern", "path match", "gitignore", "star", "pattern", "match files"),
        "cron" to listOf("schedule", "crontab", "quartz", "next run", "scheduler", "job", "expression", "every minute"),
        "markdown" to listOf("md", "mermaid", "diagram", "render", "html preview", "commonmark", "preview"),
        "regex" to listOf("regular expression", "pattern", "match", "replace", "capture group", "pcre", "java regex", "test regex"),
        "checksum" to listOf("file hash", "crc32", "adler32", "sha256", "md5", "sha1", "verify download", "integrity", "digest"),
        "text-compare" to listOf("diff", "difference", "compare text", "side by side", "merge", "changes", "patch", "compare files")
    )
}
