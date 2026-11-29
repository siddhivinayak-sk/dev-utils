package com.sk.devutils.util.spi

enum class OutputKind { TEXT, BINARY }

data class UtilityResult(
    val output: ByteArray,
    val outputSyntax: SyntaxStyle,
    val details: Map<String, String>,
    val warnings: List<String>,
    val preview: PreviewModel?,
    val outputKind: OutputKind = OutputKind.TEXT,
    val fileExtension: String? = null,
    val mediaType: String? = null,
    val verdict: Verdict? = null
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UtilityResult) return false
        return output.contentEquals(other.output) &&
            outputSyntax == other.outputSyntax &&
            details == other.details &&
            warnings == other.warnings &&
            preview == other.preview &&
            outputKind == other.outputKind &&
            fileExtension == other.fileExtension &&
            mediaType == other.mediaType &&
            verdict == other.verdict
    }

    override fun hashCode(): Int {
        var result = output.contentHashCode()
        result = 31 * result + outputSyntax.hashCode()
        result = 31 * result + details.hashCode()
        result = 31 * result + warnings.hashCode()
        result = 31 * result + (preview?.hashCode() ?: 0)
        result = 31 * result + outputKind.hashCode()
        result = 31 * result + (fileExtension?.hashCode() ?: 0)
        result = 31 * result + (mediaType?.hashCode() ?: 0)
        result = 31 * result + (verdict?.hashCode() ?: 0)
        return result
    }
}
