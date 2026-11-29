package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object SecurityExamples {

    val all: Map<String, List<UtilityExample>> = mapOf(
        examplesOf("magic-decoder") {
            add(
                "base64-greeting",
                "SGVsbG8gV29ybGQh",
                options = mapOf("candidate" to "AUTO", "peel" to "false")
            )
            add(
                "layered-base64-hex",
                "NDg2NTZjNmM2ZjIwNTc2ZjcyNmM2NA==",
                options = mapOf("candidate" to "AUTO", "peel" to "true", "maxLayers" to "5")
            )
        },
        examplesOf("hash-identifier") {
            add("md5-digest", "5d41402abc4b2a76b9719d911017c592")
            add("bcrypt-hash", "\$2b\$10\$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy")
        },
        examplesOf("jwt-inspector") {
            add(
                "weak-secret-check",
                ExampleSamples.TOKEN,
                "secret\npassword\n123456\n" + ExampleSamples.SECRET
            )
        },
        examplesOf("ioc-extractor") {
            add(
                "incident-notes",
                "Beacon to hxxps://malicious[.]example[.]com/payload from 203.0.113.42 and 198.51.100.7.\n" +
                    "Contact: attacker@bad.example.org\n" +
                    "Dropped file hash: d41d8cd98f00b204e9800998ecf8427e\n" +
                    "Also seen: https://cdn.example.net/a.js and CVE-2024-3094.",
                options = mapOf("export" to "PLAIN", "keepDefanged" to "false")
            )
        },
        examplesOf("defang") {
            add(
                "defang-indicators",
                "Visit https://malicious.example.com/login and mail attacker@bad.example.org from 203.0.113.42",
                options = mapOf("mode" to "DEFANG")
            )
            add(
                "refang-indicators",
                "hxxps://malicious[.]example[.]com/login attacker[@]bad[.]example[.]org 203[.]0[.]113[.]42",
                options = mapOf("mode" to "REFANG")
            )
        }
    )
}
