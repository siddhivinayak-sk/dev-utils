package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import java.nio.file.Path
import java.time.Instant

class HttpSendResult(val outcome: HttpOutcome, val exchanges: List<HttpExchange>, val extracted: Map<String, String>)

class HttpClientSession(
    val executor: HttpRequestExecutor = HttpRequestExecutor(),
    val traffic: TrafficInspectorModel = TrafficInspectorModel()
) {
    var environments: EnvironmentSet = EnvironmentSet()
    val collections: MutableList<HttpCollection> = mutableListOf()
    var reveal: Boolean = false
        set(value) {
            field = value
            traffic.reveal = value
        }

    val history: HttpHistory get() = executor.history

    fun unresolved(model: HttpRequestModel): Set<String> = model.unresolvedNames(environments.activeValues())

    fun send(
        model: HttpRequestModel,
        hook: HttpSafetyHook,
        cancel: CancellationToken = CancellationToken.NEVER,
        listener: TransferListener = TransferListener.NONE
    ): HttpSendResult {
        val variables = environments.activeValues()
        val started = Instant.now()
        val outcome = executor.execute(model, variables, hook, cancel, listener)
        val exchanges = traffic.store.record(model, outcome, variables, started)
        val extracted = (outcome as? HttpOutcome.Success)?.result?.evaluation?.extracted.orEmpty()
        if (extracted.isNotEmpty()) environments = environments.withExtracted(extracted)
        return HttpSendResult(outcome, exchanges, extracted)
    }

    fun generateCode(model: HttpRequestModel, language: CodeLanguage, shell: ShellDialect = ShellDialect.BASH): String =
        HttpCodeGenerator.generate(model, language, reveal, shell)

    fun importCurl(command: String, shell: ShellDialect = ShellDialect.BASH): CurlImport = CurlCodec.parse(command, shell)

    fun importPostman(path: Path): ImportReport {
        val imported = PostmanImporter().importCollection(path)
        collections += imported.collection
        if (imported.variables.variables.isNotEmpty()) {
            environments = environments.copy(environments = environments.environments + imported.variables)
        }
        return imported.report
    }

    fun importPostmanEnvironment(path: Path): ImportReport {
        val imported = PostmanImporter().importEnvironment(path)
        environments = environments.copy(environments = environments.environments + imported.environment)
        return imported.report
    }

    fun importOpenApi(path: Path): ImportReport {
        val imported = OpenApiImporter().import(path)
        collections += imported.collection
        return imported.report
    }

    fun importHar(text: String): Int = traffic.import(text)

    fun exportHar(ids: Collection<Long>, includeSecrets: Boolean): String = traffic.export(ids, includeSecrets)

    fun exportPostman(collection: HttpCollection, includeSecrets: Boolean): PostmanExport =
        PostmanExporter.exportCollection(collection, includeSecrets)

    fun cookieJar(): CookieJar = executor.cookieJar
}
