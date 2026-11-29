package com.sk.devutils.persist

import com.sk.devutils.persist.StoreTestDatabase.newLocation
import com.sk.devutils.persist.StoreTestDatabase.withSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecipeStoreTest {

    @Test
    fun stepsAndOptionKeyOrderSurviveReopenExactly() {
        val location = newLocation()
        val decode = listOf(
            PipelineStep("url", linkedMapOf("mode" to "decode", "plus" to "space")),
            PipelineStep("base64", linkedMapOf("variant" to "url-safe", "padding" to "")),
            PipelineStep("base64", linkedMapOf("variant" to "standard")),
            PipelineStep("json", linkedMapOf("zeta" to "1", "alpha" to "2", "mid" to "3"))
        )
        val escape = listOf(
            PipelineStep("escape", linkedMapOf("quote" to "\"'\\", "unicode" to "\u00e9\u4e2d\ud83d\ude00")),
            PipelineStep("hash", linkedMapOf("algorithm" to "SHA-256", "newline" to "a\r\nb"))
        )
        withSession(location) { service ->
            val store = RecipeStore(service, sequentialIds())
            assertNotNull(store.save("Decode chain", decode))
            assertNotNull(store.save("Escape and hash", escape))
        }
        withSession(location) { service ->
            val recipes = RecipeStore(service).list()
            assertEquals(
                listOf(Recipe("r1", "Decode chain", decode), Recipe("r2", "Escape and hash", escape)),
                recipes
            )
            val reloaded = recipes.flatMap { it.steps }
            val expected = decode + escape
            assertEquals(expected.map { it.utilityId }, reloaded.map { it.utilityId })
            assertEquals(
                expected.map { it.options.entries.map { e -> e.toPair() } },
                reloaded.map { it.options.entries.map { e -> e.toPair() } }
            )
        }
    }

    @Test
    fun recipesListInSaveOrderAfterDeleteAndAppend() {
        val location = newLocation()
        withSession(location) { service ->
            val store = RecipeStore(service, sequentialIds())
            store.save("One", listOf(PipelineStep("a", emptyMap())))
            store.save("Two", listOf(PipelineStep("b", emptyMap())))
            store.save("Three", listOf(PipelineStep("c", emptyMap())))
            assertTrue(store.delete("Two"))
            store.save("Four", listOf(PipelineStep("d", emptyMap())))
        }
        withSession(location) { service ->
            val recipes = RecipeStore(service).list()
            assertEquals(listOf("One", "Three", "Four"), recipes.map { it.name })
            assertEquals(listOf("r1", "r3", "r4"), recipes.map { it.id })
            assertEquals(listOf("a", "c", "d"), recipes.map { it.steps.single().utilityId })
        }
    }

    @Test
    fun emptyRecipeRoundTripsWithNoSteps() {
        val location = newLocation()
        withSession(location) { RecipeStore(it, sequentialIds()).save("Nothing yet", emptyList()) }
        withSession(location) { service ->
            assertEquals(Recipe("r1", "Nothing yet", emptyList()), RecipeStore(service).load("Nothing yet"))
        }
    }

    @Test
    fun missingNamesLoadNullAndDeleteLeavesRecipesUntouched() {
        val location = newLocation()
        val steps = listOf(PipelineStep("gzip", mapOf("level" to "9")))
        withSession(location) { service ->
            val store = RecipeStore(service, sequentialIds())
            assertNull(store.load("Anything"))
            assertTrue(store.delete("Anything"))
            store.save("Keep", steps)
            assertNull(store.load("Kee"))
            assertTrue(store.delete("Missing"))
        }
        withSession(location) { service ->
            val store = RecipeStore(service)
            assertEquals(listOf(Recipe("r1", "Keep", steps)), store.list())
            assertEquals(steps, store.load("  Keep\t")?.steps)
            assertTrue(store.delete(" Keep "))
            assertEquals(emptyList(), store.names())
        }
    }

    @Test
    fun recipeNamesAreCaseSensitive() {
        val location = newLocation()
        withSession(location) { service ->
            val store = RecipeStore(service, sequentialIds())
            store.save("Decode", listOf(PipelineStep("base64", mapOf("mode" to "decode"))))
            store.save("decode", listOf(PipelineStep("url", mapOf("mode" to "decode"))))
        }
        withSession(location) { service ->
            val store = RecipeStore(service)
            assertEquals(listOf("Decode", "decode"), store.names())
            assertEquals("r1", store.load("Decode")?.id)
            assertEquals("url", store.load("decode")?.steps?.single()?.utilityId)
            assertNull(store.load("DECODE"))
            store.delete("DECODE")
            assertEquals(listOf("Decode", "decode"), store.names())
        }
    }

    private fun sequentialIds(): () -> String {
        var next = 0
        return { "r${++next}" }
    }
}
