package com.sk.devutils.util.security

import com.sk.cryptoutils.crypto.analysis.JwtAnalysisRequest
import com.sk.cryptoutils.crypto.analysis.JwtAnalyzer
import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JwtAnalyzerParityTest {
    private val analyzer = JwtAnalyzer()
    private val tool = JwtInspectorTool()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    private fun token(header: String, payload: String): String =
        encoder.encodeToString(header.toByteArray()) + "." + encoder.encodeToString(payload.toByteArray()) + ".c2ln"

    private fun inspectorIds(token: String): Set<String> {
        val result = tool.run(
            UtilityRequest(
                token.toByteArray(Charsets.UTF_8),
                null,
                emptyMap(),
                Charsets.UTF_8,
                CancellationToken.NEVER,
                ProgressSink.IGNORED
            )
        )
        return result.details.getValue(JwtInspectorTool.DETAIL_FINDING_IDS).split(",").filter { it.isNotEmpty() }.toSet()
    }

    private val tokens = listOf(
        token("""{"alg":"none"}""", """{"sub":"a"}"""),
        token("""{"alg":"RS1"}""", """{"sub":"a","exp":9999999999}"""),
        token("""{"alg":"HS256"}""", """{"sub":"a"}"""),
        token("""{"alg":"HS512"}""", """{"iat":0,"exp":200000}"""),
        token(
            """{"alg":"RS256","jku":"http://x","x5u":"http://y","jwk":{},"kid":"1"}""",
            """{"exp":9999999999}"""
        ),
        token("""{"alg":"HS256"}""", """{"password":"x","api_key":"y","exp":9999999999}"""),
        token("""{"alg":"ES256"}""", """{"exp":1000}"""),
        token("""{"alg":"EdDSA"}""", """{"sub":"clean","iat":4102444800,"exp":4102448400}""")
    )

    @Test
    fun `every finding id produced by the crypto core analyzer is reported by the inspector`() {
        tokens.forEach { token ->
            val expected = analyzer.analyze(JwtAnalysisRequest(token)).findings.map { it.id }.toSet()
            assertEquals(expected, inspectorIds(token), token)
        }
    }

    @Test
    fun `the parity vectors cover every analyzer finding id family`() {
        val covered = tokens.flatMap { analyzer.analyze(JwtAnalysisRequest(it)).findings.map { f -> f.id } }.toSet()
        val required = setOf(
            "alg-none", "alg-deprecated", "alg-hmac-secret", "header-jku", "header-x5u", "header-jwk",
            "header-kid", "exp-missing", "exp-expired", "exp-long", "claim-password", "claim-api_key"
        )
        assertTrue(covered.containsAll(required), "missing ${required - covered}")
    }
}
