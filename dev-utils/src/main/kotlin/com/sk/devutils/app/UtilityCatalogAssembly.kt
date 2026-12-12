package com.sk.devutils.app
import com.sk.cryptoutils.app.ExecutionEngine
import com.sk.cryptoutils.app.OperationRegistry
import com.sk.cryptoutils.crypto.provider.SecureRandomFactory
import com.sk.cryptoutils.persist.store.NotesRepository
import com.sk.devutils.persist.CaIssuanceLedger
import com.sk.devutils.persist.FilesystemMutationLedger
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.compare.TextCompareTool
import com.sk.devutils.util.convert.ImageCompressTool
import com.sk.devutils.util.convert.ImageConvertTool
import com.sk.devutils.util.convert.ChmodTool
import com.sk.devutils.util.convert.ColorTool
import com.sk.devutils.util.convert.FileSplitterTool
import com.sk.devutils.util.convert.MeasurementTool
import com.sk.devutils.util.convert.TimestampTool
import com.sk.devutils.util.convert.QrGeneratorTool
import com.sk.devutils.util.convert.QrReaderTool
import com.sk.devutils.util.crypto.CryptoToolSpec
import com.sk.devutils.util.crypto.CryptoUtilityCatalog
import com.sk.devutils.util.encoding.Base64Tool
import com.sk.devutils.util.encoding.BaseConvertTool
import com.sk.devutils.util.encoding.EscapeTool
import com.sk.devutils.util.encoding.GzipTool
import com.sk.devutils.util.encoding.HtmlEntityTool
import com.sk.devutils.util.encoding.UrlTool
import com.sk.devutils.util.format.JsonFormatterTool
import com.sk.devutils.util.format.JsonYamlTool
import com.sk.devutils.util.format.ResxTranslationTool
import com.sk.devutils.util.format.SqlFormatterTool
import com.sk.devutils.util.format.XmlFormatterTool
import com.sk.devutils.util.generate.LoremTool
import com.sk.devutils.util.generate.OpenGraphTool
import com.sk.devutils.util.generate.PasswordTool
import com.sk.devutils.util.generate.ParameterExportTool
import com.sk.devutils.util.generate.UuidTool
import com.sk.devutils.util.generate.UlidTool
import com.sk.devutils.util.http.HttpClientSession
import com.sk.devutils.util.http.BasicAuthTool
import com.sk.devutils.util.http.HttpClientUtility
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.inspect.ChecksumTool
import com.sk.devutils.util.inspect.DuplicateFileTool
import com.sk.devutils.util.inspect.CronTool
import com.sk.devutils.util.inspect.GlobTool
import com.sk.devutils.util.inspect.HashGeneratorTool
import com.sk.devutils.util.inspect.KeystoreTool
import com.sk.devutils.util.inspect.JvmSecurityAuditTool
import com.sk.devutils.util.inspect.JwtTool
import com.sk.devutils.util.inspect.MarkdownTool
import com.sk.devutils.util.inspect.MediaTypeTool
import com.sk.devutils.util.inspect.RegexTool
import com.sk.devutils.util.jose.JoseComboUtility
import com.sk.devutils.util.jwks.JwksConverterUtility
import com.sk.devutils.util.network.IpCalculatorTool
import com.sk.devutils.util.notes.NotesUtility
import com.sk.devutils.util.pdf.PdfARepairerTool
import com.sk.devutils.util.pdf.PdfAValidatorTool
import com.sk.devutils.util.pdf.PdfCreatorTool
import com.sk.devutils.util.pdf.PdfExtractorTool
import com.sk.devutils.util.pdf.PdfFormsTool
import com.sk.devutils.util.pdf.PdfOcrTool
import com.sk.devutils.util.pdf.PdfOrganizerTool
import com.sk.devutils.util.pdf.PdfRedactorTool
import com.sk.devutils.util.pdf.PdfSecurityTool
import com.sk.devutils.util.security.DefangTool
import com.sk.devutils.util.security.HashIdentifierTool
import com.sk.devutils.util.security.IocExtractorTool
import com.sk.devutils.util.security.JwtInspectorTool
import com.sk.devutils.util.security.MagicDecoderTool
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.text.TextSuiteUtility
import com.sk.devutils.util.validate.XmlValidatorTool
import com.sk.devutils.util.validate.YamlValidatorTool
import com.sk.devutils.util.version.SemanticVersionTool
import com.sk.devutils.util.time.ChronometerUtility
import java.security.SecureRandom
import java.time.Clock
class UtilityCatalogAssembly(
    private val operationRegistry: OperationRegistry,
    private val engine: ExecutionEngine,
    private val clock: Clock = Clock.systemUTC(),
    private val random: SecureRandom = SecureRandomFactory.shared(),
    val httpSession: HttpClientSession = HttpClientSession(),
    private val notesRepository: () -> NotesRepository? = { null }
) {
    private var caLedger: CaIssuanceLedger? = null
    private var filesystemMutationLedger: FilesystemMutationLedger? = null

    internal fun useCaLedger(ledger: CaIssuanceLedger?) {
        caLedger = ledger
    }

    internal fun useFilesystemMutationLedger(ledger: FilesystemMutationLedger?) {
        filesystemMutationLedger = ledger
    }

    fun developerUtilities(hashGenerator: HashGeneratorTool = hashGenerator()): List<Utility> =
        encoding() + formatting() + validation() + conversion() + generation() +
            inspection(hashGenerator) + comparison()
    fun securityTools(hashGenerator: HashGeneratorTool = hashGenerator()): List<Utility> = listOf(
        MagicDecoderTool(),
        HashIdentifierTool(hashGeneratorAlgorithmIds = hashGenerator.algorithmIds),
        JwtInspectorTool(clock = clock),
        IocExtractorTool(),
        DefangTool()
    )
    fun expansionUtilities(): List<Utility> = listOf(
        JoseComboUtility(clock = clock),
        JwksConverterUtility(clock = clock),
        TextSuiteUtility(),
        PdfCreatorTool(),
        PdfExtractorTool(),
        PdfOrganizerTool(),
        PdfFormsTool(),
        PdfSecurityTool(),
        PdfAValidatorTool(),
        PdfRedactorTool(),
        PdfOcrTool(),
        PdfARepairerTool(),
        IpCalculatorTool(),
        HttpClientUtility { httpSession.executor },
        NotesUtility { notesRepository()?.store() }
    )

    fun missingCryptoTools(): List<CryptoToolSpec> = CryptoUtilityCatalog.missingTools(operationRegistry)
    fun assemble(): UtilityRegistry {
        val hashGenerator = hashGenerator()
        val target = UtilityRegistry(developerUtilities(hashGenerator) + securityTools(hashGenerator) + expansionUtilities())
        CryptoUtilityCatalog.registerAll(target, operationRegistry, engine)
        return target
    }
    private fun hashGenerator(): HashGeneratorTool = HashGeneratorTool(operationRegistry, engine)
    private fun encoding(): List<Utility> = listOf(
        Base64Tool(),
        BasicAuthTool(),
        UrlTool(),
        HtmlEntityTool(),
        EscapeTool(),
        GzipTool(),
        BaseConvertTool()
    )
    private fun formatting(): List<Utility> = listOf(
        JsonFormatterTool(),
        XmlFormatterTool(),
        SqlFormatterTool(),
        JsonYamlTool(),
        ResxTranslationTool()
    )
    private fun validation(): List<Utility> = listOf(
        YamlValidatorTool(),
        XmlValidatorTool()
    )
    private fun conversion(): List<Utility> = listOf(
        ImageConvertTool(),
        ImageCompressTool(),
        FileSplitterTool(),
        ChmodTool(),
        ColorTool(),
        SemanticVersionTool(),
        MeasurementTool(),
        ChronometerUtility(),
        TimestampTool(clock = clock)
    )
    private fun generation(): List<Utility> = listOf(
        UuidTool(random = random, clock = clock),
        UlidTool(random = random, clock = clock),
        QrGeneratorTool(),
        OpenGraphTool(),
        ParameterExportTool(),
        PasswordTool(random = random),
        LoremTool(random = random)
    )
    private fun inspection(hashGenerator: HashGeneratorTool): List<Utility> = listOf(
        CronTool(clock = clock),
        RegexTool(),
        GlobTool(),
        MediaTypeTool(),
        DuplicateFileTool(),
        MarkdownTool(),
        ChecksumTool(),
        hashGenerator,
        CertificateDecoderTool(clock, { caLedger }, { filesystemMutationLedger }),
        KeystoreTool(),
        JvmSecurityAuditTool(),
        QrReaderTool(),
        JwtTool(operationRegistry, engine, clock)
    )
    private fun comparison(): List<Utility> = listOf(TextCompareTool())
}
