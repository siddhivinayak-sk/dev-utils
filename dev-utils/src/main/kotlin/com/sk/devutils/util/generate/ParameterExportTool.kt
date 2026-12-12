package com.sk.devutils.util.generate

import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.OptionCondition
import com.sk.devutils.util.spi.OutputKind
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
import java.io.StringWriter
import java.security.AlgorithmParameterGenerator
import java.security.spec.DSAGenParameterSpec
import java.security.spec.DSAParameterSpec
import java.util.concurrent.CancellationException
import java.util.concurrent.Semaphore
import org.bouncycastle.asn1.pkcs.DHParameter
import org.bouncycastle.asn1.x509.DSAParameter
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.agreement.DHStandardGroups
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter

class ParameterExportTool : Utility {
    override val descriptor = UtilityDescriptor(
        id = ID,
        displayName = text("name"),
        category = UtilityCategory.GENERATION,
        summary = text("summary"),
        inputKind = InputKind.NONE,
        options = listOf(
            UtilityOption.Choice(KIND, text("option.kind"), listOf(DH, EC, DSA), DH, rawLabels = true),
            UtilityOption.Choice(GROUP, text("option.group"), groups.keys.toList(), "ffdhe2048",
                OptionCondition.Equals(KIND, DH), rawLabels = true),
            UtilityOption.Choice(CURVE, text("option.curve"), curves.keys.toList(), "P-256",
                OptionCondition.Equals(KIND, EC), rawLabels = true),
            UtilityOption.Choice(FORMAT, text("option.format"), listOf(PEM, DER), PEM, rawLabels = true)
        ),
        syntaxStyle = SyntaxStyle.NONE,
        isSecurityTool = false,
        keywords = listOf("dhparam", "ecparam", "dsaparam", "ffdhe", "diffie-hellman", "elliptic curve", "parameters"),
        autoRunWhen = OptionCondition.Not(OptionCondition.Equals(KIND, DSA)),
        examples = listOf(UtilityExample("ffdhe", "utility.parameter-export.example.ffdhe.title", "", null, emptyMap()))
    )

    override fun validate(request: UtilityRequest): List<UtilityFinding> {
        val options = request.options
        for ((key, value, allowed) in listOf(
            Triple(KIND, options[KIND] ?: DH, listOf(DH, EC, DSA)),
            Triple(GROUP, options[GROUP] ?: "ffdhe2048", groups.keys.toList()),
            Triple(CURVE, options[CURVE] ?: "P-256", curves.keys.toList()),
            Triple(FORMAT, options[FORMAT] ?: PEM, listOf(PEM, DER))
        )) {
            if (value !in allowed) return listOf(UtilityFinding(key, Messages.text("option.invalid.choice"), allowed, null))
        }
        return emptyList()
    }

    override fun run(request: UtilityRequest): UtilityResult {
        val findings = validate(request)
        require(findings.isEmpty()) { findings.joinToString("; ") { it.reason } }
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val kind = request.options[KIND] ?: DH
        val format = request.options[FORMAT] ?: PEM
        val name = when (kind) {
            DH -> request.options[GROUP] ?: "ffdhe2048"
            EC -> request.options[CURVE] ?: "P-256"
            else -> "2048/256"
        }
        val label: String
        val encoded = when (kind) {
            DH -> {
                label = "DH PARAMETERS"
                val parameters = groups.getValue(name)
                DHParameter(parameters.p, parameters.g, 0).encoded
            }
            EC -> {
                label = "EC PARAMETERS"
                requireNotNull(ECNamedCurveTable.getOID(curves.getValue(name))).encoded
            }
            else -> {
                label = "DSA PARAMETERS"
                require(dsaGeneration.tryAcquire()) { text("error.dsaBusy") }
                try {
                    if (request.cancellation.cancelled) throw CancellationException(ID)
                    val generator = AlgorithmParameterGenerator.getInstance(DSA)
                    generator.init(DSAGenParameterSpec(2048, 256), SecureRandomFactory.shared())
                    val parameters = generator.generateParameters().getParameterSpec(DSAParameterSpec::class.java)
                    DSAParameter(parameters.p, parameters.q, parameters.g).encoded
                } finally {
                    dsaGeneration.release()
                }
            }
        }
        val output = if (format == PEM) {
            val writer = StringWriter()
            PemWriter(writer).use { it.writeObject(PemObject(label, encoded)) }
            writer.toString().toByteArray(Charsets.US_ASCII)
        } else encoded
        if (request.cancellation.cancelled) throw CancellationException(ID)
        val details = mapOf("type" to kind, "name" to name, "format" to format)
        val warning = if (kind == DSA) text("warning.dsa") else text("warning.publicParameters")
        return UtilityResult(output, SyntaxStyle.NONE, details, listOf(warning),
            PreviewModel.KeyValueTable(details.map { (key, value) -> key to value }),
            if (format == PEM) OutputKind.TEXT else OutputKind.BINARY,
            if (format == PEM) "pem" else "der",
            if (format == PEM) "application/x-pem-file" else "application/octet-stream")
    }

    override fun supportsStreaming(): Boolean = false

    companion object {
        const val ID = "parameter-export"
        const val KIND = "kind"
        const val GROUP = "group"
        const val CURVE = "curve"
        const val FORMAT = "format"
        const val DH = "DH"
        const val EC = "EC"
        const val DSA = "DSA"
        const val PEM = "PEM"
        const val DER = "DER"
        internal val groups = linkedMapOf(
            "ffdhe2048" to DHStandardGroups.rfc7919_ffdhe2048,
            "ffdhe3072" to DHStandardGroups.rfc7919_ffdhe3072,
            "ffdhe4096" to DHStandardGroups.rfc7919_ffdhe4096,
            "ffdhe6144" to DHStandardGroups.rfc7919_ffdhe6144,
            "ffdhe8192" to DHStandardGroups.rfc7919_ffdhe8192
        )
        private val curves = linkedMapOf("P-256" to "prime256v1", "P-384" to "secp384r1", "P-521" to "secp521r1")
        private val dsaGeneration = Semaphore(1)
        private fun text(key: String) = Messages.text("utility.$ID.$key")
    }
}
