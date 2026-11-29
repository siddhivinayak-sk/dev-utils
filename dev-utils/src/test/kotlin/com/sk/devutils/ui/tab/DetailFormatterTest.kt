package com.sk.devutils.ui.tab

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DetailFormatterTest {

    @Test
    fun labelComesFromTheUtilityKeyThenTheSharedKey() {
        assertEquals("Variant", DetailFormatter.label("base64", "variant"))
        assertEquals("Mode", DetailFormatter.label("base64", "mode"))
        assertEquals("Output length (bytes)", DetailFormatter.label("hash-generator", "outputLength"))
        assertEquals("Output length (characters)", DetailFormatter.label("escape", "outputLength"))
        assertEquals("Mode", DetailFormatter.label("url", "mode"))
    }

    @Test
    fun indexedAndAlgorithmKeysUsePatternLabels() {
        assertEquals("Run 3", DetailFormatter.label("cron", "run.3"))
        assertEquals("Run 3 (UTC)", DetailFormatter.label("cron", "runUtc.3"))
        assertEquals("Result (SHA-256)", DetailFormatter.label("hash-generator", "result.SHA-256"))
        assertEquals("SHA-256", DetailFormatter.label("checksum", "SHA-256"))
        assertEquals("SHA-256 verification", DetailFormatter.label("checksum", "SHA-256.verification"))
        assertEquals("Output representation", DetailFormatter.label("checksum", "representation"))
        assertEquals("Certificate 2 subject", DetailFormatter.label("certificate-decoder", "certificate.2.subject"))
        assertEquals("Step 4", DetailFormatter.label("crypto.encoding", "step.4"))
    }

    @Test
    fun missingLabelIsReportedByLabelOrNullAndHumanizedOtherwise() {
        assertNull(DetailFormatter.labelOrNull("jwt", "fooBarBaz"))
        assertNotNull(DetailFormatter.labelOrNull("jwt", "iatUtc"))
        assertEquals("Foo bar baz", DetailFormatter.label("jwt", "fooBarBaz"))
        assertEquals("Thing 7 name", DetailFormatter.label("jwt", "thing.7.name"))
    }

    @Test
    fun booleansBytesAndInstantsAreHumanized() {
        assertEquals("Yes", DetailFormatter.display("verified", "true"))
        assertEquals("No", DetailFormatter.display("expired", "false"))
        assertEquals("34.2 KB (35,021 bytes)", DetailFormatter.display("originalSize", "35021"))
        assertEquals("1 B (1 byte)", DetailFormatter.display("inputBytes", "1"))
        assertEquals("89", DetailFormatter.display("characterSetSize", "89"))
        assertEquals("P-256, 256 bits", DetailFormatter.display("publicKeySize", "P-256, 256 bits"))
        assertEquals("(empty)", DetailFormatter.display("flags", ""))
        assertEquals(
            "2023-11-14 22:13:20 UTC \u00b7 2023-11-15 03:43:20 IST",
            DetailFormatter.display("iso", "2023-11-14T22:13:20Z", ZoneId.of("Asia/Kolkata"))
        )
        assertEquals("2023-11-14 22:13:20 +00:00", DetailFormatter.display("zoned", "2023-11-14 22:13:20 +00:00"))
    }

    @Test
    fun rowsKeepToolOrderAndCarryTheOriginalValue() {
        val details = linkedMapOf("zeta" to "true", "alpha" to "2048", "inputBytes" to "2048")
        val rows = DetailFormatter.rows("jwt", details)
        assertEquals(listOf("zeta", "alpha", "inputBytes"), rows.map { it.key })
        assertEquals(listOf("true", "2048", "2048"), rows.map { it.rawValue })
        assertEquals("Yes", rows[0].value)
        assertEquals("2.0 KB (2,048 bytes)", rows[2].value)
    }

    @Test
    fun textAndJsonCopyFormats() {
        val details = linkedMapOf("verified" to "true", "claims" to "{\n  \"sub\": \"1\"\n}", "salt" to "ab")
        val rows = DetailFormatter.rows("jwt", details)
        assertEquals(
            "Verified: Yes\nClaims: {\n    \"sub\": \"1\"\n  }\nSalt: ab",
            DetailFormatter.asText(rows)
        )
        assertEquals(
            "{\n  \"verified\" : \"true\",\n  \"claims\" : \"{\\n  \\\"sub\\\": \\\"1\\\"\\n}\",\n  \"salt\" : \"ab\"\n}",
            DetailFormatter.asJson(details)
        )
    }
}
