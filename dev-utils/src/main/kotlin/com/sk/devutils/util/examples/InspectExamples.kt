package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object InspectExamples {

    private const val MARKDOWN_SAMPLE =
        "# Release notes\n\nThe **Dev Utils** app now supports:\n\n- JSON formatting\n- *Regex* testing\n" +
            "- `Base64` encoding\n\n| Tool | Status |\n|------|--------|\n| JSON | done |\n| Regex | done |\n"

    val all: Map<String, List<UtilityExample>> = mapOf(
        examplesOf("cron") {
            add(
                "weekday-mornings",
                "*/15 9-17 * * 1-5",
                options = mapOf("mode" to "PARSE", "format" to "AUTO", "count" to "5", "zone" to "UTC")
            )
            add(
                "quartz-expression",
                "0 30 8 ? * MON-FRI *",
                options = mapOf("mode" to "PARSE", "format" to "QUARTZ", "count" to "5", "zone" to "UTC")
            )
            add(
                "build-weekday-nine",
                options = mapOf(
                    "mode" to "BUILD",
                    "format" to "UNIX",
                    "count" to "5",
                    "zone" to "UTC",
                    "minute" to "0",
                    "hour" to "9",
                    "dayOfMonth" to "*",
                    "month" to "*",
                    "dayOfWeek" to "1-5"
                )
            )
        },
        examplesOf("regex") {
            add(
                "match-emails",
                "Contact: alice@example.com, bob@test.org",
                options = mapOf(
                    "mode" to "MATCH",
                    "library" to "NONE",
                    "pattern" to "(\\w+)@(\\w+\\.\\w+)",
                    "global" to "true",
                    "explain" to "true"
                )
            )
            add(
                "replace-whitespace",
                "too    many     spaces   here",
                options = mapOf(
                    "mode" to "REPLACE",
                    "library" to "NONE",
                    "pattern" to "\\s+",
                    "replacement" to " ",
                    "global" to "true"
                )
            )
            add(
                "library-iso-date",
                "2024-03-15",
                options = mapOf("mode" to "MATCH", "library" to "ISO_DATE", "global" to "false")
            )
        },
        examplesOf("glob") {
            add(
                "kotlin-sources",
                "src/main/App.kt\nsrc/test/AppTest.kt\nREADME.md\nbuild/output.txt\ndocs/guide.md",
                options = mapOf("glob" to "**/*.kt", "semantics" to "UNIX")
            )
        },
        examplesOf("markdown") {
            add("preview-notes", MARKDOWN_SAMPLE, options = mapOf("mode" to "PREVIEW"))
            add("export-html", MARKDOWN_SAMPLE, options = mapOf("mode" to "EXPORT_HTML"))
        },
        examplesOf("checksum") {
            add(
                "text-digests",
                "hello world",
                options = mapOf("sha256" to "true", "md5" to "true", "crc32" to "true", "representation" to "HEX_LOWER")
            )
            add(
                "verify-sha256",
                "hello world",
                options = mapOf(
                    "sha256" to "true",
                    "representation" to "HEX_LOWER",
                    "expected" to "b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9"
                )
            )
        },
        examplesOf("hash-generator") {
            add(
                "sha-family",
                "hello world",
                options = mapOf("algorithms" to "SHA-256,SHA-512", "hmac" to "false", "representation" to "HEX_LOWER")
            )
            add(
                "hmac-sha256",
                "The quick brown fox",
                options = mapOf(
                    "algorithms" to "SHA-256",
                    "hmac" to "true",
                    "key" to "secret",
                    "keyEncoding" to "UTF8",
                    "representation" to "HEX_LOWER"
                )
            )
        },
        examplesOf("certificate-decoder") {
            add("pem-certificate", ExampleSamples.CERTIFICATE, options = mapOf("documentType" to "certificate"))
            add("pem-csr", ExampleSamples.CSR, options = mapOf("documentType" to "csr"))
            add("pem-crl", ExampleSamples.CRL, options = mapOf("documentType" to "crl"))
        },
        examplesOf("jwt") {
            add("decode-token", ExampleSamples.TOKEN, options = mapOf("mode" to "DECODE"))
            add(
                "verify-hs256",
                ExampleSamples.TOKEN,
                options = mapOf(
                    "mode" to "VERIFY",
                    "expectedAlgorithm" to "HS256",
                    "key" to ExampleSamples.SECRET,
                    "keyFormat" to "RAW"
                )
            )
            add(
                "build-hs256",
                ExampleSamples.CLAIMS,
                options = mapOf(
                    "mode" to "BUILD",
                    "algorithm" to "HS256",
                    "key" to ExampleSamples.SECRET,
                    "keyFormat" to "RAW",
                    "typ" to "JWT",
                    "issuedAtNow" to "true",
                    "expiresIn" to "3600",
                    "notBeforeOffset" to "0",
                    "generateJti" to "true"
                )
            )
        },
        examplesOf("text-compare") {
            add(
                "changed-config",
                "name = dev-utils\nversion = 1.0\nmode = debug\nport = 8080\n",
                "name = dev-utils\nversion = 1.1\nmode = release\nport = 8080\nlogging = on\n",
                mapOf("view" to "SIDE_BY_SIDE", "granularity" to "WORD", "ignoreWhitespace" to "false", "ignoreCase" to "false")
            )
        }
    )
}
