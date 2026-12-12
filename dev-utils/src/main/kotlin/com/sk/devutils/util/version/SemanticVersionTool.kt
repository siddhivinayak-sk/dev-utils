package com.sk.devutils.util.version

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
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

class SemanticVersionTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.CONVERSION,
        summary = text("summary"),
        inputKind = InputKind.TEXT,
        options = listOf(
            UtilityOption.Choice(ACTION, text("option.action"), ACTIONS, INSPECT, rawLabels = true),
            UtilityOption.TextField(OTHER, text("option.other"), "", false,
                visibleWhen = OptionCondition.Equals(ACTION, COMPARE)),
            UtilityOption.Choice(COMPONENT, text("option.component"), COMPONENTS, PATCH,
                OptionCondition.Equals(ACTION, INCREMENT), rawLabels = true)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        inputCaptions = InputCaptions.forUtility(ID),
        keywords = listOf("semver", "semantic", "version", "compare", "prerelease", "increment"),
        examples = listOf(
            UtilityExample("inspect", "utility.semver.example.inspect.title", "1.2.3-rc.1+build.5", null, emptyMap()),
            UtilityExample("compare", "utility.semver.example.compare.title", "1.2.3-rc.1", null,
                mapOf(ACTION to COMPARE, OTHER to "1.2.3"))
        )
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val action = request.options[ACTION] ?: INSPECT
        if (action !in ACTIONS) return listOf(UtilityFinding(ACTION, Messages.text("option.invalid.choice"), ACTIONS, null))
        val component = request.options[COMPONENT] ?: PATCH
        if (component !in COMPONENTS) {
            return listOf(UtilityFinding(COMPONENT, Messages.text("option.invalid.choice"), COMPONENTS, null))
        }
        val source = inputText(request) ?: return listOf(UtilityFinding(null, text("error.version"), emptyList(), null))
        if (parse(source) == null) return listOf(UtilityFinding(null, text("error.version"), emptyList(), null))
        if (action == COMPARE && parse(request.options[OTHER].orEmpty().trim()) == null) {
            return listOf(UtilityFinding(OTHER, text("error.version"), emptyList(), null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val input = requireNotNull(inputText(request))
        val version = requireNotNull(parse(input))
        val action = request.options[ACTION] ?: INSPECT
        val details = linkedMapOf("action" to action)
        val rows: List<Pair<String, String>>
        val output: String
        when (action) {
            INSPECT -> {
                rows = listOf(
                    text("row.major") to version.major.toString(),
                    text("row.minor") to version.minor.toString(),
                    text("row.patch") to version.patch.toString(),
                    text("row.prerelease") to version.prerelease.joinToString("."),
                    text("row.build") to input.substringAfter('+', "")
                )
                output = rows.joinToString("\n") { (label, value) -> "$label: $value" }
                details.putAll(mapOf("major" to version.major.toString(), "minor" to version.minor.toString(),
                    "patch" to version.patch.toString(), "prerelease" to version.prerelease.joinToString("."),
                    "build" to input.substringAfter('+', "")))
            }
            COMPARE -> {
                val otherText = request.options.getValue(OTHER).trim()
                val other = requireNotNull(parse(otherText))
                val order = version.compareTo(other).compareTo(0)
                val symbol = when (order) { -1 -> "<"; 1 -> ">"; else -> "=" }
                output = "$input $symbol $otherText"
                details["comparison"] = order.toString()
                rows = listOf(text("row.comparison") to output)
            }
            else -> {
                val component = request.options[COMPONENT] ?: PATCH
                val major = if (action == INCREMENT && component == MAJOR) version.major + BigInteger.ONE else version.major
                val minor = when {
                    action != INCREMENT -> version.minor
                    component == MAJOR -> BigInteger.ZERO
                    component == MINOR -> version.minor + BigInteger.ONE
                    else -> version.minor
                }
                val patch = when {
                    action != INCREMENT -> version.patch
                    component == PATCH -> version.patch + BigInteger.ONE
                    else -> BigInteger.ZERO
                }
                output = "$major.$minor.$patch"
                details["version"] = output
                rows = listOf(text("row.result") to output)
            }
        }
        return UtilityResult(output.toByteArray(request.charset), SyntaxStyle.NONE, details, emptyList(),
            PreviewModel.KeyValueTable(rows))
    }

    override fun supportsStreaming(): Boolean = false

    private fun inputText(request: UtilityRequest): String? {
        if (request.input.size > 1024) return null
        return try {
            request.charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(request.input)).toString().trim()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun parse(value: String): SemanticVersion? = try {
        SemanticVersion.parse(value)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        const val ID = "semver"
        const val ACTION = "action"
        const val OTHER = "other"
        const val COMPONENT = "component"
        const val INSPECT = "Inspect"
        const val COMPARE = "Compare"
        const val INCREMENT = "Increment"
        const val RELEASE = "Release"
        const val MAJOR = "Major"
        const val MINOR = "Minor"
        const val PATCH = "Patch"
        private val ACTIONS = listOf(INSPECT, COMPARE, INCREMENT, RELEASE)
        private val COMPONENTS = listOf(MAJOR, MINOR, PATCH)
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
