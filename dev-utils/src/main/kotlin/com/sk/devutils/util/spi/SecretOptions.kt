package com.sk.devutils.util.spi

object SecretOptions {
    const val MARKER_KEY: String = "\$secretsDropped"
    const val INPUT_ROLE: String = "\$input"
    const val SECONDARY_ROLE: String = "\$secondary"
    private const val SEPARATOR = ","

    fun keys(descriptor: UtilityDescriptor): Set<String> =
        descriptor.options
            .filterIsInstance<UtilityOption.TextField>()
            .filter { it.secret }
            .mapTo(LinkedHashSet()) { it.key }

    fun roles(descriptor: UtilityDescriptor): Set<String> {
        val roles = LinkedHashSet(keys(descriptor))
        if (descriptor.sensitiveInput) roles += INPUT_ROLE
        if (descriptor.sensitiveInput && descriptor.inputKind == InputKind.DUAL_TEXT) roles += SECONDARY_ROLE
        return roles
    }

    fun withoutSecrets(descriptor: UtilityDescriptor, options: Map<String, String>): Map<String, String> {
        val secret = keys(descriptor)
        val oneShot = OneShotOptions.keys(descriptor)
        return options.filterKeys { it !in secret && it !in oneShot && it != MARKER_KEY }
    }

    fun persistable(
        descriptor: UtilityDescriptor,
        options: Map<String, String>,
        inputText: String,
        pending: Collection<String> = emptyList(),
        secondaryText: String? = null
    ): Map<String, String> {
        val roles = roles(descriptor)
        val dropped = LinkedHashSet<String>()
        keys(descriptor).filterTo(dropped) { !options[it].isNullOrEmpty() }
        if (descriptor.sensitiveInput && inputText.isNotEmpty()) dropped += INPUT_ROLE
        if (SECONDARY_ROLE in roles && !secondaryText.isNullOrEmpty()) dropped += SECONDARY_ROLE
        pending.filterTo(dropped) { it in roles }
        val kept = LinkedHashMap(withoutSecrets(descriptor, options))
        if (dropped.isNotEmpty()) kept[MARKER_KEY] = dropped.joinToString(SEPARATOR)
        return kept
    }

    fun droppedRoles(options: Map<String, String>): List<String> =
        options[MARKER_KEY].orEmpty().split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
