package com.sk.devutils.util.network

import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputCaptions
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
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
import java.util.concurrent.CancellationException

class IpCalculatorTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.NETWORK,
        summary = text("summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(ACTION, text("option.action"), ACTIONS, CALCULATE),
            UtilityOption.Choice(FAMILY, text("option.family"), FAMILIES, IPV4, OptionCondition.Equals(ACTION, CONVERT))
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID),
        examples = listOf(
            UtilityExample("ipv4", "utility.ip-calculator.example.ipv4.title", "192.0.2.7/24", null, emptyMap()),
            UtilityExample("ipv6", "utility.ip-calculator.example.ipv6.title", "2001:db8::1/64", null, emptyMap())
        ),
        keywords = listOf("ip", "ipv4", "ipv6", "cidr", "subnet", "range", "network", "address")
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: CALCULATE
        val family = request.options[FAMILY] ?: IPV4
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), ACTIONS, null))
        if (family !in FAMILIES) return listOf(UtilityFinding(FAMILY, Messages.text("option.invalid.choice"), FAMILIES, null))
        return try {
            prepare(String(request.input, request.charset).trim(), action, family)
            emptyList()
        } catch (failure: IpInputException) {
            listOf(UtilityFinding(null, failure.message.orEmpty(), emptyList(), null))
        }
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val action = request.options[ACTION] ?: CALCULATE
        val family = request.options[FAMILY] ?: IPV4
        val prepared = prepare(String(request.input, request.charset).trim(), action, family)
        val rows = when (prepared) {
            is Prepared.Address -> addressRows(prepared.value)
            is Prepared.Subnet -> subnetRows(prepared.value)
            is Prepared.Range -> emptyList()
        }
        val output = when (prepared) {
            is Prepared.Range -> expand(prepared, request)
            else -> rows.joinToString("\n") { (label, value) -> "$label: $value" }
        }
        return UtilityResult(
            output.toByteArray(request.charset), SyntaxStyle.NONE,
            rows.associate { it.first to it.second }, emptyList(),
            if (rows.isEmpty()) null else PreviewModel.KeyValueTable(rows)
        )
    }

    override fun supportsStreaming(): Boolean = false

    private sealed interface Prepared {
        data class Address(val value: IpAddress) : Prepared
        data class Subnet(val value: IpSubnet) : Prepared
        data class Range(val first: IpAddress, val last: IpAddress) : Prepared
    }

    private class IpInputException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

    private fun prepare(input: String, action: String, family: String): Prepared {
        val prepared = try {
            when (action) {
                CALCULATE -> Prepared.Subnet(IpSubnet.parse(input))
                CONVERT -> Prepared.Address(
                    if (input.contains('.') || input.contains(':')) IpAddress.parse(input)
                    else IpAddress.numeric(input, if (family == IPV4) 32 else 128)
                )
                EXPAND -> {
                    val range = if ('-' in input) {
                        val ends = input.split('-')
                        require(ends.size == 2)
                        val first = IpAddress.parse(ends[0].trim())
                        val last = IpAddress.parse(ends[1].trim())
                        require(first.bits == last.bits && first.value <= last.value)
                        Prepared.Range(first, last)
                    } else {
                        val subnet = IpSubnet.parse(input)
                        Prepared.Range(subnet.first, subnet.last)
                    }
                    range
                }
                else -> throw IllegalArgumentException(text("error.input"))
            }
        } catch (failure: IllegalArgumentException) {
            throw IpInputException(text("error.input"), failure)
        }
        if (prepared is Prepared.Range &&
            prepared.last.value.subtract(prepared.first.value) >= BigInteger.valueOf(MAX_EXPANSION.toLong())
        ) {
            throw IpInputException(text("error.limit", MAX_EXPANSION))
        }
        return prepared
    }

    private fun addressRows(address: IpAddress): List<Pair<String, String>> = listOf(
        text("row.family") to if (address.bits == 32) IPV4 else IPV6,
        text("row.address") to address.format(),
        text("row.decimal") to address.value.toString(),
        text("row.hex") to "0x${address.value.toString(16).padStart(address.bits / 4, '0')}",
        text("row.binary") to address.value.toString(2).padStart(address.bits, '0')
    )

    private fun subnetRows(subnet: IpSubnet): List<Pair<String, String>> {
        val rows = addressRows(subnet.address).toMutableList()
        rows += text("row.network") to "${subnet.first.format()}/${subnet.prefix}"
        rows += text("row.mask") to subnet.mask.format()
        rows += text("row.last") to subnet.last.format()
        rows += text("row.count") to subnet.count.toString()
        if (subnet.address.bits == 32) {
            if (subnet.prefix < 31) rows += text("row.broadcast") to subnet.last.format()
            val first = if (subnet.prefix < 31) subnet.first.value.add(BigInteger.ONE) else subnet.first.value
            val last = if (subnet.prefix < 31) subnet.last.value.subtract(BigInteger.ONE) else subnet.last.value
            rows += text("row.usable") to "${IpAddress(32, first).format()} - ${IpAddress(32, last).format()}"
        }
        return rows
    }

    private fun expand(range: Prepared.Range, request: UtilityRequest): String {
        val count = range.last.value.subtract(range.first.value).toInt() + 1
        return (0 until count).joinToString("\n") { offset ->
            if (request.cancellation.cancelled) throw CancellationException(ID)
            IpAddress(range.first.bits, range.first.value.add(BigInteger.valueOf(offset.toLong()))).format()
        }
    }

    companion object {
        const val ID = "ip-calculator"
        const val ACTION = "action"
        const val FAMILY = "family"
        const val CALCULATE = "calculate"
        const val CONVERT = "convert"
        const val EXPAND = "expand"
        const val IPV4 = "IPv4"
        const val IPV6 = "IPv6"
        const val MAX_EXPANSION = 4096
        private val ACTIONS = listOf(CALCULATE, CONVERT, EXPAND)
        private val FAMILIES = listOf(IPV4, IPV6)
        private fun text(key: String, vararg args: Any) = Messages.text("utility.$ID.$key", *args)
    }
}
