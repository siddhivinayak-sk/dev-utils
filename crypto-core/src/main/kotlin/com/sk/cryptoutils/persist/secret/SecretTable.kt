package com.sk.cryptoutils.persist.secret

data class SecretTable(val name: String) {

    init {
        require(IDENTIFIER.matches(name)) { "Secret table name must match ${IDENTIFIER.pattern}: $name" }
    }

    companion object {
        private val IDENTIFIER = Regex("^[a-z_][a-z0-9_]*$")

        val CONFIGURATION = SecretTable("configuration_secret")
    }
}
