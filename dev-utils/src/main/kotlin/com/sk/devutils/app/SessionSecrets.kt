package com.sk.devutils.app

import com.sk.devutils.persist.SecretFields
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.spi.SecretOptions

object SessionSecrets {

    fun lookup(registry: UtilityRegistry): (String) -> SecretFields = { utilityId ->
        val descriptor = registry.find(utilityId)?.descriptor
        if (descriptor == null) {
            SecretFields.NONE
        } else {
            SecretFields(SecretOptions.keys(descriptor), descriptor.sensitiveInput)
        }
    }
}
