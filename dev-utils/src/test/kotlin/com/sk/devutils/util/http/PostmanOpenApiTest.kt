package com.sk.devutils.util.http

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PostmanOpenApiTest {
    private val sample = HttpCollection(
        "Sample",
        listOf(
            CollectionItem.Folder(
                "Users",
                listOf(
                    CollectionItem.Request(
                        HttpRequestModel(
                            name = "Create",
                            method = "POST",
                            url = "https://api.example.com/users",
                            query = listOf(HttpField("page", "1"), HttpField("debug", "x", enabled = false)),
                            headers = listOf(HttpField("X-Trace", "abc")),
                            auth = HttpAuth.Bearer("zz-9-secret"),
                            body = HttpBody.Raw("{\"a\":1}", "application/json")
                        )
                    )
                )
            ),
            CollectionItem.Request(
                HttpRequestModel(
                    name = "Form",
                    method = "PUT",
                    url = "https://api.example.com/form",
                    auth = HttpAuth.Basic("u", "p"),
                    body = HttpBody.Form(listOf(HttpField("k", "v")))
                )
            )
        )
    )

    @Test
    fun collectionRoundTripKeepsRequestShape() {
        val exported = PostmanExporter.exportCollection(sample, includeSecrets = true).text
        val imported = PostmanImporter().importCollection(exported).collection
        val before = sample.requests()
        val after = imported.requests()
        assertEquals(before.size, after.size)
        before.zip(after).forEach { (a, b) ->
            assertEquals(a.method, b.method)
            assertEquals(a.url, b.url)
            assertEquals(a.query, b.query)
            assertEquals(a.headers, b.headers)
            assertEquals(a.body, b.body)
            assertEquals(a.auth, b.auth)
        }
    }

    @Test
    fun exportMasksSecretsByDefault() {
        val exported = PostmanExporter.exportCollection(sample).text
        assertFalse(exported.contains("zz-9-secret"))
        assertTrue(exported.contains(SecretMasker.MASK))
    }

    @Test
    fun inheritsFolderAuthAndReportsScripts() {
        val json = """
            {"info":{"name":"C","schema":"https://schema.getpostman.com/json/collection/v2.1.0/collection.json"},
             "auth":{"type":"bearer","bearer":[{"key":"token","value":"root"}]},
             "variable":[{"key":"host","value":"h","type":"secret"}],
             "item":[{"name":"F","auth":{"type":"basic","basic":[{"key":"username","value":"u"},{"key":"password","value":"p"}]},
               "item":[{"name":"R","event":[{"listen":"test","script":{"exec":["x"]}}],"request":"https://x.test/a"}]},
              {"name":"S","request":{"method":"get","url":{"raw":"https://x.test/b?q=1","query":[{"key":"q","value":"1"}]},
               "auth":{"type":"hawk"}}}]}
        """.trimIndent()
        val result = PostmanImporter().importCollection(json)
        val requests = result.collection.requests()
        assertEquals(HttpAuth.Basic("u", "p"), requests[0].auth)
        assertEquals("https://x.test/b", requests[1].url)
        assertEquals(HttpAuth.None, requests[1].auth)
        assertTrue(result.variables.variables.single().secret)
        assertTrue(result.report.ignored.any { it.first.contains("test script") })
        assertTrue(result.report.ignored.any { it.second.contains("hawk") })
        assertTrue(result.report.notes.any { it.contains("pre-request") })
    }

    @Test
    fun environmentSecretsImportAsSecretAndExportMasked() {
        val json = """{"name":"E","values":[{"key":"a","value":"1","type":"default","enabled":true},
            {"key":"pw","value":"s3","type":"secret","enabled":true}]}"""
        val env = PostmanImporter().importEnvironment(json).environment
        assertTrue(env.variables.first { it.name == "pw" }.secret)
        val exported = PostmanExporter.exportEnvironment(env).text
        assertFalse(exported.contains("s3"))
        assertEquals(env.variables.size, PostmanImporter().importEnvironment(exported).environment.variables.size)
    }

    @Test
    fun rejectsV1InvalidJsonAndOversizedFiles() {
        val v1 = assertThrows(ImportException::class.java) {
            PostmanImporter().importCollection("""{"id":"1","name":"x","order":[],"requests":[]}""")
        }
        assertTrue(v1.message!!.contains("v1"))
        val bad = assertThrows(ImportException::class.java) { PostmanImporter().importCollection("{\"info\": }") }
        assertEquals(1, bad.line)
        val big = assertThrows(ImportException::class.java) { PostmanImporter(maxBytes = 10).importCollection("{\"info\":{}}  ") }
        assertTrue(big.message!!.contains("10"))
    }

    @Test
    fun openApiBuildsFoldersParametersBodiesAndSecurity() {
        val yaml = """
            openapi: 3.0.3
            info: {title: Pets, version: "1"}
            servers: [{url: "https://api.test/v1/"}]
            security: [{key: []}]
            components:
              securitySchemes:
                key: {type: apiKey, in: header, name: X-Key}
              schemas:
                Pet:
                  type: object
                  properties:
                    name: {type: string, example: Rex}
              parameters:
                Limit: {name: limit, in: query, schema: {type: integer, default: 10}}
            paths:
              /pets/{id}:
                post:
                  tags: [pets]
                  summary: Update
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: string}, example: p1}
                    - ${'$'}ref: '#/components/parameters/Limit'
                    - ${'$'}ref: 'other.yaml#/Missing'
                  requestBody:
                    content:
                      application/json:
                        schema: {${'$'}ref: '#/components/schemas/Pet'}
        """.trimIndent()
        val result = OpenApiImporter().import(yaml)
        val folder = result.collection.items.single() as CollectionItem.Folder
        assertEquals("pets", folder.name)
        val model = (folder.items.single() as CollectionItem.Request).model
        assertEquals("https://api.test/v1/pets/p1", model.url)
        assertEquals(listOf(HttpField("limit", "10")), model.query)
        assertEquals(HttpAuth.ApiKey("X-Key", "", false), model.auth)
        assertEquals(HttpBody.Raw("{\"name\":\"Rex\"}", "application/json"), (model.body as HttpBody.Raw).let { it.copy(text = it.text.replace(Regex("\\s"), "")) })
        assertTrue(result.report.ignored.any { it.first.contains("other.yaml") })
        assertTrue(result.report.imported.any { it.contains("security scheme key") })
    }

    @Test
    fun openApiRejectsSwaggerAndExcessiveAliases() {
        assertThrows(ImportException::class.java) { OpenApiImporter().import("{\"swagger\":\"2.0\"}") }
        val names = "abcdefghi"
        val aliases = buildString {
            appendLine("openapi: 3.0.0")
            appendLine("a: &a [\"x\",\"x\",\"x\",\"x\",\"x\",\"x\",\"x\",\"x\",\"x\"]")
            for (index in 1 until names.length) {
                val refs = List(9) { "*${names[index - 1]}" }.joinToString(",")
                appendLine("${names[index]}: &${names[index]} [$refs]")
            }
        }
        assertThrows(ImportException::class.java) { OpenApiImporter().import(aliases) }
    }
}
