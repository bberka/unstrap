package org.openstrap.app.lan

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.openstrap.app.BuildConfig
import org.openstrap.app.data.catching
import org.openstrap.app.data.db.HealthAlertRow
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.WearEventRow
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.StrapController
import org.openstrap.app.device.SyncRecord
import org.openstrap.app.export.CsvExporter
import org.openstrap.protocol.services.StepTotals
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket

/** Optional runtime collaborators for [LanServer]. */
data class LanServerOptions(
    val settingsBackupJson: suspend () -> String? = { null },
    val nowEpochSeconds: () -> Long = { System.currentTimeMillis() / MILLIS_PER_SECOND },
    val keepaliveIntervalMs: Long = DEFAULT_KEEPALIVE_MS,
    val log: (String) -> Unit = {},
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        private const val MILLIS_PER_SECOND = 1000L
        const val DEFAULT_KEEPALIVE_MS = 25_000L
    }
}

/**
 * Lightweight HTTPS + SSE server for local network event streaming and incremental sync.
 *
 * Uses JDK/Android [SSLServerSocket] directly with no third-party HTTP framework. All endpoints require a valid
 * `Authorization: Bearer <token>` header checked in constant time.
 */
class LanServer(
    private val strap: StrapController,
    private val dao: HealthDao,
    private val exporter: CsvExporter,
    private val tls: LanTlsIdentity,
    private val tokenProvider: () -> String,
    private val allowLiveHeartRateProvider: () -> Boolean,
    private val options: LanServerOptions = LanServerOptions(),
) {
    private val _activeClients = MutableStateFlow(0)
    val activeClients: StateFlow<Int> = _activeClients.asStateFlow()

    private val liveHrSubscribers = AtomicInteger(0)
    private val openSockets: MutableSet<Socket> = Collections.synchronizedSet(HashSet())

    @Volatile private var serverSocket: SSLServerSocket? = null
    @Volatile private var serverScope: CoroutineScope? = null

    /** The actual TCP port the server is bound to, or 0 when stopped. */
    val boundPort: Int
        get() = serverSocket?.localPort ?: 0

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed } == true

    /**
     * Binds and starts accepting TLS connections on [bindAddress]:[port]. Pass `port = 0` for an ephemeral port.
     */
    fun start(port: Int, bindAddress: InetAddress? = null) {
        stop()
        val factory = tls.sslContext.serverSocketFactory
        val socket = factory.createServerSocket() as SSLServerSocket
        socket.reuseAddress = true
        val endpoint = if (bindAddress != null) InetSocketAddress(bindAddress, port) else InetSocketAddress(port)
        socket.bind(endpoint, BACKLOG)

        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            options.log("lan server uncaught: ${throwable.message}")
        }
        val scope = CoroutineScope(SupervisorJob() + options.ioDispatcher + exceptionHandler)
        val connectionPermits = Semaphore(MAX_CONCURRENT_CLIENTS)
        serverSocket = socket
        serverScope = scope
        options.log("lan server listening on port ${socket.localPort}")

        scope.launch {
            while (isActive && !socket.isClosed) {
                val client = LanHttp.acceptNext(socket, options.log) ?: continue
                if (!connectionPermits.tryAcquire()) {
                    options.log("lan client rejected: too many concurrent connections")
                    runCatching { client.close() }
                } else {
                    openSockets.add(client)
                    _activeClients.value = openSockets.size
                    scope.launch {
                        try {
                            catching { handleClient(client) }.onFailure { e ->
                                options.log("lan client dropped: ${e.message}")
                            }
                        } finally {
                            openSockets.remove(client)
                            _activeClients.value = openSockets.size
                            runCatching { client.close() }
                            connectionPermits.release()
                        }
                    }
                }
            }
        }
    }

    /** Immediately closes all active client connections (e.g., on bearer token rotation). */
    fun disconnectAllClients() {
        val snapshot = synchronized(openSockets) { openSockets.toList() }
        for (sock in snapshot) {
            runCatching { sock.close() }
        }
    }

    /** Stops accepting connections, disconnects all clients, and releases any active live HR subscription. */
    fun stop() {
        val sock = serverSocket
        serverSocket = null
        runCatching { sock?.close() }
        disconnectAllClients()
        serverScope?.cancel()
        serverScope = null
        if (liveHrSubscribers.getAndSet(0) > 0) {
            strap.setLanLiveHeartRateActive(false)
        }
        _activeClients.value = 0
    }

    private suspend fun handleClient(socket: Socket) {
        socket.soTimeout = READ_TIMEOUT_MS
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val request = LanHttp.parseRequest(input)

        when {
            request == null -> LanHttp.writeJson(output, HTTP_BAD_REQUEST, "Bad Request", JSONObject().put("error", "malformed request"))
            !LanHttp.isAuthorized(tokenProvider(), request.headers["authorization"]) -> LanHttp.writeJson(
                output, HTTP_UNAUTHORIZED, "Unauthorized", JSONObject().put("error", "unauthorized"),
                extraHeaders = listOf("WWW-Authenticate: Bearer realm=\"unstrap\""),
            )
            request.method != "GET" -> LanHttp.writeJson(
                output, HTTP_METHOD_NOT_ALLOWED, "Method Not Allowed", JSONObject().put("error", "method not allowed"),
                extraHeaders = listOf("Allow: GET"),
            )
            else -> dispatchGet(request, socket, output)
        }
    }

    private suspend fun dispatchGet(request: LanHttpRequest, socket: Socket, output: OutputStream) {
        when (request.path) {
            "/v1/status" -> handleStatus(output)
            "/v1/events" -> handleEvents(socket, output)
            "/v1/events/heart-rate" -> handleLiveHeartRate(socket, output)
            "/v1/backup.zip" -> handleBackupZip(output)
            "/v1/sync/changes" -> handleSyncChanges(request.query, output)
            else -> LanHttp.writeJson(output, HTTP_NOT_FOUND, "Not Found", JSONObject().put("error", "not found"))
        }
    }

    private fun handleStatus(output: OutputStream) {
        val payload = JSONObject()
            .put("apiVersion", 1)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("serverTime", options.nowEpochSeconds())
            .put("liveHeartRateAllowed", allowLiveHeartRateProvider())
            .put("connection", LanJson.connection(strap.connection.value))
            .put("sync", LanJson.syncRecord(strap.syncRecord.value))
            .put("wearState", LanJson.wearState(strap.wearState.value))
        LanHttp.writeJson(output, HTTP_OK, "OK", payload)
    }

    private suspend fun handleEvents(socket: Socket, output: OutputStream) {
        socket.soTimeout = 0
        LanHttp.writeSseHeaders(output)
        val writer = SseWriter(output)

        val snapshot = JSONObject()
            .put("serverTime", options.nowEpochSeconds())
            .put("connection", LanJson.connection(strap.connection.value))
            .put("sync", LanJson.syncRecord(strap.syncRecord.value))
            .put("todaySteps", LanJson.steps(strap.todaySteps.value))
            .put("wearState", LanJson.wearState(strap.wearState.value))
        writer.sendEvent("snapshot", snapshot)

        val streamJob = Job()
        val streamScope = CoroutineScope(options.ioDispatcher + streamJob)
        try {
            launchEventCollectors(streamScope, streamJob, writer)
            LanHttp.launchKeepaliveAndEof(streamScope, streamJob, socket, writer, options.keepaliveIntervalMs)
            streamJob.join()
        } finally {
            streamJob.cancel()
        }
    }

    private fun launchEventCollectors(streamScope: CoroutineScope, streamJob: Job, writer: SseWriter) {
        streamScope.launch {
            var first = true
            strap.connection.collect { state ->
                if (first) {
                    first = false
                } else {
                    runCatching { writer.sendEvent("connection", LanJson.connection(state)) }
                        .onFailure { streamJob.cancel() }
                }
            }
        }
        streamScope.launch {
            strap.syncEnded.collect {
                val data = JSONObject()
                    .put("at", options.nowEpochSeconds())
                    .put("sync", LanJson.syncRecord(strap.syncRecord.value))
                runCatching { writer.sendEvent("syncEnded", data) }.onFailure { streamJob.cancel() }
            }
        }
        streamScope.launch {
            var first = true
            strap.todaySteps.collect { steps ->
                if (first) {
                    first = false
                } else {
                    runCatching { writer.sendEvent("todaySteps", LanJson.steps(steps) as? JSONObject ?: JSONObject()) }
                        .onFailure { streamJob.cancel() }
                }
            }
        }
        streamScope.launch {
            var first = true
            strap.wearState.collect { wear ->
                if (first) {
                    first = false
                } else {
                    runCatching { writer.sendEvent("wearState", LanJson.wearState(wear) as? JSONObject ?: JSONObject()) }
                        .onFailure { streamJob.cancel() }
                }
            }
        }
        streamScope.launch {
            strap.healthAlerts.collect { alert ->
                runCatching { writer.sendEvent("healthAlert", LanJson.healthAlert(alert)) }
                    .onFailure { streamJob.cancel() }
            }
        }
    }

    private suspend fun handleLiveHeartRate(socket: Socket, output: OutputStream) {
        if (!allowLiveHeartRateProvider()) {
            LanHttp.writeJson(
                output,
                HTTP_FORBIDDEN,
                "Forbidden",
                JSONObject().put("error", "live heart rate over LAN is disabled in settings"),
            )
            return
        }

        socket.soTimeout = 0
        LanHttp.writeSseHeaders(output)
        val writer = SseWriter(output)

        val streamJob = Job()
        val streamScope = CoroutineScope(options.ioDispatcher + streamJob)
        var activated = false
        try {
            strap.liveHeartRate.value?.let { bpm ->
                writer.sendEvent("heartRate", JSONObject().put("bpm", bpm).put("at", options.nowEpochSeconds()))
            }
            streamScope.launch(start = CoroutineStart.UNDISPATCHED) {
                var lastSentAt = Long.MIN_VALUE
                strap.heartRateReadings.collect { bpm ->
                    val at = options.nowEpochSeconds()
                    if (at != lastSentAt) {
                        lastSentAt = at
                        runCatching {
                            writer.sendEvent("heartRate", JSONObject().put("bpm", bpm).put("at", at))
                        }.onFailure { streamJob.cancel() }
                    }
                }
            }
            activated = true
            if (liveHrSubscribers.incrementAndGet() == 1) {
                strap.setLanLiveHeartRateActive(true)
            }
            LanHttp.launchKeepaliveAndEof(
                streamScope, streamJob, socket, writer, options.keepaliveIntervalMs,
                stopIf = { !allowLiveHeartRateProvider() },
            )
            streamJob.join()
        } finally {
            streamJob.cancel()
            if (activated && liveHrSubscribers.decrementAndGet() == 0) {
                strap.setLanLiveHeartRateActive(false)
            }
        }
    }

    private suspend fun handleBackupZip(output: OutputStream) {
        LanHttp.writeChunkedZipHeaders(output)
        val chunked = ChunkedOutputStream(output)
        val settingsJson = catching { options.settingsBackupJson() }.getOrNull()
        exporter.exportZip(chunked, settings = settingsJson)
        chunked.finish()
        output.flush()
    }

    private suspend fun handleSyncChanges(query: Map<String, String>, output: OutputStream) {
        val sinceStr = query["since"]
        val since = if (sinceStr == null) 0L else sinceStr.toLongOrNull()?.takeIf { it >= 0L }
        val limitStr = query["limit"]
        val limit = if (limitStr == null) LanSyncChanges.DEFAULT_LIMIT else limitStr.toIntOrNull()?.takeIf { it > 0 }

        when {
            since == null -> LanHttp.writeJson(
                output, HTTP_BAD_REQUEST, "Bad Request", JSONObject().put("error", "invalid since parameter"),
            )
            limit == null -> LanHttp.writeJson(
                output, HTTP_BAD_REQUEST, "Bad Request", JSONObject().put("error", "invalid limit parameter"),
            )
            else -> {
                val payload = LanSyncChanges.query(dao, since, options.nowEpochSeconds(), limit)
                LanHttp.writeJson(output, HTTP_OK, "OK", payload)
            }
        }
    }

    companion object {
        private const val BACKLOG = 16
        private const val MAX_CONCURRENT_CLIENTS = 16
        private const val READ_TIMEOUT_MS = 10_000
        private const val HTTP_OK = 200
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_METHOD_NOT_ALLOWED = 405
    }
}

