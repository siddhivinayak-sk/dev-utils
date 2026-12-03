package com.sk.devutils.util.http

data class EnvVariable(val name: String, val value: String = "", val secret: Boolean = false) {
    override fun toString(): String = "EnvVariable(name=$name, value=${if (secret) SecretMasker.MASK else value}, secret=$secret)"
}

data class HttpEnvironment(val name: String, val variables: List<EnvVariable> = emptyList()) {
    fun values(): Map<String, String> = variables.associate { it.name to it.value }

    fun with(variable: String, value: String): HttpEnvironment {
        val existing = variables.firstOrNull { it.name == variable }
        val updated = if (existing == null) {
            variables + EnvVariable(variable, value)
        } else {
            variables.map { if (it.name == variable) it.copy(value = value) else it }
        }
        return copy(variables = updated)
    }
}

data class EnvironmentSet(
    val environments: List<HttpEnvironment> = emptyList(),
    val activeName: String? = null
) {
    val active: HttpEnvironment? get() = environments.firstOrNull { it.name == activeName }

    fun select(name: String?): EnvironmentSet {
        require(name == null || environments.any { it.name == name }) { "Unknown environment: $name" }
        return copy(activeName = name)
    }

    fun activeValues(): Map<String, String> = active?.values() ?: emptyMap()

    fun withExtracted(values: Map<String, String>): EnvironmentSet {
        val target = active ?: return this
        val updated = values.entries.fold(target) { env, (name, value) -> env.with(name, value) }
        return copy(environments = environments.map { if (it.name == target.name) updated else it })
    }
}

class UnresolvedVariablesException(val names: Set<String>) :
    RuntimeException("Unresolved variables: ${names.joinToString(", ")}")

object VariableResolver {
    val REFERENCE = Regex("""\{\{\s*([^{}\s]+)\s*}}""")

    fun references(text: String): Set<String> =
        REFERENCE.findAll(text).map { it.groupValues[1] }.toCollection(linkedSetOf())

    fun resolve(text: String, values: Map<String, String>): String =
        REFERENCE.replace(text) { match -> values[match.groupValues[1]] ?: match.value }
}

fun HttpRequestModel.variableReferences(): Set<String> {
    val found = linkedSetOf<String>()
    transformStrings { text ->
        found += VariableResolver.references(text)
        text
    }
    return found
}

fun HttpRequestModel.unresolvedNames(values: Map<String, String>): Set<String> =
    variableReferences().filterTo(linkedSetOf()) { it !in values }

fun HttpRequestModel.resolveWith(values: Map<String, String>): HttpRequestModel {
    val missing = unresolvedNames(values)
    if (missing.isNotEmpty()) throw UnresolvedVariablesException(missing)
    return transformStrings { VariableResolver.resolve(it, values) }
}
