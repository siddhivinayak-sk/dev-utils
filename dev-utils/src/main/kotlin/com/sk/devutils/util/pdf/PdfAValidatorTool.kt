package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.PreviewModel
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityReadiness
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import com.sk.devutils.util.spi.Verdict
import org.verapdf.core.EncryptedPdfException
import org.verapdf.core.ModelParsingException
import org.verapdf.core.ValidationException
import org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider
import org.verapdf.pdfa.Foundries
import org.verapdf.pdfa.PDFAValidator
import org.verapdf.pdfa.VeraPDFFoundry
import org.verapdf.pdfa.flavours.PDFAFlavour
import org.verapdf.pdfa.validation.validators.ValidatorConfigBuilder
import org.verapdf.processor.reports.enums.JobEndStatus
import java.io.ByteArrayInputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

data class PdfARuleFailure(
    val clause: String,
    val test: Int,
    val description: String,
    val count: Int,
    val locations: List<PdfAFailureLocation>
)

data class PdfAFailureLocation(val page: Int?, val objectType: String, val context: String)

data class PdfAReport(
    val flavour: String,
    val declaredFlavour: String?,
    val compliant: Boolean,
    val failures: List<PdfARuleFailure>,
    val totalFailedChecks: Int,
    val error: String?,
    val timedOut: Boolean
)

