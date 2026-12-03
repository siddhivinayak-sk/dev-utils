package com.sk.devutils.util.http.capture

import com.sk.devutils.util.http.CappedBody
import com.sk.devutils.util.http.ExchangeSource
import com.sk.devutils.util.http.HttpExchange
import com.sk.devutils.util.http.HttpExchangeStore
import com.sk.devutils.util.http.HttpField
import com.sk.devutils.util.http.HttpStatusText
import com.sk.devutils.util.http.PrivateAddressGuard
import com.sk.devutils.util.http.ProxySetting
import com.sk.devutils.util.http.TlsCertificate
import com.sk.devutils.util.http.TlsDetails
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.ArrayDeque
import java.util.Base64
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

class ProxyCredentials(val username: String, val password: CharArray) {
    override fun toString(): String = "ProxyCredentials(username=$username)"
}

data class CaptureProxyConfig(
    val bindAddress: String = DEFAULT_BIND_ADDRESS,
    val port: Int = DEFAULT_PORT,
    val interceptHttps: Boolean = false,
    val bypass: BypassList = BypassList(),
    val recordWebSocketFrames: Boolean = false,
    val bodyCapBytes: Int = HttpExchangeStore.BODY_CAP_BYTES,
    val maxExchanges: Int = DEFAULT_MAX_EXCHANGES,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxConnections: Int = DEFAULT_MAX_CONNECTIONS,
    val upstreamProxy: ProxySetting.Manual? = null,
    val credentials: ProxyCredentials? = null,
    val nonLoopbackConfirmed: Boolean = false,
    val interceptionConfirmed: Boolean = false,
    val legalNoticeAcknowledged: Boolean = false,
    val allowPrivateTargets: Boolean = false,
    val upstreamSslContext: SSLContext? = null,
    val timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS
) {
    init {
        require(port in 0..MAX_PORT) { "The port must be between 0 and $MAX_PORT" }
        require(maxConnections > 0) { "The connection limit must be positive" }
        require(maxExchanges > 0) { "The exchange limit must be positive" }
        require(maxTotalBytes > 0) { "The total size limit must be positive" }
        require(bodyCapBytes >= 0) { "The body size limit must not be negative" }
    }

    companion object {
        const val DEFAULT_BIND_ADDRESS = "127.0.0.1"
        const val DEFAULT_PORT = 8888
        const val DEFAULT_MAX_EXCHANGES = 1000
        const val DEFAULT_MAX_TOTAL_BYTES = 200L * 1024 * 1024
        const val DEFAULT_MAX_CONNECTIONS = 256
        const val DEFAULT_TIMEOUT_MILLIS = 60_000
        const val MAX_PORT = 65535
    }
}

class CaptureProxyException(message: String) : RuntimeException(message)

data class CapturedWebSocketFrame(
    val exchangeId: Long,
    val clientToServer: Boolean,
    val opcode: Int,
    val timestamp: Instant,
    val payload: CappedBody
)

