package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object ExpansionExamples {

    private const val JWKS_SAMPLE =
        "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"2011-04-29\",\"alg\":\"RS256\",\"use\":\"sig\",\"e\":\"AQAB\"," +
            "\"n\":\"0vx7agoebGcQSuuPiLJXZptN9nndrQmbXEps2aiAFbWhM78LhWx4cbbfAAtVT86zwu1RK7aPFFxuhDR1L6tSoc_BJECPebWKRXjBZCiF" +
            "V4n3oknjhMstn64tZ_2W-5JsGY4Hc5n9yBXArwl93lqt7_RN5w6Cf0h4QyQ5v-65YGjQR0_FDW2QvzqY368QQMicAtaSqzs8KJZgnYb9c7d0zg" +
            "dAZHzu6qMQvRL5hajrn1n91CbOpbISD08qNLyrdkt-bFTWhAI4vMQFh6WeZu0fM4lFd2NcRwr3XPksINHaQ-G_xBniIqbw0Ls1jF44-csFCur-" +
            "kEgU8awapJzKnqDKgw\"}]}"

    private const val EMAIL_PATTERN = "\\b[\\w.]+@[\\w.]+\\b"

    private const val FORM_FIELDS = "name|text|1|50,700,200,20\nagree|checkbox|1|50,660,15,15"

    val all: Map<String, List<UtilityExample>> by lazy {
        mapOf(
            examplesOf("jwks-convert") {
                add("convert-pasted", input = JWKS_SAMPLE)
            },
            examplesOf("text-suite") {
                add("uppercase", input = "hello world", options = mapOf("action" to "case.upper"))
            },
            examplesOf("http-client") {
                add(
                    "get-request",
                    options = mapOf("method" to "GET", "url" to "https://example.org/", "view" to "PRETTY")
                )
            },
            examplesOf("notes") {
                add("search-notes", input = "release", options = mapOf("operation" to "SEARCH"))
            },
            examplesOf("pdf.creator") {
                add(
                    "text-to-pdf",
                    input = "Dev Utils PDF Creator\nThis page was created from plain text.",
                    options = mapOf("mode" to "text", "pageSize" to "A4", "margin" to "36", "fontSize" to "11")
                )
            },
            examplesOf("pdf.extractor") {
                add("document-info", options = mapOf("action" to "info"), binaryInput = ExamplePdfs.sample())
            },
            examplesOf("pdf.organizer") {
                add(
                    "rotate-pages",
                    options = mapOf("action" to "rotate", "pages" to "2", "degrees" to "90"),
                    binaryInput = ExamplePdfs.sample()
                )
            },
            examplesOf("pdf.forms") {
                add(
                    "create-fields",
                    options = mapOf("action" to "create", "fields" to FORM_FIELDS),
                    binaryInput = ExamplePdfs.blank()
                )
            },
            examplesOf("pdf.security") {
                add(
                    "encrypt-aes-256",
                    options = mapOf(
                        "action" to "encrypt",
                        "newUserPassword" to "example-password",
                        "strength" to "AES-256"
                    ),
                    binaryInput = ExamplePdfs.sample()
                )
            },
            examplesOf("pdf.pdfa-validator") {
                ExamplePdfs.compliant()?.let { sample ->
                    add("check-pdfa-2b", options = mapOf("flavour" to "PDF/A-2b", "format" to "text"), binaryInput = sample)
                }
            },
            examplesOf("pdf.redactor") {
                add(
                    "preview-email",
                    options = mapOf(
                        "action" to "preview",
                        "searchText" to EMAIL_PATTERN,
                        "searchMode" to "regex"
                    ),
                    binaryInput = ExamplePdfs.sample()
                )
            },
            examplesOf("pdf.pdfa-repairer") {
                add(
                    "plan-pdfa-2b",
                    options = mapOf("action" to "Plan", "flavour" to "PDF/A-2b"),
                    binaryInput = ExamplePdfs.sample()
                )
            },
            examplesOf("pdf.ocr") {
                add(
                    "read-image-text",
                    options = mapOf("output" to "Plain text", "languages" to "eng"),
                    binaryInput = ExampleImages.png()
                )
            }
        )
    }
}