class PdfAValidatorTool(
    private val limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
    private val foundryLoader: () -> VeraPDFFoundry = ::loadFoundry
) : Utility {
    override val descriptor: UtilityDescriptor = UtilityDescriptor(
        id = ID,
        displayName = "PDF/A Validator",
        category = UtilityCategory.PDF,
        summary = "Validate a PDF against PDF/A-1, 2, 3 and 4 or PDF/UA-1 with veraPDF",
        inputKind = InputKind.BINARY,
        options = listOf(
            UtilityOption.Choice(FLAVOUR, "Flavour", FLAVOURS.keys.toList(), FLAVOUR_AUTO, rawLabels = true),
            UtilityOption.IntRange(MAX_PER_RULE, "Maximum failures per rule", 1, 1000, DEFAULT_MAX_PER_RULE),
            UtilityOption.Choice(FORMAT, "Report format", FORMATS, FORMAT_TEXT, rawLabels = true),
            PdfPasswordOption.option("Password")
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        sensitiveInput = false
    )

    override fun supportsStreaming(): Boolean = false

    override fun readiness(): UtilityReadiness =
        try {
            foundryLoader()
            UtilityReadiness.Ready
        } catch (e: Throwable) {
            UtilityReadiness.Unavailable(
                "veraPDF could not be loaded: ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                "Reinstall Dev Utils; the veraPDF libraries are missing or damaged"
            )
        }

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val flavour = request.options[FLAVOUR] ?: FLAVOUR_AUTO
        if (flavour !in FLAVOURS) return listOf(UtilityFinding(FLAVOUR, "Unknown flavour '$flavour'", FLAVOURS.keys.toList(), null))
        val format = request.options[FORMAT] ?: FORMAT_TEXT
        if (format !in FORMATS) return listOf(UtilityFinding(FORMAT, "Unknown report format '$format'", FORMATS, null))
        if (maxPerRule(request) == null) return listOf(UtilityFinding(MAX_PER_RULE, "Maximum failures per rule must be a positive whole number", emptyList(), null))
        if (request.input.isEmpty()) return listOf(UtilityFinding(null, "No PDF input given", emptyList(), null))
        limits.checkSize(request.input.size.toLong())?.let { return listOf(it) }
        val opened = PdfPasswordOption.open(request.input, PdfPasswordOption.passwordFrom(request), limits)
        if (opened is PdfOpenResult.Opened) {
            opened.document.close()
        } else if (opened is PdfOpenResult.Rejected && opened.finding.reason.contains("exceeds the limit")) {
            return listOf(opened.finding)
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        val foundry = foundryLoader()
        val selected = FLAVOURS.getValue(request.options[FLAVOUR] ?: FLAVOUR_AUTO)
        val password = PdfPasswordOption.passwordFrom(request)
        val cap = maxPerRule(request) ?: DEFAULT_MAX_PER_RULE
        val declared = declaredFlavour(request.input, password)
        request.progress.report(PROGRESS_OPENED)
        val report = validateWithTimeout(foundry, request, selected, password, cap, declared)
        request.progress.report(PROGRESS_DONE)
        return toResult(report, request.options[FORMAT] ?: FORMAT_TEXT, selected == PDFAFlavour.NO_FLAVOUR)
    }

    private fun maxPerRule(request: UtilityRequest): Int? {
        val raw = request.options[MAX_PER_RULE] ?: return DEFAULT_MAX_PER_RULE
        return raw.trim().toIntOrNull()?.takeIf { it > 0 }
    }

    private fun declaredFlavour(input: ByteArray, password: String): String? {
        val opened = PdfPasswordOption.open(input, password, limits) as? PdfOpenResult.Opened ?: return null
        return opened.document.use { document ->
            PdfExtraction.xmp(document)?.let { declaredFrom(it) }
        }
    }

    private fun validateWithTimeout(
        foundry: VeraPDFFoundry,
        request: UtilityRequest,
        selected: PDFAFlavour,
        password: String,
        cap: Int,
        declared: String?
    ): PdfAReport {
        val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "pdfa-validator").apply { isDaemon = true } }
        val holder = arrayOfNulls<PDFAValidator>(1)
        val future: Future<PdfAReport> = executor.submit<PdfAReport> {
            doValidate(foundry, request.input, selected, password, cap, declared, holder)
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.timeoutMillis)
        try {
            while (true) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw TimeoutException()
                try {
                    return future.get(minOf(remaining, POLL_NANOS), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) {
                    if (request.cancellation.cancelled) {
                        holder[0]?.cancelValidation(JobEndStatus.CANCELLED)
                        future.cancel(true)
                        throw IllegalStateException("PDF/A validation was cancelled")
                    }
                }
            }
        } catch (_: TimeoutException) {
            holder[0]?.cancelValidation(JobEndStatus.TIMEOUT)
            future.cancel(true)
            return PdfAReport(
                flavourName(selected), declared, false, emptyList(), 0,
                "Validation did not finish within ${limits.timeoutMillis} ms and was stopped", true
            )
        } catch (e: ExecutionException) {
            throw (e.cause ?: e)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun doValidate(
        foundry: VeraPDFFoundry,
        input: ByteArray,
        selected: PDFAFlavour,
        password: String,
        cap: Int,
        declared: String?,
        holder: Array<PDFAValidator?>
    ): PdfAReport {
        try {
            foundry.createParser(ByteArrayInputStream(input), selected, password.ifEmpty { null }).use { parser ->
                val flavour = if (selected == PDFAFlavour.NO_FLAVOUR) parser.flavour else selected
                val config = ValidatorConfigBuilder.defaultBuilder()
                    .flavour(flavour)
                    .maxNumberOfDisplayedFailedChecks(cap)
                    .password(password.ifEmpty { null })
                    .build()
                foundry.createValidator(config, flavour).use { validator ->
                    holder[0] = validator
                    val result = validator.validate(parser)
                    if (result.jobEndStatus == JobEndStatus.TIMEOUT) {
                        return PdfAReport(flavourName(flavour), declared, false, emptyList(), 0, "Validation timed out", true)
                    }
                    return buildReport(validator, result, flavour, declared, cap)
                }
            }
        } catch (e: EncryptedPdfException) {
            val message = if (password.isEmpty()) {
                "The document is encrypted and no password was supplied; an encrypted document is not PDF/A compliant"
            } else {
                "The document is encrypted and the supplied password was not accepted"
            }
            return PdfAReport(flavourName(selected), declared, false, emptyList(), 0, message, false)
        } catch (e: ModelParsingException) {
            return PdfAReport(flavourName(selected), declared, false, emptyList(), 0, "Parse error: ${e.message}", false)
        } catch (e: ValidationException) {
            return PdfAReport(flavourName(selected), declared, false, emptyList(), 0, "Validation error: ${e.message}", false)
        }
    }

    private fun buildReport(
        validator: PDFAValidator,
        result: org.verapdf.pdfa.results.ValidationResult,
        flavour: PDFAFlavour,
        declared: String?,
        cap: Int
    ): PdfAReport {
        val profile = validator.profile
        val totals = result.failedChecks
        val groups = result.testAssertions
            .filter { it.status == org.verapdf.pdfa.results.TestAssertion.Status.FAILED }
            .groupBy { it.ruleId }
        val ruleIds = (totals.keys + groups.keys).distinct()
            .sortedWith(compareBy({ it.clause }, { it.testNumber }))
        val failures = ruleIds.map { id ->
            val rule = profile.getRuleByRuleId(id)
            val assertions = groups[id].orEmpty()
            PdfARuleFailure(
                id.clause,
                id.testNumber,
                rule?.description.orEmpty(),
                totals[id] ?: assertions.size,
                assertions.take(cap).map { assertion ->
                    val context = assertion.locationContext.orEmpty()
                    PdfAFailureLocation(pageOf(context), rule?.`object`.orEmpty(), context)
                }
            )
        }
        return PdfAReport(flavourName(flavour), declared, result.isCompliant, failures, failures.sumOf { it.count }, null, false)
    }

    private fun pageOf(context: String): Int? =
        PAGE_PATTERN.find(context)?.groupValues?.get(1)?.toIntOrNull()?.plus(1)

    private fun toResult(report: PdfAReport, format: String, auto: Boolean): UtilityResult {
        val warnings = mutableListOf<String>()
        report.error?.let { warnings += it }
        val mismatch = report.declaredFlavour != null && !auto && report.flavour.first().isDigit() && report.declaredFlavour != report.flavour
        if (mismatch) {
            warnings += "The document declares PDF/A-${report.declaredFlavour} but was validated as PDF/A-${report.flavour}"
        }
        val body = when (format) {
            FORMAT_JSON -> jsonReport(report, mismatch)
            FORMAT_HTML -> htmlReport(report, mismatch)
            else -> textReport(report, mismatch)
        }
        val style = when (format) {
            FORMAT_JSON -> SyntaxStyle.JSON
            FORMAT_HTML -> SyntaxStyle.HTML
            else -> SyntaxStyle.NONE
        }
        val details = linkedMapOf(
            "verdict" to verdictWord(report),
            "flavour" to report.flavour,
            "failedRules" to report.failures.size.toString(),
            "failedChecks" to report.totalFailedChecks.toString(),
            "repairFlavour" to report.flavour
        )
        report.declaredFlavour?.let { details["declaredFlavour"] = it }
        val rows = report.failures.map { failure ->
            listOf(
                failure.clause,
                failure.test.toString(),
                failure.description,
                failure.count.toString(),
                failure.locations.mapNotNull { it.page }.distinct().joinToString(","),
                failure.locations.map { it.objectType }.filter { it.isNotEmpty() }.distinct().joinToString(",")
            )
        }
        val preview = PreviewModel.Table(listOf("Clause", "Test", "Description", "Count", "Pages", "Object"), rows)
        val verdict = if (report.compliant) Verdict.VALID else Verdict.invalid(report.error ?: "Not compliant with PDF/A-${report.flavour}")
        return UtilityResult(
            body.toByteArray(Charsets.UTF_8), style, details, warnings, preview,
            fileExtension = when (format) {
                FORMAT_JSON -> "json"
                FORMAT_HTML -> "html"
                else -> "txt"
            },
            verdict = verdict
        )
    }

    private fun verdictWord(report: PdfAReport): String =
        when {
            report.timedOut -> "timeout"
            report.compliant -> "compliant"
            else -> "non-compliant"
        }

    private fun summaryLine(report: PdfAReport): String =
        "Summary: ${verdictWord(report)} with PDF/A-${report.flavour}; ${report.failures.size} failed rules, ${report.totalFailedChecks} failed checks"

    private fun textReport(report: PdfAReport, mismatch: Boolean): String = buildString {
        appendLine("Verdict: ${verdictWord(report)}")
        appendLine("Flavour: ${report.flavour}")
        report.declaredFlavour?.let { appendLine("Declared flavour: $it") }
        if (mismatch) appendLine("Finding: declared flavour ${report.declaredFlavour} differs from selected flavour ${report.flavour}")
        report.error?.let { appendLine("Error: $it") }
        for (failure in report.failures) {
            appendLine()
            appendLine("Clause ${failure.clause}, test ${failure.test}: ${failure.description} (${failure.count} occurrences)")
            for (location in failure.locations) {
                appendLine("  page ${location.page ?: "-"}, object ${location.objectType.ifEmpty { "-" }}, ${location.context}")
            }
        }
        appendLine()
        append(summaryLine(report))
    }

    private fun jsonReport(report: PdfAReport, mismatch: Boolean): String {
        val failures = report.failures.joinToString(",", "[", "]") { failure ->
            val locations = failure.locations.joinToString(",", "[", "]") {
                "{\"page\":${it.page ?: "null"},\"object\":${PdfJson.string(it.objectType)},\"context\":${PdfJson.string(it.context)}}"
            }
            "{\"clause\":${PdfJson.string(failure.clause)},\"test\":${failure.test}," +
                "\"description\":${PdfJson.string(failure.description)},\"count\":${failure.count},\"locations\":$locations}"
        }
        return buildString {
            append("{\"verdict\":").append(PdfJson.string(verdictWord(report)))
            append(",\"flavour\":").append(PdfJson.string(report.flavour))
            append(",\"declaredFlavour\":").append(report.declaredFlavour?.let { PdfJson.string(it) } ?: "null")
            append(",\"flavourMismatch\":").append(mismatch)
            append(",\"error\":").append(report.error?.let { PdfJson.string(it) } ?: "null")
            append(",\"failedRules\":").append(report.failures.size)
            append(",\"failedChecks\":").append(report.totalFailedChecks)
            append(",\"failures\":").append(failures)
            append('}')
        }
    }

    private fun htmlReport(report: PdfAReport, mismatch: Boolean): String = buildString {
        append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>PDF/A validation report</title></head><body>")
        append("<h1>PDF/A validation report</h1>")
        append("<p>Verdict: <b>").append(escape(verdictWord(report))).append("</b></p>")
        append("<p>Flavour: ").append(escape(report.flavour)).append("</p>")
        report.declaredFlavour?.let { append("<p>Declared flavour: ").append(escape(it)).append("</p>") }
        if (mismatch) append("<p>Finding: declared flavour differs from selected flavour</p>")
        report.error?.let { append("<p>Error: ").append(escape(it)).append("</p>") }
        append("<table border=\"1\"><tr><th>Clause</th><th>Test</th><th>Description</th><th>Count</th><th>Locations</th></tr>")
        for (failure in report.failures) {
            append("<tr><td>").append(escape(failure.clause)).append("</td><td>").append(failure.test)
            append("</td><td>").append(escape(failure.description)).append("</td><td>").append(failure.count)
            append("</td><td>")
            append(failure.locations.joinToString("<br>") {
                escape("page ${it.page ?: "-"}, object ${it.objectType.ifEmpty { "-" }}, ${it.context}")
            })
            append("</td></tr>")
        }
        append("</table><p>").append(escape(summaryLine(report))).append("</p></body></html>")
    }

    private fun escape(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    companion object {
        const val ID = "pdf.pdfa-validator"
        const val FLAVOUR = "flavour"
        const val MAX_PER_RULE = "maxPerRule"
        const val FORMAT = "format"
        const val FLAVOUR_AUTO = "Detect from document"
        const val FORMAT_TEXT = "text"
        const val FORMAT_JSON = "json"
        const val FORMAT_HTML = "html"
        const val DEFAULT_MAX_PER_RULE = 10
        const val PROGRESS_OPENED = 10
        const val PROGRESS_DONE = 100
        private const val POLL_NANOS = 100_000_000L
        val FORMATS = listOf(FORMAT_TEXT, FORMAT_JSON, FORMAT_HTML)
        val FLAVOURS: Map<String, PDFAFlavour> = linkedMapOf(
            FLAVOUR_AUTO to PDFAFlavour.NO_FLAVOUR,
            "PDF/A-1a" to PDFAFlavour.PDFA_1_A,
            "PDF/A-1b" to PDFAFlavour.PDFA_1_B,
            "PDF/A-2a" to PDFAFlavour.PDFA_2_A,
            "PDF/A-2b" to PDFAFlavour.PDFA_2_B,
            "PDF/A-2u" to PDFAFlavour.PDFA_2_U,
            "PDF/A-3a" to PDFAFlavour.PDFA_3_A,
            "PDF/A-3b" to PDFAFlavour.PDFA_3_B,
            "PDF/A-3u" to PDFAFlavour.PDFA_3_U,
            "PDF/A-4" to PDFAFlavour.PDFA_4,
            "PDF/A-4e" to PDFAFlavour.PDFA_4_E,
            "PDF/A-4f" to PDFAFlavour.PDFA_4_F,
            "PDF/UA-1" to PDFAFlavour.PDFUA_1
        )
        private val PAGE_PATTERN = Regex("""pages\[(\d+)]""")
        private val PART_PATTERN = Regex("""pdfaid:part\s*(?:=\s*["'](\d)["']|>\s*(\d)\s*<)""")
        private val CONFORMANCE_PATTERN = Regex("""pdfaid:conformance\s*(?:=\s*["']([A-Za-z])["']|>\s*([A-Za-z])\s*<)""")

        fun flavourName(flavour: PDFAFlavour): String = flavour.id

        fun declaredFrom(xmp: String): String? {
            val part = PART_PATTERN.find(xmp)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: return null
            val conformance = CONFORMANCE_PATTERN.find(xmp)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.lowercase()
            return when (part) {
                "4" -> if (conformance == "e" || conformance == "f") "4$conformance" else "4"
                else -> part + conformance.orEmpty()
            }
        }

        fun loadFoundry(): VeraPDFFoundry {
            VeraGreenfieldFoundryProvider.initialise()
            return Foundries.defaultInstance()
        }
    }
}
