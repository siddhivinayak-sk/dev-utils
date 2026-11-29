package com.sk.devutils.persist

import java.util.UUID

class RecipeStore(
    private val sessionService: SessionService,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {

    fun list(): List<Recipe> = sessionService.load().state.recipes

    fun names(): List<String> = list().map { it.name }

    fun load(name: String): Recipe? {
        val key = name.trim()
        return list().firstOrNull { it.name == key }
    }

    fun save(name: String, steps: List<PipelineStep>): Recipe? {
        val key = name.trim()
        require(key.isNotEmpty()) { "A recipe name must not be blank" }
        var saved: Recipe? = null
        val persisted = sessionService.update { state ->
            val existing = state.recipes.firstOrNull { it.name == key }
            val recipe = Recipe(existing?.id ?: idGenerator(), key, steps.toList())
            saved = recipe
            val recipes = if (existing == null) {
                state.recipes + recipe
            } else {
                state.recipes.map { if (it.name == key) recipe else it }
            }
            state.copy(recipes = recipes)
        }
        return if (persisted) saved else null
    }

    fun importAll(recipes: List<BundleRecipe>): RecipeImport? {
        var result = RecipeImport(0, 0, 0)
        if (recipes.isEmpty()) return result
        val persisted = sessionService.update { state ->
            val merged = ArrayList(state.recipes)
            var added = 0
            var renamed = 0
            var skipped = 0
            for (recipe in recipes) {
                val name = recipe.name.trim()
                val existing = merged.firstOrNull { it.name == name }
                when {
                    existing == null -> {
                        merged += Recipe(idGenerator(), name, recipe.steps.toList())
                        added++
                    }
                    existing.steps == recipe.steps -> skipped++
                    else -> {
                        merged += Recipe(idGenerator(), uniqueName(name, merged.mapTo(HashSet()) { it.name }), recipe.steps.toList())
                        renamed++
                    }
                }
            }
            result = RecipeImport(added, renamed, skipped)
            state.copy(recipes = merged)
        }
        return if (persisted) result else null
    }

    fun delete(name: String): Boolean {
        val key = name.trim()
        return sessionService.update { state ->
            state.copy(recipes = state.recipes.filter { it.name != key })
        }
    }

    private fun uniqueName(base: String, taken: Set<String>): String {
        var counter = 2
        while ("$base ($counter)" in taken) counter++
        return "$base ($counter)"
    }
}

data class RecipeImport(val added: Int, val renamed: Int, val skipped: Int)
