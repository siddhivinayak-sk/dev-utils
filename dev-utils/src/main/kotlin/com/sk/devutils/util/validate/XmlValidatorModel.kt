package com.sk.devutils.util.validate

import com.sk.devutils.util.spi.TextPosition
import javax.xml.validation.Schema

enum class XmlValidatorMode { WELL_FORMED, XSD, DTD }

enum class XmlValidatorSeverity { WARNING, ERROR, FATAL }

data class XmlValidatorIssue(
    val severity: XmlValidatorSeverity,
    val message: String,
    val position: TextPosition?,
    val inGrammar: Boolean = false
)

data class XmlValidatorNamespace(
    val prefix: String,
    val uri: String,
    val element: String,
    val position: TextPosition?
)

data class XmlValidatorAnalysis(
    val mode: XmlValidatorMode,
    val issues: List<XmlValidatorIssue>,
    val namespaces: List<XmlValidatorNamespace>,
    val notes: List<String>,
    val elementCount: Int
) {
    val fatal: XmlValidatorIssue? get() = issues.firstOrNull { it.severity == XmlValidatorSeverity.FATAL }
    val wellFormed: Boolean get() = fatal == null
    val errors: List<XmlValidatorIssue> get() = issues.filter { it.severity != XmlValidatorSeverity.WARNING }
    val warnings: List<XmlValidatorIssue> get() = issues.filter { it.severity == XmlValidatorSeverity.WARNING }
    val valid: Boolean get() = errors.isEmpty()
}

internal sealed interface XmlValidatorSchemaLoad {
    class Loaded(val schema: Schema, val warnings: List<String>) : XmlValidatorSchemaLoad
    class Invalid(val reason: String) : XmlValidatorSchemaLoad
}