private class SseWriter(private val output: OutputStream) {
    private val lock = Any()

    fun sendEvent(event: String, data: JSONObject) {
        val frame = "event: $event\ndata: $data\n\n".toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            output.write(frame)
            output.flush()
        }
    }

    fun sendKeepalive() {
        val frame = ": keepalive\n\n".toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            output.write(frame)
            output.flush()
        }
    }
}

private data class LanHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
)

private object LanHttp {
    private const val MAX_HEADERS = 64
    private const val MAX_LINE_BYTES = 4096
    private const val EOF_BUF_BYTES = 16
    private const val BEARER_PREFIX = "Bearer "

    fun acceptNext(socket: SSLServerSocket, log: (String) -> Unit): Socket? = try {
        socket.accept()
    } catch (e: IOException) {
        if (!socket.isClosed) log("lan accept error: ${e.message}")
        null
    }

    fun launchKeepaliveAndEof(
        streamScope: CoroutineScope,
        streamJob: Job,
        socket: Socket,
        writer: SseWriter,
        keepaliveIntervalMs: Long,
        stopIf: () -> Boolean = { false },
    ) {
        streamScope.launch {
            while (isActive) {
                delay(keepaliveIntervalMs)
                if (stopIf()) {
                    runCatching { socket.close() }
                    streamJob.cancel()
                    break
                }
                runCatching { writer.sendKeepalive() }.onFailure {
                    runCatching { socket.close() }
                    streamJob.cancel()
                }
            }
        }
        streamScope.launch {
            runCatching {
                val buf = ByteArray(EOF_BUF_BYTES)
                while (isActive && socket.getInputStream().read(buf) >= 0) {
                    // Drain any client bytes until EOF.
                }
            }
            streamJob.cancel()
        }
    }

