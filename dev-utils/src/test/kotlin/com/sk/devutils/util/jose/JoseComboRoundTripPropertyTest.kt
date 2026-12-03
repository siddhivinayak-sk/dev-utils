package com.sk.devutils.util.jose

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class JoseComboRoundTripPropertyTest {
    private val utility = JoseComboUtility()

    private fun request(text: String, options: Map<String, String>) = UtilityRequest(
        input = text.toByteArray(Charsets.UTF_8),
        secondaryInput = null,
        options = options,
        charset = Charsets.UTF_8,
        cancellation = CancellationToken.NEVER,
        progress = ProgressSink.IGNORED
    )

    private data class Scenario(
        val body: ObjectNode,
        val signAlgorithm: String,
        val encryption: String,
        val cekLength: Int,
        val secret: String,
        val cek: String
    )

    private val valueArb: Arb<JsonNode> = Arb.choice(
        Arb.string(0..24, Codepoint.alphanumeric()).map { MAPPER.getNodeFactory().stringNode(it) as JsonNode },
        Arb.int(-100_000..100_000).map { MAPPER.getNodeFactory().numberNode(it) as JsonNode },
        Arb.boolean().map { MAPPER.getNodeFactory().booleanNode(it) as JsonNode }
    )

    private val bodyArb: Arb<ObjectNode> = Arb.list(
        Arb.bind(Arb.string(1..8, Codepoint.alphanumeric()), valueArb) { name, value -> "k$name" to value },
        0..6
    ).map { entries ->
        val node = MAPPER.createObjectNode()
        entries.forEach { (name, value) -> node.set(name, value) }
        node
    }

    private val scenarioArb: Arb<Scenario> = Arb.bind(
        bodyArb,
        Arb.element("HS256", "HS384", "HS512"),
        Arb.element("A128GCM" to 16, "A192GCM" to 24, "A256GCM" to 32),
        Arb.string(64..64, Codepoint.alphanumeric())
    ) { body, sign, enc, secret ->
        Scenario(body, sign, enc.first, enc.second, secret, secret.take(enc.second))
    }

    @Test
    @OptIn(ExperimentalKotest::class)
    @DisplayName("Feature: devutils-v1-1-expansion, Property 1: JOSE wrap/unwrap round trip (Validates: Requirements 2.9)")
    fun wrappingThenUnwrappingReturnsTheOriginalClaims(): Unit = runBlocking {
        checkAll(PropTestConfig(iterations = ITERATIONS), scenarioArb) { scenario ->
            val body = MAPPER.writeValueAsString(scenario.body)
            val wrapOptions = mapOf(
                JoseComboUtility.MODE to JoseComboUtility.MODE_WRAP,
                JoseComboUtility.WRAP_OUTPUT to WrapOutput.BOTH.name,
                JoseComboCodec.KEY_SIGN_ALGORITHM to scenario.signAlgorithm,
                JoseComboUtility.SIGNING_KEY to scenario.secret,
                JoseComboCodec.KEY_MANAGEMENT to "dir",
                JoseComboCodec.KEY_ENCRYPTION to scenario.encryption,
                JoseComboUtility.ENCRYPTION_KEY to scenario.cek,
                JoseComboUtility.KEY_FORMAT to SecretFormat.TEXT.name
            )
            val wrapped = utility.run(request(body, wrapOptions)).output.toString(Charsets.UTF_8)
            assertTrue(wrapped.isNotEmpty())

            val unwrapOptions = mapOf(
                JoseComboUtility.MODE to JoseComboUtility.MODE_UNWRAP,
                JoseComboUtility.DECRYPTION_KEY to scenario.cek,
                JoseComboUtility.VERIFICATION_KEY to scenario.secret,
                JoseComboUtility.KEY_FORMAT to SecretFormat.TEXT.name
            )
            val result = utility.run(request(wrapped, unwrapOptions))
            val claims = result.details["claims"]
            assertTrue(claims != null, "claims missing from unwrap result")
            assertEquals(scenario.body, MAPPER.readTree(claims))
        }
    }

    private companion object {
        const val ITERATIONS = 100
        val MAPPER: JsonMapper = JsonMapper.builder().build()
    }
}
