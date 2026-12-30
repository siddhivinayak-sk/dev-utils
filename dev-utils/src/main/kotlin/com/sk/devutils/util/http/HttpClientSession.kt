package com.sk.devutils.util.http

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.devutils.util.http.oauth.GatewaySessionManager
import com.sk.devutils.util.http.oauth.OAuthGatewaySession
import java.nio.file.Path
import java.time.Instant

class HttpSendResult(val outcome: HttpOutcome, val exchanges: List<HttpExchange>, val extracted: Map<String, String>,
    val workspaceFailure: java.io.IOException? = null, val environmentChanged: Boolean = false)

class HttpClientSession(
    val executor: HttpRequestExecutor = HttpRequestExecutor(),
    val traffic: TrafficInspectorModel = TrafficInspectorModel(),
    val gatewaySessions: GatewaySessionManager = GatewaySessionManager()
) {
    @Volatile var environments: EnvironmentSet = EnvironmentSet()
    val oauthProfiles: MutableList<HttpOAuthProfile> = java.util.concurrent.CopyOnWriteArrayList()
    private val observers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private var workspacePath: Path? = null
    val collections: MutableList<HttpCollection> = java.util.concurrent.CopyOnWriteArrayList()
    var reveal: Boolean = false
        set(value) {
            field = value
            traffic.reveal = value
        }

    val history: HttpHistory get() = executor.history
    private var vault: com.sk.devutils.util.http.oauth.OAuthTokenVault? = null
    private var storedSecrets: String? = null

    fun openWorkspace(path: Path, secretVault: com.sk.devutils.util.http.oauth.OAuthTokenVault? = null) {
        storedSecrets = null
        vault = secretVault?.takeIf { target -> vaultCall { storedSecrets = target.read(HttpWorkspace.SECRETS_KEY) } != null }
        if (java.nio.file.Files.exists(path)) {
            HttpWorkspace.read(path, this, storedSecrets?.let(HttpModelJson.mapper::readTree))
        }
        workspacePath = path
    }

    fun observe(listener: () -> Unit): AutoCloseable {
        observers += listener
        return AutoCloseable { observers -= listener }
    }

    @Synchronized
    fun changed() {
        try {
            flush()
        } finally {
            runtimeChanged()
        }
    }

    @Synchronized
    fun flush() {
        val path = workspacePath ?: return
        val secrets = HttpWorkspace.write(path, this).toString()
        val target = vault ?: return
        if (secrets == storedSecrets) return
        vaultCall {
            if (secrets == "{}") target.delete(HttpWorkspace.SECRETS_KEY) else target.write(HttpWorkspace.SECRETS_KEY, secrets)
            storedSecrets = secrets
        }
    }

    private fun <T> vaultCall(work: () -> T): T? = try {
        work()
    } catch (failure: com.sk.devutils.util.http.oauth.VaultUnavailableException) {
        null
    }

    fun runtimeChanged() = observers.forEach { it() }

    fun unresolved(model: HttpRequestModel): Set<String> = model.unresolvedNames(environments.activeValues())

    fun send(
        model: HttpRequestModel,
        hook: HttpSafetyHook,
        cancel: CancellationToken = CancellationToken.NEVER,
        listener: TransferListener = TransferListener.NONE,
        gatewaySession: OAuthGatewaySession? = null,
        targetTraffic: TrafficInspectorModel = traffic,
        preparedModel: HttpRequestModel = model,
        environmentName: String? = environments.activeName,
        variablesSnapshot: Map<String, String>? = null
    ): HttpSendResult {
        val variables = variablesSnapshot ?: environments.select(environmentName).activeValues()
        val started = Instant.now()
        val observed = mutableListOf<HttpExchange>()
        val outcome = executor.execute(preparedModel, variables, hook, cancel, listener, gatewaySession,
            { observed += it }, model)
        val result = (outcome as? HttpOutcome.Success)?.result
        val exchanges = observed.mapIndexed { index, exchange ->
            targetTraffic.store.add(if (index == observed.lastIndex && result != null) exchange.copy(
                responseBody = CappedBody.of(result.body), encodedSize = result.rawSize.toLong(),
                decodedSize = result.decodedSize.toLong(),
                contentEncodings = result.header("Content-Encoding").flatMap { it.split(',') }.map(String::trim).filter(String::isNotEmpty)
            ) else if (exchange.failure != null && outcome is HttpOutcome.Failure) {
                exchange.copy(failure = "${outcome.failure.stage}: ${outcome.failure.message}")
            } else exchange)
        }.toMutableList()
        if (exchanges.isEmpty()) exchanges += targetTraffic.store.record(model, outcome, variables, started)
        else if (outcome is HttpOutcome.Failure && observed.last().failure == null) exchanges += targetTraffic.store.add(HttpExchange(
            startedAt = started, method = exchanges.last().method, url = exchanges.last().url,
            failure = "${outcome.failure.stage}: ${outcome.failure.message}", hop = exchanges.size
        ))
        val extracted = (outcome as? HttpOutcome.Success)?.result?.evaluation?.extracted.orEmpty()
        val environmentChanged = extracted.isNotEmpty() && environmentName != null &&
            environments.environments.firstOrNull { it.name == environmentName }?.values() != variables
        if (extracted.isNotEmpty() && !environmentChanged) environments = environments.select(environmentName).withExtracted(extracted)
            .copy(activeName = environments.activeName)
        val workspaceFailure = try {
            changed()
            null
        } catch (failure: java.io.IOException) {
            failure
        }
        return HttpSendResult(outcome, exchanges, extracted, workspaceFailure, environmentChanged)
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