class CaptureProxyServer(
    private val config: CaptureProxyConfig = CaptureProxyConfig(),
    private val ca: InterceptionCa? = null,
    val store: HttpExchangeStore = HttpExchangeStore(config.maxExchanges, config.bodyCapBytes, config.maxTotalBytes),
    private val guard: PrivateAddressGuard = PrivateAddressGuard()
) : AutoCloseable {
    private val sockets: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())
    private val active = AtomicInteger()
    private val rejected: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val frames = ArrayDeque<CapturedWebSocketFrame>()
    private val noProxy = BypassList(config.upstreamProxy?.noProxyHosts.orEmpty())
    private var serverSocket: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var loopback = true

    @Volatile
    private var running = false

    val bypass: BypassList get() = config.bypass

    val isRunning: Boolean get() = running

    val port: Int get() = serverSocket?.localPort ?: -1

    val interceptionActive: Boolean get() = running && config.interceptHttps

    fun proxyAddress(): String? = serverSocket?.takeIf { running }?.let { "${displayHost(it)}:${it.localPort}" }

    fun rejectedHosts(): Set<String> = rejected.toSet()

    fun addRejectedHostToBypass(host: String): Boolean {
        rejected.remove(host)
        return config.bypass.add(host)
    }

    @Synchronized
    fun frames(exchangeId: Long): List<CapturedWebSocketFrame> = frames.filter { it.exchangeId == exchangeId }

    @Synchronized
    fun start(): Int {
        if (running) throw CaptureProxyException("The capture proxy is already running")
        validate()
        val address = InetAddress.getByName(config.bindAddress)
        loopback = address.isLoopbackAddress
        val server = ServerSocket()
        try {
            server.bind(InetSocketAddress(address, config.port), BACKLOG)
        } catch (e: BindException) {
            server.close()
            throw CaptureProxyException("Port ${config.port} is already in use")
        } catch (e: IOException) {
            server.close()
            throw CaptureProxyException("Cannot listen on ${config.bindAddress}:${config.port}: ${e.message}")
        }
        serverSocket = server
        pool = Executors.newCachedThreadPool { Thread(it, "capture-proxy").apply { isDaemon = true } }
        running = true
        pool!!.execute { acceptLoop(server) }
        return server.localPort
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        sockets.toList().forEach { runCatching { it.close() } }
        sockets.clear()
        pool?.shutdownNow()
        pool = null
    }

    override fun close() = stop()

    private fun validate() {
        if (!config.legalNoticeAcknowledged) {
            throw CaptureProxyException("The legal and ethical notice must be acknowledged before the first start")
        }
        val address = InetAddress.getByName(config.bindAddress)
        if (!address.isLoopbackAddress) {
            if (!config.nonLoopbackConfirmed) {
                throw CaptureProxyException("Binding to ${config.bindAddress} lets other machines use the proxy and needs confirmation")
            }
            if (config.credentials == null) {
                throw CaptureProxyException("Binding to a non-loopback address requires proxy authentication")
            }
        }
        if (config.interceptHttps) {
            if (!config.interceptionConfirmed) {
                throw CaptureProxyException("HTTPS interception decrypts traffic and needs confirmation")
            }
            if (ca?.exists() != true) throw CaptureProxyException("HTTPS interception needs an interception CA")
        }
    }

    private fun displayHost(server: ServerSocket): String {
        val address = server.inetAddress
        return if (address.isAnyLocalAddress) "127.0.0.1" else address.hostAddress
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            if (active.incrementAndGet() > config.maxConnections) {
                active.decrementAndGet()
                runCatching { refuseBusy(client) }
                continue
            }
            sockets += client
            try {
                pool?.execute {
                    try {
                        serve(client)
                    } catch (_: IOException) {
                    } catch (_: RuntimeException) {
                    } finally {
                        sockets -= client
                        runCatching { client.close() }
                        active.decrementAndGet()
                    }
                } ?: client.close()
            } catch (_: RuntimeException) {
                sockets -= client
                runCatching { client.close() }
                active.decrementAndGet()
            }
        }
    }

    private fun refuseBusy(client: Socket) {
        client.use { writeText(it.getOutputStream(), 503, "Too many connections", "Too many connections") }
    }

    private class Peer(val socket: Socket, val input: InputStream, val output: OutputStream, val address: String)

    private class Upstream(
        val socket: Socket,
        val input: InputStream,
        val output: OutputStream,
        val tls: TlsDetails?,
        val absoluteForm: Boolean,
        val proxyAuthorization: String?
    )

    private fun serve(client: Socket) {
        client.soTimeout = config.timeoutMillis
        val input = BufferedInputStream(client.getInputStream())
        val output = client.getOutputStream()
        val head = HttpWire.readHead(input) ?: return
        val remote = client.remoteSocketAddress as? InetSocketAddress
        val peer = Peer(client, input, output, remote?.let { "${it.address.hostAddress}:${it.port}" }.orEmpty())
        if (!authorized(head)) {
            val extra = listOf(HttpField("Proxy-Authenticate", "Basic realm=\"Dev Utils capture proxy\""))
            writeText(output, 407, "Proxy authentication required", "Proxy authentication required", extra)
            return
        }
        val parts = head.startLine.split(' ')
        if (parts.size < REQUEST_LINE_PARTS) {
            writeText(output, 400, "Bad request", "Malformed request line")
            return
        }
        if (parts[0].equals("CONNECT", ignoreCase = true)) connect(peer, parts[1]) else plain(peer, head, parts[0], parts[1])
    }

    private fun authorized(head: MessageHead): Boolean {
        val credentials = config.credentials ?: return true
        val header = head.first("Proxy-Authorization") ?: return false
        if (!header.startsWith("Basic ", ignoreCase = true)) return false
        val supplied = runCatching { Base64.getDecoder().decode(header.substring(BASIC_PREFIX).trim()) }.getOrNull() ?: return false
        val expected = (credentials.username + ":" + String(credentials.password)).toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(supplied, expected)
    }

    private fun refusal(host: String, port: Int): Pair<Int, String>? {
        if (port == this.port && isLocalName(host)) return LOOP_DETECTED to "The request targets the capture proxy itself"
        if (!loopback && !config.allowPrivateTargets && guard.isPrivateHost(host)) {
            return FORBIDDEN to "Requests to private addresses are refused when the proxy is reachable from other machines"
        }
        return null
    }

    private fun isLocalName(host: String): Boolean =
        host.equals("localhost", ignoreCase = true) ||
            runCatching { InetAddress.getByName(host).let { it.isLoopbackAddress || it.isAnyLocalAddress } }.getOrDefault(false)

    private fun plain(peer: Peer, head: MessageHead, method: String, target: String) {
        val uri = runCatching { URI(target) }.getOrNull()
        val host = uri?.host
        if (uri == null || host == null || !uri.scheme.equals("http", ignoreCase = true)) {
            writeText(peer.output, 400, "Bad request", "Send an absolute http:// URL to the proxy")
            return
        }
        val port = if (uri.port < 0) HTTP_PORT else uri.port
        refusal(host, port)?.let { (status, message) ->
            writeText(peer.output, status, HttpStatusText.reason(status), message)
            return
        }
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" }.orEmpty())
        relay(peer, head, method, "http", host, port, path)
    }

    private fun connect(peer: Peer, target: String) {
        val host = target.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        val port = target.substringAfterLast(':', "").toIntOrNull() ?: HTTPS_PORT
        if (host.isEmpty()) {
            writeText(peer.output, 400, "Bad request", "Invalid CONNECT target")
            return
        }
        refusal(host, port)?.let { (status, message) ->
            writeText(peer.output, status, HttpStatusText.reason(status), message)
            return
        }
        if (config.interceptHttps && ca != null && !config.bypass.matches(host)) intercept(peer, host, port) else tunnel(peer, host, port)
    }

    private fun tunnel(peer: Peer, host: String, port: Int) {
        val started = Instant.now()
        val begin = System.nanoTime()
        val url = "connect://${hostForUrl(host)}:$port"
        val raw = try {
            openTcp(host, port, tunnel = true).first
        } catch (e: IOException) {
            writeText(peer.output, BAD_GATEWAY, "Bad gateway", "Cannot reach $host:$port")
            record(connectExchange(peer, started, url, 0, 0, begin, "Connection failed: ${e.message}"))
            return
        }
        sockets += raw
        var up = 0L
        var down = 0L
        try {
            peer.output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            peer.output.flush()
            peer.socket.soTimeout = 0
            raw.soTimeout = 0
            val sent = AtomicLong()
            val received = AtomicLong()
            pipeBoth(peer.socket, peer.input, peer.output, raw, raw.getInputStream(), raw.getOutputStream(), sent, received, null, null)
            up = sent.get()
            down = received.get()
        } finally {
            sockets -= raw
            runCatching { raw.close() }
            record(connectExchange(peer, started, url, up, down, begin, null))
        }
    }

    private fun connectExchange(peer: Peer, started: Instant, url: String, up: Long, down: Long, begin: Long, failure: String?) =
        HttpExchange(
            startedAt = started,
            source = ExchangeSource.CAPTURE,
            method = "CONNECT",
            url = url,
            requestBody = CappedBody(ByteArray(0), up),
            responseBody = CappedBody(ByteArray(0), down),
            failure = failure,
            durationMillis = elapsedMillis(begin),
            encodedSize = down,
            decodedSize = down,
            clientAddress = peer.address
        )

    private fun intercept(peer: Peer, host: String, port: Int) {
        val started = Instant.now()
        val begin = System.nanoTime()
        peer.output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
        peer.output.flush()
        val ssl = try {
            val socket = ca!!.leafContext(host).socketFactory.createSocket(peer.socket, null, true) as SSLSocket
            socket.useClientMode = false
            socket.sslParameters = socket.sslParameters.also { it.applicationProtocols = arrayOf("http/1.1") }
            socket.startHandshake()
            socket
        } catch (e: IOException) {
            rejected += host
            record(
                connectExchange(peer, started, "connect://${hostForUrl(host)}:$port", 0, 0, begin, CLIENT_REJECTED)
            )
            return
        }
        val input = BufferedInputStream(ssl.inputStream)
        val inner = Peer(ssl, input, ssl.outputStream, peer.address)
        val head = HttpWire.readHead(input) ?: return
        val parts = head.startLine.split(' ')
        if (parts.size < REQUEST_LINE_PARTS) {
            writeText(inner.output, 400, "Bad request", "Malformed request line")
            return
        }
        relay(inner, head, parts[0], "https", host, port, parts[1])
    }

    private fun relay(peer: Peer, head: MessageHead, method: String, scheme: String, host: String, port: Int, path: String) {
        val started = Instant.now()
        val begin = System.nanoTime()
        val url = buildUrl(scheme, host, port, path)
        val requestCapture = BodyCapture(config.bodyCapBytes)
        val responseCapture = BodyCapture(config.bodyCapBytes)
        var upstream: Upstream? = null
        var responseHead: MessageHead? = null
        var status: Int? = null
        var failure: String? = null
        var recorded = false
        fun finish(): HttpExchange {
            val encodings = responseHead?.first("Content-Encoding")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            return HttpExchange(
                startedAt = started,
                source = ExchangeSource.CAPTURE,
                method = method,
                url = url,
                requestHeaders = head.headers.filterNot { it.name.equals("Proxy-Authorization", ignoreCase = true) },
                requestBody = CappedBody(requestCapture.bytes(), requestCapture.total),
                status = status,
                statusText = status?.let { HttpStatusText.reason(it) }.orEmpty(),
                responseHeaders = responseHead?.headers.orEmpty(),
                responseBody = CappedBody(responseCapture.bytes(), responseCapture.total),
                failure = failure,
                durationMillis = elapsedMillis(begin),
                tls = upstream?.tls,
                encodedSize = responseCapture.total,
                decodedSize = responseCapture.total,
                contentEncodings = encodings,
                clientAddress = peer.address
            )
        }
        try {
            val opened = openUpstream(scheme, host, port)
            upstream = opened
            val upgrade = head.first("Upgrade")?.equals("websocket", ignoreCase = true) == true
            sendRequest(peer, opened, head, method, url, path, upgrade)
            HttpWire.relayBody(peer.input, opened.output, HttpWire.requestMode(head), requestCapture)
            var response = HttpWire.readHead(opened.input) ?: throw EOFException("The server closed the connection without a response")
            var code = statusOf(response)
            while (code in INFORMATIONAL && code != SWITCHING_PROTOCOLS) {
                peer.output.write(response.serialize())
                peer.output.flush()
                response = HttpWire.readHead(opened.input) ?: throw EOFException("The server closed the connection")
                code = statusOf(response)
            }
            responseHead = response
            status = code
            val switching = code == SWITCHING_PROTOCOLS && upgrade
            peer.output.write(clientResponse(response, switching).serialize())
            peer.output.flush()
            if (switching) {
                val exchange = store.add(finish())
                recorded = true
                pipeWebSocket(peer, opened, exchange.id)
            } else {
                HttpWire.relayBody(opened.input, peer.output, HttpWire.responseMode(method, code, response), responseCapture)
            }
        } catch (e: IOException) {
            failure = e.message ?: e.javaClass.simpleName
            if (responseHead == null) {
                runCatching { writeText(peer.output, BAD_GATEWAY, "Bad gateway", "Upstream failure: $failure") }
            }
        } finally {
            upstream?.let {
                sockets -= it.socket
                runCatching { it.socket.close() }
            }
            if (!recorded) record(finish())
        }
    }

    private fun statusOf(head: MessageHead): Int =
        head.startLine.split(' ', limit = REQUEST_LINE_PARTS).getOrNull(1)?.toIntOrNull()
            ?: throw IOException("Invalid status line from the server")

    private fun sendRequest(peer: Peer, upstream: Upstream, head: MessageHead, method: String, url: String, path: String, upgrade: Boolean) {
        val headers = head.headers.filterNot {
            val name = it.name.lowercase(Locale.ROOT)
            name in HOP_HEADERS || name == "expect" || (name == "upgrade" && !upgrade)
        }.toMutableList()
        headers += HttpField("Connection", if (upgrade) "Upgrade" else "close")
        upstream.proxyAuthorization?.let { headers += HttpField("Proxy-Authorization", it) }
        if (head.first("Expect")?.contains("100-continue", ignoreCase = true) == true) {
            peer.output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            peer.output.flush()
        }
        val target = if (upstream.absoluteForm) url else path
        upstream.output.write(MessageHead("$method $target HTTP/1.1", headers).serialize())
        upstream.output.flush()
    }

    private fun clientResponse(response: MessageHead, switching: Boolean): MessageHead {
        if (switching) return response
        val headers = response.headers.filterNot { it.name.lowercase(Locale.ROOT) in HOP_HEADERS }.toMutableList()
        headers += HttpField("Connection", "close")
        return MessageHead(response.startLine, headers)
    }

    private fun openUpstream(scheme: String, host: String, port: Int): Upstream {
        val secure = scheme == "https"
        val (raw, proxyAuthorization) = openTcp(host, port, tunnel = secure)
        sockets += raw
        try {
            if (!secure) {
                val viaProxy = usesProxy(host)
                return Upstream(raw, BufferedInputStream(raw.getInputStream()), raw.getOutputStream(), null, viaProxy, if (viaProxy) proxyAuthorization else null)
            }
            val context = config.upstreamSslContext ?: SSLContext.getDefault()
            val ssl = context.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.sslParameters = ssl.sslParameters.also {
                it.endpointIdentificationAlgorithm = "HTTPS"
                it.applicationProtocols = arrayOf("http/1.1")
            }
            ssl.soTimeout = config.timeoutMillis
            ssl.startHandshake()
            return Upstream(ssl, BufferedInputStream(ssl.inputStream), ssl.outputStream, tlsDetails(ssl), false, null)
        } catch (e: IOException) {
            sockets -= raw
            runCatching { raw.close() }
            throw e
        }
    }

    private fun usesProxy(host: String): Boolean = config.upstreamProxy != null && !noProxy.matches(host)

    private fun openTcp(host: String, port: Int, tunnel: Boolean): Pair<Socket, String?> {
        val proxy = config.upstreamProxy?.takeIf { usesProxy(host) }
        val socket = Socket()
        try {
            val target = if (proxy != null) InetSocketAddress(proxy.host, proxy.port) else InetSocketAddress(host, port)
            socket.connect(target, config.timeoutMillis)
            socket.soTimeout = config.timeoutMillis
            if (proxy == null) return socket to null
            val authorization = proxy.username?.let {
                "Basic " + Base64.getEncoder().encodeToString("$it:${String(proxy.password ?: CharArray(0))}".toByteArray(StandardCharsets.UTF_8))
            }
            if (!tunnel) return socket to authorization
            val headers = mutableListOf(HttpField("Host", "${hostForUrl(host)}:$port"))
            authorization?.let { headers += HttpField("Proxy-Authorization", it) }
            socket.getOutputStream().write(MessageHead("CONNECT ${hostForUrl(host)}:$port HTTP/1.1", headers).serialize())
            socket.getOutputStream().flush()
            val reply = HttpWire.readHead(socket.getInputStream()) ?: throw EOFException("The upstream proxy closed the connection")
            val code = statusOf(reply)
            if (code !in HTTP_OK_RANGE) throw IOException("The upstream proxy refused the tunnel with status $code")
            return socket to null
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun tlsDetails(ssl: SSLSocket): TlsDetails {
        val session = ssl.session
        val certificates = runCatching { session.peerCertificates.filterIsInstance<X509Certificate>() }.getOrDefault(emptyList())
        return TlsDetails(
            protocol = session.protocol,
            cipherSuite = session.cipherSuite,
            alpn = ssl.applicationProtocol?.takeIf { it.isNotEmpty() },
            certificates = certificates.map {
                TlsCertificate(
                    it.subjectX500Principal.name,
                    it.issuerX500Principal.name,
                    it.notBefore.toInstant().toString(),
                    it.notAfter.toInstant().toString(),
                    it.serialNumber.toString(HEX_RADIX)
                )
            }
        )
    }

    private fun pipeWebSocket(peer: Peer, upstream: Upstream, exchangeId: Long) {
        peer.socket.soTimeout = 0
        upstream.socket.soTimeout = 0
        val outbound = parserFor(exchangeId, clientToServer = true)
        val inbound = parserFor(exchangeId, clientToServer = false)
        pipeBoth(
            peer.socket, peer.input, peer.output,
            upstream.socket, upstream.input, upstream.output,
            AtomicLong(), AtomicLong(), outbound, inbound
        )
    }

    private fun parserFor(exchangeId: Long, clientToServer: Boolean): WebSocketFrameParser? {
        if (!config.recordWebSocketFrames) return null
        return WebSocketFrameParser({ opcode, payload, total ->
            addFrame(CapturedWebSocketFrame(exchangeId, clientToServer, opcode, Instant.now(), CappedBody(payload, total)))
        }, config.bodyCapBytes)
    }

    @Synchronized
    private fun addFrame(frame: CapturedWebSocketFrame) {
        frames.addLast(frame)
        while (frames.size > MAX_FRAMES) frames.removeFirst()
    }

    private fun pipeBoth(
        a: Socket, aIn: InputStream, aOut: OutputStream,
        b: Socket, bIn: InputStream, bOut: OutputStream,
        aToB: AtomicLong, bToA: AtomicLong,
        aToBParser: WebSocketFrameParser?, bToAParser: WebSocketFrameParser?
    ) {
        val executor = pool ?: return
        val reverse: Future<*> = executor.submit { copy(bIn, aOut, bToA, bToAParser, a) }
        try {
            copy(aIn, bOut, aToB, aToBParser, b)
            reverse.get()
        } catch (_: java.util.concurrent.ExecutionException) {
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            runCatching { a.close() }
            runCatching { b.close() }
        }
    }

    private fun copy(input: InputStream, output: OutputStream, counter: AtomicLong, parser: WebSocketFrameParser?, destination: Socket) {
        val buffer = ByteArray(COPY_BUFFER)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                output.flush()
                counter.addAndGet(read.toLong())
                parser?.feed(buffer, 0, read)
            }
            if (destination !is SSLSocket) runCatching { destination.shutdownOutput() } else destination.close()
        } catch (_: IOException) {
            runCatching { destination.close() }
        }
    }

    private fun record(exchange: HttpExchange) {
        store.add(exchange)
    }

    private fun elapsedMillis(begin: Long): Long = (System.nanoTime() - begin) / NANOS_PER_MILLI

    private fun hostForUrl(host: String): String = if (host.contains(':')) "[$host]" else host

    private fun buildUrl(scheme: String, host: String, port: Int, path: String): String {
        val defaultPort = if (scheme == "https") HTTPS_PORT else HTTP_PORT
        val authority = hostForUrl(host) + if (port == defaultPort) "" else ":$port"
        return "$scheme://$authority$path"
    }

    private fun writeText(output: OutputStream, status: Int, reason: String, body: String, extra: List<HttpField> = emptyList()) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = listOf(
            HttpField("Content-Type", "text/plain; charset=utf-8"),
            HttpField("Content-Length", bytes.size.toString()),
            HttpField("Connection", "close")
        ) + extra
        output.write(MessageHead("HTTP/1.1 $status $reason", headers).serialize())
        output.write(bytes)
        output.flush()
    }

    companion object {
        const val CLIENT_REJECTED = "client rejected certificate"
        private const val BACKLOG = 50
        private const val HTTP_PORT = 80
        private const val HTTPS_PORT = 443
        private const val BASIC_PREFIX = 6
        private const val REQUEST_LINE_PARTS = 3
        private const val SWITCHING_PROTOCOLS = 101
        private const val BAD_GATEWAY = 502
        private const val FORBIDDEN = 403
        private const val LOOP_DETECTED = 508
        private const val COPY_BUFFER = 16 * 1024
        private const val MAX_FRAMES = 10_000
        private const val HEX_RADIX = 16
        private const val NANOS_PER_MILLI = 1_000_000L
        private val INFORMATIONAL = 100..199
        private val HTTP_OK_RANGE = 200..299
        private val HOP_HEADERS = setOf(
            "proxy-authorization", "proxy-connection", "connection", "keep-alive", "te", "trailer"
        )
    }
}
