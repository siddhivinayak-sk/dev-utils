package com.sk.devutils.util.crypto
import com.sk.cryptoutils.crypto.spi.OperationCategory
import com.sk.cryptoutils.crypto.spi.OperationDirection
import com.sk.devutils.i18n.Messages
import java.util.Locale
object CryptoDirectionLabels {
    const val KEY_PREFIX = "crypto.direction"
    private const val DEFAULT_GROUP = "default"
    private val GROUPS: Map<OperationCategory, String> = mapOf(
        OperationCategory.SYMMETRIC_CIPHER to "cipher",
        OperationCategory.ASYMMETRIC_CIPHER to "cipher",
        OperationCategory.JWE to "cipher",
        OperationCategory.SIGNATURE to "signature",
        OperationCategory.JWS to "signature",
        OperationCategory.MAC to "mac",
        OperationCategory.PASSWORD_HASH to "passwordHash",
        OperationCategory.KEY_ENCAPSULATION to "keyEncapsulation",
        OperationCategory.ENCODING to "encoding",
        OperationCategory.JWT to "jwt"
    )
    fun keyPrefix(category: OperationCategory): String = "$KEY_PREFIX.${GROUPS[category] ?: DEFAULT_GROUP}"
    fun forCategory(category: OperationCategory, locale: Locale = Messages.activeLocale): Map<OperationDirection, String> =
        OperationDirection.entries.associateWith { Messages.text(locale, "${keyPrefix(category)}.${it.name}") }
}
