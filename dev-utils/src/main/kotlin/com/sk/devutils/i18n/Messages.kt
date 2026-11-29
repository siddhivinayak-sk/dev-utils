package com.sk.devutils.i18n

import java.text.MessageFormat
import java.util.Locale
import java.util.MissingResourceException
import java.util.ResourceBundle

object Messages {
    const val BUNDLE_BASE_NAME = "i18n.messages"

    private val bundleControl: ResourceBundle.Control =
        ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)

    @Volatile
    var activeLocale: Locale = Locale.getDefault()

    fun text(key: String, vararg args: Any): String = text(activeLocale, key, *args)

    fun text(locale: Locale, key: String, vararg args: Any): String =
        textOrNull(locale, key, *args) ?: key

    fun textOrNull(key: String, vararg args: Any): String? = textOrNull(activeLocale, key, *args)

    fun textOrNull(locale: Locale, key: String, vararg args: Any): String? {
        val pattern = lookup(locale, key) ?: return null
        if (args.isEmpty()) return pattern
        return MessageFormat(pattern, locale).format(args)
    }

    fun contains(key: String): Boolean = contains(activeLocale, key)

    fun contains(locale: Locale, key: String): Boolean = lookup(locale, key) != null

    private fun lookup(locale: Locale, key: String): String? {
        val bundle = bundleFor(locale) ?: return null
        return if (bundle.containsKey(key)) bundle.getString(key) else null
    }

    private fun bundleFor(locale: Locale): ResourceBundle? =
        try {
            ResourceBundle.getBundle(BUNDLE_BASE_NAME, locale, Messages::class.java.classLoader, bundleControl)
        } catch (missing: MissingResourceException) {
            null
        }
}
