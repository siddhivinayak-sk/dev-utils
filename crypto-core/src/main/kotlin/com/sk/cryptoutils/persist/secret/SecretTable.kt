package com.sk.cryptoutils.persist.secret

data class SecretTable(
    val name: String,
    val ownerColumn: String = "configuration_id",
    val roleColumn: String? = "secret_role"
) {

    init {
        require(IDENTIFIER.matches(name)) { "Secret table name must match ${IDENTIFIER.pattern}: $name" }
        require(IDENTIFIER.matches(ownerColumn)) { "Secret owner column must match ${IDENTIFIER.pattern}: $ownerColumn" }
        require(roleColumn == null || IDENTIFIER.matches(roleColumn)) {
            "Secret role column must match ${IDENTIFIER.pattern}: $roleColumn"
        }
    }

    companion object {
        private val IDENTIFIER = Regex("^[a-z_][a-z0-9_]*$")

        val CONFIGURATION = SecretTable("configuration_secret")
        val NOTE = SecretTable("note_secret", ownerColumn = "note_id", roleColumn = null)
    }
}
