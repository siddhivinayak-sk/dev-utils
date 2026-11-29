package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object GenerateExamples {

    val all: Map<String, List<UtilityExample>> = mapOf(
        examplesOf("uuid") {
            add(
                "random-v4",
                options = mapOf("version" to "4", "count" to "3", "uppercase" to "false", "hyphens" to "true", "urn" to "false")
            )
            add(
                "name-based-v5",
                options = mapOf(
                    "version" to "5",
                    "count" to "1",
                    "namespace" to "dns",
                    "name" to "example.com"
                )
            )
            add("time-ordered-v7", options = mapOf("version" to "7", "count" to "2"))
        },
        examplesOf("password") {
            add(
                "random-characters",
                options = mapOf(
                    "mode" to "CHARACTERS",
                    "length" to "20",
                    "lowercase" to "true",
                    "uppercase" to "true",
                    "digits" to "true",
                    "symbols" to "true",
                    "count" to "3"
                )
            )
            add(
                "passphrase",
                options = mapOf("mode" to "PASSPHRASE", "wordCount" to "5", "separator" to "-", "capitalize" to "true", "count" to "2")
            )
        },
        examplesOf("lorem") {
            add("paragraphs", options = mapOf("unit" to "PARAGRAPHS", "count" to "2", "startWithLorem" to "true", "form" to "PLAIN_TEXT"))
            add("html-words", options = mapOf("unit" to "WORDS", "count" to "12", "form" to "HTML_PARAGRAPHS"))
        }
    )
}
