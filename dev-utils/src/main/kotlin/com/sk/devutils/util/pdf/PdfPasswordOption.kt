package com.sk.devutils.util.pdf

import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException

sealed interface PdfOpenResult {
    data class Opened(val document: PDDocument) : PdfOpenResult
    data class Rejected(val finding: UtilityFinding) : PdfOpenResult
}

object PdfPasswordOption {
    const val KEY: String = "password"

    fun option(label: String, key: String = KEY): UtilityOption.TextField =
        UtilityOption.TextField(key, label, "", required = false, secret = true)

    fun passwordFrom(request: UtilityRequest, key: String = KEY): String =
        request.options[key].orEmpty()

    fun open(
        bytes: ByteArray,
        password: String,
        limits: PdfDocumentLimits = PdfDocumentLimits.DEFAULT,
        key: String = KEY
    ): PdfOpenResult {
        limits.checkSize(bytes.size.toLong())?.let { return PdfOpenResult.Rejected(it) }
        val document = try {
            Loader.loadPDF(bytes, password)
        } catch (e: InvalidPasswordException) {
            val reason = if (password.isEmpty()) "PDF is password protected; enter the password" else "Wrong PDF password"
            return PdfOpenResult.Rejected(UtilityFinding(key, reason, emptyList(), null))
        } catch (e: IOException) {
            return PdfOpenResult.Rejected(UtilityFinding(null, "Not a readable PDF: ${e.message}", emptyList(), null))
        }
        limits.checkPages(document.numberOfPages)?.let {
            IOUtils.closeQuietly(document)
            return PdfOpenResult.Rejected(it)
        }
        return PdfOpenResult.Opened(document)
    }
}
