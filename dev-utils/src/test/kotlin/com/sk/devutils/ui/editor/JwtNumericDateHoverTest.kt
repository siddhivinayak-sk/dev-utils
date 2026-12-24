package com.sk.devutils.ui.editor

import java.awt.event.MouseEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwtNumericDateHoverTest {
    private fun tooltip(claim: String, utc: String): String {
        val local = DateTimeFormatter.ISO_ZONED_DATE_TIME.format(Instant.parse(utc).atZone(ZoneId.systemDefault()))
        return "JWT $claim (UTC): $utc | Local: $local"
    }

    @Test
    fun `identifies only top-level numeric claims and invalidates on edits`() {
        SwingUtilities.invokeAndWait {
            val area = PlaceholderTextArea(5, 50)
            val hover = JwtNumericDateHover(area)
            try {
                area.text = """{"sub":"alice","exp":-0.1,"iat":1.5,"nbf":0,"other":3,"nested":{"exp":7}}"""
                assertEquals(tooltip("exp", "1969-12-31T23:59:59.900Z"), hover.tooltipAt(area.text.indexOf("-0.1")))
                assertEquals(tooltip("iat", "1970-01-01T00:00:01.500Z"), hover.tooltipAt(area.text.indexOf("1.5") + 2))
                assertEquals(tooltip("nbf", "1970-01-01T00:00:00Z"), hover.tooltipAt(area.text.indexOf(":0") + 1))
                assertNull(hover.tooltipAt(area.text.indexOf("other")))
                assertNull(hover.tooltipAt(area.text.lastIndexOf('7')))
                area.text = """{"exp":2}"""
                assertEquals(tooltip("exp", "1970-01-01T00:00:02Z"), hover.tooltipAt(area.text.indexOf('2')))
                area.text = "{\"emoji\":\"\uD83D\uDE00\",\"nbf\":1e+1}"
                assertEquals(tooltip("nbf", "1970-01-01T00:00:10Z"), hover.tooltipAt(area.text.indexOf("1e+1") + 2))
            } finally {
                hover.close()
            }
        }
    }

    @Test
    fun `does not interpret malformed ambiguous oversized or nonnumeric claims`() {
        SwingUtilities.invokeAndWait {
            val area = PlaceholderTextArea(5, 50)
            val hover = JwtNumericDateHover(area)
            try {
                for (text in listOf(
                    """{"exp":"123"}""", """{"exp":123""", """{"exp":1,"exp":2}""",
                    """{"exp":1} {"exp":2}""", """[{"exp":1}]""", """{"exp":1e2147483647}""",
                    """{"exp":${"1".repeat(129)}}""", """{"exp":1,"padding":"${"x".repeat(65_536)}"}"""
                )) {
                    area.text = text
                    assertNull(hover.tooltipAt(text.indexOf('1').coerceAtLeast(0)), text.take(100))
                }

            } finally {
                hover.close()
            }
        }
    }

    @Test
    fun `reports when local date is out of range`() {
        SwingUtilities.invokeAndWait {
            val area = PlaceholderTextArea(5, 50)
            val hover = JwtNumericDateHover(area)
            try {
                area.text = """{"exp":31556889864403199}"""
                assertEquals(
                    "JWT exp (UTC): +1000000000-12-31T23:59:59Z | Local: Outside local time zone range",
                    hover.tooltipAt(area.text.indexOf("315"))
                )
            } finally {
                hover.close()
            }
        }
    }

    @Test
    fun `dispatches real mouse hover only inside a numeric character`() {
        SwingUtilities.invokeAndWait {
            val area = PlaceholderTextArea(5, 50)
            val hover = JwtNumericDateHover(area)
            try {
                area.setSize(600, 150)
                area.text = """{"exp":123}"""
                val offset = area.text.indexOf('2')
                val start = area.modelToView2D(offset)
                val end = area.modelToView2D(offset + 1)
                val event = MouseEvent(area, MouseEvent.MOUSE_MOVED, 0, 0,
                    ((start.x + end.x) / 2).toInt(), (start.y + start.height / 2).toInt(), 0, false)
                assertEquals(tooltip("exp", "1970-01-01T00:02:03Z"), area.getToolTipText(event))
                val unrelated = area.modelToView2D(0)
                val otherEvent = MouseEvent(area, MouseEvent.MOUSE_MOVED, 0, 0,
                    unrelated.x.toInt(), (unrelated.y + unrelated.height / 2).toInt(), 0, false)
                assertNull(area.getToolTipText(otherEvent))
                val afterLine = MouseEvent(area, MouseEvent.MOUSE_MOVED, 0, 0,
                    500, (start.y + start.height / 2).toInt(), 0, false)
                assertNull(area.getToolTipText(afterLine))
                assertTrue(area.text == """{"exp":123}""")
            } finally {
                hover.close()
            }
        }
    }
}
