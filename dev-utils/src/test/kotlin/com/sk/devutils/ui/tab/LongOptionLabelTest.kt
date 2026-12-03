package com.sk.devutils.ui.tab

import com.sk.devutils.util.spi.UtilityOption
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LongOptionLabelTest {

    @Test
    fun `a long option label wraps at a fixed width and keeps its full text as tooltip`() {
        val option = UtilityOption.TextField("regions", LONG_LABEL, "", false, rows = 6)
        val short = UtilityOption.TextField("name", "Name", "", false)
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            try {
                val form = OptionFormBuilder.build(OptionFormState(listOf(option, short), emptyMap()))
                val label = assertNotNull(form.labelFor("regions"))
                assertTrue(label.preferredSize.width <= MAX_LABEL_WIDTH, "preferred width ${label.preferredSize.width}")
                assertEquals(LONG_LABEL, label.toolTipText)
                assertTrue(label.text.startsWith("<html>") && label.text.contains("Regions, one per line"), label.text)
                assertTrue(form.preferredSize.width < MAX_FORM_WIDTH, "form width ${form.preferredSize.width}")
                assertEquals(null, assertNotNull(form.labelFor("name")).toolTipText)
            } catch (error: Throwable) {
                failure = error
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val LONG_LABEL =
            "Regions, one per line as page then x then y then width then height in points from the lower left corner of the page"
        const val MAX_LABEL_WIDTH = 240
        const val MAX_FORM_WIDTH = 700
    }
}
