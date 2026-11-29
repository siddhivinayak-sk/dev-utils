package com.sk.devutils.i18n

import java.util.Locale
import java.util.ResourceBundle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessagesTest {

    private val testLocale: Locale = Locale.of("zz")

    @Test
    fun defaultBundleTextIsFormattedWithArguments() {
        assertEquals(
            "The input is not valid: unexpected end",
            Messages.text(Locale.ROOT, "error.validation.input.message", "unexpected end")
        )
        assertEquals(
            "The input is not valid at line 3, column 14: bad token",
            Messages.text(Locale.ROOT, "error.format.position.message", "3", "14", "bad token")
        )
    }

    @Test
    fun missingKeyReturnsTheKeyItself() {
        val key = "error.does.not.exist.message"
        assertEquals(key, Messages.text(Locale.ROOT, key))
        assertEquals(key, Messages.text(testLocale, key, "ignored"))
        assertNull(Messages.textOrNull(Locale.ROOT, key))
        assertFalse(Messages.contains(Locale.ROOT, key))
    }

    @Test
    fun localeWithoutBundleFallsBackToDefaultBundle() {
        val key = "error.resource.timeout.message"
        val expected = Messages.text(Locale.ROOT, key)
        assertEquals("The operation took too long and was stopped.", expected)
        assertEquals(expected, Messages.text(Locale.of("fr", "CA"), key))
        assertEquals(expected, Messages.text(Locale.JAPAN, key))
        assertTrue(Messages.contains(Locale.GERMAN, key))
    }

    @Test
    fun localizedBundleOverridesAndInheritsDefaultKeys() {
        assertEquals("Localized number failure.", Messages.text(testLocale, "error.format.number.message"))
        assertEquals(
            Messages.text(Locale.ROOT, "error.format.number.remediation"),
            Messages.text(testLocale, "error.format.number.remediation")
        )
        val overrideKey = "utility.jwt-inspector.error.integrity.mismatch.remediation"
        assertTrue(Messages.contains(testLocale, overrideKey))
        assertFalse(Messages.contains(Locale.ROOT, overrideKey))
    }

    @Test
    fun activeLocaleSelectsTheBundle() {
        val previous = Messages.activeLocale
        try {
            Messages.activeLocale = testLocale
            assertEquals("Localized number failure.", Messages.text("error.format.number.message"))
            Messages.activeLocale = Locale.ROOT
            assertEquals(
                "The input contains a value that is not a valid number.",
                Messages.text("error.format.number.message")
            )
        } finally {
            Messages.activeLocale = previous
        }
    }

    @Test
    fun everyErrorMessageHasMatchingRemediation() {
        val control = ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)
        val bundle = ResourceBundle.getBundle(Messages.BUNDLE_BASE_NAME, Locale.ROOT, control)
        val messageKeys = bundle.keySet().filter { it.startsWith("error.") && it.endsWith(".message") }
        assertTrue(messageKeys.isNotEmpty())
        messageKeys.forEach { key ->
            val remediation = key.removeSuffix(".message") + ".remediation"
            assertTrue(Messages.contains(Locale.ROOT, remediation), "missing $remediation")
        }
    }
}
