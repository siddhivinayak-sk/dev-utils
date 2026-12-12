package com.sk.devutils.util.convert

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.devutils.util.spi.UtilityRequest
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChmodToolTest {
    private val tool = ChmodTool()

    private fun request(options: Map<String, String>, cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(ByteArray(0), null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `octal and permission strings support special bits in both cases`() {
        val cases = listOf(
            "0000" to "---------",
            "0755" to "rwxr-xr-x",
            "4755" to "rwsr-xr-x",
            "4600" to "rwS------",
            "2770" to "rwxrws---",
            "1000" to "--------T",
            "1777" to "rwxrwxrwt",
            "7777" to "rwsrwsrwt"
        )
        for ((octal, symbolic) in cases) {
            for (input in listOf(octal, symbolic, "-$symbolic")) {
                val result = tool.run(request(mapOf("mode" to input)))
                assertEquals(octal, result.details["octal"], input)
                assertEquals(symbolic, result.details["symbolic"], input)
            }
        }
    }

    @Test
    fun `checkboxes select individual normal and special bits`() {
        val options = mutableMapOf("source" to "Checkboxes")
        for (bit in listOf("ownerRead", "ownerWrite", "ownerExecute", "groupRead", "groupWrite", "groupExecute",
            "otherRead", "otherWrite", "otherExecute", "setuid", "setgid", "sticky")) {
            options[bit] = "false"
        }
        options["ownerRead"] = "true"
        options["groupExecute"] = "true"
        options["sticky"] = "true"
        val result = tool.run(request(options))
        assertEquals("1410", result.details["octal"])
        assertEquals("r----x--T", result.details["symbolic"])
    }

    @Test
    fun `invalid modes and options are rejected and cancellation is honored`() {
        for (mode in listOf("", "8", "888", "07777", "u+x", "rwxrwxrwz", "rwxrwxrwx+", "rwsrwt---")) {
            assertTrue(tool.validate(request(mapOf("mode" to mode))).isNotEmpty(), mode)
        }
        assertTrue(tool.validate(request(mapOf("source" to "invalid"))).isNotEmpty())
        assertTrue(tool.validate(request(mapOf("source" to "Checkboxes", "ownerRead" to "yes"))).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(emptyMap(), cancelled)) }
    }
}
