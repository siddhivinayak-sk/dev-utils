package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object EncodingExamples {

    val all: Map<String, List<UtilityExample>> = mapOf(
        examplesOf("base64") {
            add("encode-text", "Hello, Dev Utils!", options = mapOf("mode" to "ENCODE", "variant" to "STANDARD"))
            add("decode-text", "SGVsbG8sIERldiBVdGlscyE=", options = mapOf("mode" to "DECODE", "variant" to "STANDARD"))
            add(
                "encode-url-safe",
                "subjects?_d=>>>~",
                options = mapOf("mode" to "ENCODE", "variant" to "URL_SAFE_NO_PADDING")
            )
        },
        examplesOf("url") {
            add(
                "encode-component",
                "name=Jane Doe&city=São Paulo",
                options = mapOf("mode" to "encode", "scope" to "component")
            )
            add("decode-component", "name%3DJane%20Doe%26city%3DS%C3%A3o%20Paulo", options = mapOf("mode" to "decode"))
            add("parse-url", "https://example.com:8443/search?q=dev+utils&page=2#results", options = mapOf("mode" to "parse"))
            add("parse-components", "https://example.com:8443/search?q=dev+utils&page=2#results",
                options = mapOf("mode" to "parse-components"))
        },
        examplesOf("html-entity") {
            add(
                "encode-markup",
                "<p class=\"note\">Tom & Jerry's café</p>",
                options = mapOf("mode" to "ENCODE", "entitySet" to "NAMED", "scope" to "RESERVED")
            )
            add("decode-entities", "&lt;p&gt;Caf&eacute; &amp; cr&egrave;me&lt;/p&gt;", options = mapOf("mode" to "DECODE"))
        },
        examplesOf("escape") {
            add(
                "escape-json",
                "He said \"hello\"\nC:\\temp\\file.txt",
                options = mapOf("context" to "JSON", "direction" to "ESCAPE")
            )
            add(
                "unescape-java",
                "Hello\\tWorld\\nCaf\\u00e9",
                options = mapOf("context" to "JAVA", "direction" to "UNESCAPE")
            )
            add("escape-unicode", "Caf\u00e9 \uD83D\uDE00", options = mapOf("context" to "UNICODE", "direction" to "ESCAPE"))
            add("unescape-unicode", "Caf\\u00E9 \\uD83D\\uDE00", options = mapOf("context" to "UNICODE", "direction" to "UNESCAPE"))
        },
        examplesOf("gzip") {
            add(
                "compress-text",
                "Dev Utils compresses text. Dev Utils compresses text. Dev Utils compresses text.",
                options = mapOf("direction" to "COMPRESS", "algorithm" to "GZIP", "level" to "6")
            )
            add(
                "decompress-base64",
                "H4sIAAAAAAAEAHNJLVMILcnMKVZIzs8tKEotLk4tVihJrSjRU3AhRwoAWUxOzlAAAAA=",
                options = mapOf("direction" to "DECOMPRESS", "algorithm" to "GZIP", "inputEncoding" to "BASE64")
            )
        },
        examplesOf("base-convert") {
            add(
                "decimal-to-others",
                "255",
                options = mapOf(
                    "sourceBase" to "10",
                    "targetBases" to "2, 8, 10, 16",
                    "bitWidth" to "32",
                    "interpretation" to "signed"
                )
            )
            add(
                "hex-to-binary",
                "ff",
                options = mapOf(
                    "sourceBase" to "16",
                    "targetBases" to "2, 10",
                    "bitWidth" to "32",
                    "interpretation" to "unsigned"
                )
            )
        }
    )
}