    fun isAuthorized(expected: String, authHeader: String?): Boolean {
        val validPrefix = expected.isNotEmpty() && authHeader != null &&
            authHeader.regionMatches(0, BEARER_PREFIX, 0, BEARER_PREFIX.length, ignoreCase = true)
        return validPrefix && MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            authHeader.substring(BEARER_PREFIX.length).trim().toByteArray(Charsets.UTF_8),
        )
    }

    fun parseRequest(input: BufferedInputStream): LanHttpRequest? {
        val parts = readLine(input)?.split(' ')?.takeIf { it.size >= 2 } ?: return null
        val method = parts[0].trim()
        val rawTarget = parts[1].trim()
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()
        val headers = readHeaders(input)
        return LanHttpRequest(method, path, query, headers)
    }

    private fun readHeaders(input: BufferedInputStream): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        var count = 0
        while (count < MAX_HEADERS) {
            val line = readLine(input)?.takeIf { it.isNotEmpty() } ?: break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] = line.substring(colon + 1).trim()
            }
            count++
        }
        return headers
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = StringBuilder()
        var done = false
        var eof = false
        while (!done && out.length < MAX_LINE_BYTES) {
            val b = input.read()
            when {
                b == -1 -> {
                    eof = true
                    done = true
                }
                b == '\n'.code -> {
                    if (out.isNotEmpty() && out[out.length - 1] == '\r') out.setLength(out.length - 1)
                    done = true
                }
                else -> out.append(b.toChar())
            }
        }
        val emptyEof = eof && out.isEmpty()
        val overflow = !done && out.length >= MAX_LINE_BYTES
        return if (emptyEof || overflow) null else out.toString()
    }

    private fun parseQuery(raw: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq >= 0) map[pair.substring(0, eq)] = pair.substring(eq + 1) else map[pair] = ""
        }
        return map
    }

    fun writeSseHeaders(output: OutputStream) {
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    fun writeChunkedZipHeaders(output: OutputStream) {
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/zip\r\n" +
            "Content-Disposition: attachment; filename=\"unstrap-backup.zip\"\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    fun writeJson(
        output: OutputStream,
        status: Int,
        reason: String,
        body: JSONObject,
        extraHeaders: List<String> = emptyList(),
    ) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            for (h in extraHeaders) append("$h\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }
}

private object LanJson {
    fun connection(state: ConnectionState): JSONObject = when (state) {
        ConnectionState.NotPaired -> JSONObject().put("state", "not_paired")
        ConnectionState.Disconnected -> JSONObject().put("state", "disconnected")
        ConnectionState.Connecting -> JSONObject().put("state", "connecting")
        ConnectionState.BluetoothOff -> JSONObject().put("state", "bluetooth_off")
        ConnectionState.Authenticating -> JSONObject().put("state", "authenticating")
        is ConnectionState.Connected -> JSONObject()
            .put("state", "connected")
            .put("batteryPercent", state.batteryPercent ?: JSONObject.NULL)
            .put("firmware", state.firmware ?: JSONObject.NULL)
            .put("charging", state.charging)
        is ConnectionState.Failed -> JSONObject()
            .put("state", "failed")
            .put("reason", state.reason)
            .put("keyRejected", state.keyRejected)
    }

    fun syncRecord(record: SyncRecord): JSONObject = JSONObject()
        .put("lastSuccess", record.lastSuccess ?: JSONObject.NULL)
        .put("lastAttempt", record.lastAttempt ?: JSONObject.NULL)
        .put("failingSince", record.failingSince ?: JSONObject.NULL)

    fun steps(steps: StepTotals?): Any = if (steps == null) {
        JSONObject.NULL
    } else {
        JSONObject()
            .put("steps", steps.steps)
            .put("distanceMeters", steps.distanceMeters)
            .put("calories", steps.calories)
            .put("plausible", steps.isPlausible)
    }

    fun wearState(wear: WearEventRow?): Any = if (wear == null) {
        JSONObject.NULL
    } else {
        JSONObject()
            .put("worn", wear.worn ?: JSONObject.NULL)
            .put("at", wear.timestamp)
    }

    fun healthAlert(alert: HealthAlertRow): JSONObject = JSONObject()
        .put("at", alert.timestamp)
        .put("type", alert.type)
        .put("value", alert.value)
}

private class ChunkedOutputStream(private val target: OutputStream) : OutputStream() {
    private val buf = ByteArray(CHUNK_SIZE)
    private var count = 0

    override fun write(b: Int) {
        buf[count++] = b.toByte()
        if (count == buf.size) flushChunk()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var offset = off
        var remaining = len
        while (remaining > 0) {
            val toCopy = minOf(buf.size - count, remaining)
            System.arraycopy(b, offset, buf, count, toCopy)
            count += toCopy
            offset += toCopy
            remaining -= toCopy
            if (count == buf.size) flushChunk()
        }
    }

    override fun flush() {
        flushChunk()
        target.flush()
    }

    fun finish() {
        flushChunk()
        target.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
        target.flush()
    }

    private fun flushChunk() {
        if (count == 0) return
        target.write("${Integer.toHexString(count)}\r\n".toByteArray(Charsets.US_ASCII))
        target.write(buf, 0, count)
        target.write("\r\n".toByteArray(Charsets.US_ASCII))
        count = 0
    }

    companion object {
        private const val CHUNK_SIZE = 8192
    }
}
