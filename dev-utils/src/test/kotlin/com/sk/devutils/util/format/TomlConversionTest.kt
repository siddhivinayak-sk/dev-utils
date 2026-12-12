package com.sk.devutils.util.format

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import java.util.concurrent.CancellationException

class TomlConversionTest {
    private val tool = JsonYamlTool()

    private fun request(text: String, direction: String) = UtilityRequest(
        text.toByteArray(), null, mapOf("direction" to direction), Charsets.UTF_8,
        CancellationToken.NEVER, ProgressSink.IGNORED
    )

    private fun convert(text: String, direction: String): String =
        tool.run(request(text, direction)).output.toString(Charsets.UTF_8)

    @Test
    fun `nested json and yaml convert to toml and back`() {
        val json = """{"name":"a\"b","empty":{},"list":[1,"two",true,{"a.b":"x"}],"nested":{"value":3.25}}"""
        val toml = convert(json, "JSON_TO_TOML")
        val jsonBack = convert(toml, "TOML_TO_JSON")
        assertEquals(JsonYamlDocuments.readJson(json), JsonYamlDocuments.readJson(jsonBack))
        val yaml = "service: api\nports: [80, 443]\nsettings:\n  enabled: true\n"
        val yamlBack = convert(convert(yaml, "YAML_TO_TOML"), "TOML_TO_YAML")
        assertEquals(JsonYamlDocuments.readYaml(yaml), JsonYamlDocuments.readYaml(yamlBack))
    }

    @Test
    fun `toml dates are rendered as strings with warning`() {
        val result = tool.run(request("created = 1979-05-27T07:32:00Z\n", "TOML_TO_JSON"))
        assertTrue(result.output.toString(Charsets.UTF_8).contains("\"1979-05-27T07:32:00Z\""))
        assertTrue(result.warnings.any { it.contains("date", ignoreCase = true) })
    }

    @Test
    fun `rejects data that cannot safely become toml`() {
        val samples = listOf(
            """{"a":null}""",
            """[1,2]""",
            """{"a":9223372036854775808}""",
            """{"a":9007199254740993.5}""",
            """{"a":"\uD800"}""",
            """{"a":1,"a":2}"""
        )
        for (sample in samples) {
            val request = request(sample, "JSON_TO_TOML")
            assertTrue(tool.validate(request).isNotEmpty(), sample)
            assertFailsWith<IllegalArgumentException>(sample) { tool.run(request) }
        }
        assertTrue(tool.validate(request("a: 1\n---\nb: 2", "YAML_TO_TOML")).isNotEmpty())
        assertTrue(tool.validate(request("a: 9007199254740993.5", "YAML_TO_TOML")).isNotEmpty())
        assertTrue(tool.validate(request("a = 1\na = 2", "TOML_TO_JSON")).isNotEmpty())
        assertTrue(tool.validate(request("a = nan", "TOML_TO_JSON")).isNotEmpty())
        assertTrue(tool.validate(request("a = 1979-15-27", "TOML_TO_JSON")).isNotEmpty())
    }

    @Test
    fun `yaml merge keys are expanded and conversion warns about representation changes`() {
        val result = tool.run(request("base: &b {x: 1}\ncopy: {<<: *b, y: 2}\n", "YAML_TO_TOML"))
        val json = convert(result.output.toString(Charsets.UTF_8), "TOML_TO_JSON")
        assertEquals(
            JsonYamlDocuments.readJson("""{"base":{"x":1},"copy":{"x":1,"y":2}}"""),
            JsonYamlDocuments.readJson(json)
        )
        assertTrue(result.warnings.any { it.contains("YAML") })
    }

    @Test
    fun `cancellation prevents conversion`() {
        val cancelled = object : CancellationToken {
            override val cancelled = true
        }
        val request = UtilityRequest(
            "{}".toByteArray(), null, mapOf("direction" to "JSON_TO_TOML"),
            Charsets.UTF_8, cancelled, ProgressSink.IGNORED
        )
        assertFailsWith<CancellationException> { tool.run(request) }
    }

    @Test
    fun `conversion warns about negative zero`() {
        val result = tool.run(request("""{"n":-0.0}""", "JSON_TO_TOML"))
        assertTrue(result.warnings.any { it.contains("negative zero") })
    }
}
