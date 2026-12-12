package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityExample
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.math.BigInteger
import java.security.SecureRandom
import java.time.Clock
import java.util.concurrent.CancellationException

class UlidTool(
    private val random: SecureRandom = SecureRandomFactory.shared(),
    private val clock: Clock = Clock.systemUTC()
) : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = Messages.text("utility.ulid.name"),
        category = UtilityCategory.GENERATION,
        summary = Messages.text("utility.ulid.summary"),
        inputKind = InputKind.NONE,
        options = listOf(UtilityOption.IntRange(COUNT, Messages.text("utility.ulid.option.count"), 1, MAX_COUNT, 1)),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        keywords = listOf("ulid", "identifier", "unique", "sortable", "crockford"),
        examples = listOf(UtilityExample("batch", "utility.ulid.example.batch.title", "", null, mapOf(COUNT to "3")))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val value = request.options[COUNT] ?: return emptyList()
        if (value.trim().toIntOrNull() in 1..MAX_COUNT) return emptyList()
        val min = "1"
        val max = MAX_COUNT.toString()
        return listOf(
            UtilityFinding(COUNT, Messages.text("option.invalid.integer", min, max),
                listOf(Messages.text("option.allowed.range", min, max)), null)
        )
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val count = request.options[COUNT]?.trim()?.toInt() ?: 1
        val ids = List(count) {
            if (request.cancellation.cancelled) throw CancellationException(ID)
            generate()
        }
        val rows = listOf(Messages.text("utility.ulid.row.count") to count.toString())
        return UtilityResult(ids.joinToString("\n").toByteArray(request.charset), SyntaxStyle.NONE,
            mapOf("count" to count.toString()), emptyList(), PreviewModel.KeyValueTable(rows))
    }

    override fun supportsStreaming(): Boolean = false

    private fun generate(): String {
        val timestamp = clock.millis()
        require(timestamp in 0..MAX_TIMESTAMP) { Messages.text("utility.ulid.error.clock") }
        val bytes = ByteArray(16)
        for (index in 0 until 6) bytes[index] = (timestamp ushr (8 * (5 - index))).toByte()
        val entropy = ByteArray(10)
        random.nextBytes(entropy)
        entropy.copyInto(bytes, 6)
        var value = BigInteger(1, bytes)
        val output = CharArray(26)
        for (index in output.indices.reversed()) {
            output[index] = ALPHABET[value.and(MASK).toInt()]
            value = value.shiftRight(5)
        }
        return String(output)
    }

    companion object {
        const val ID = "ulid"
        const val COUNT = "count"
        const val MAX_COUNT = 1000
        private const val MAX_TIMESTAMP = 0xFFFFFFFFFFFFL
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private val MASK = BigInteger.valueOf(31)
    }
}
