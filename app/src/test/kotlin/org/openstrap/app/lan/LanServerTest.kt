package org.openstrap.app.lan

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.HealthAlertRow
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.db.WearEventRow
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.StrapCommandException
import org.openstrap.app.device.StrapController
import org.openstrap.app.device.StrapInfo
import org.openstrap.app.device.SyncRecord
import org.openstrap.app.device.SyncSkip
import org.openstrap.app.device.SyncState
import org.openstrap.app.export.CsvExporter
import org.openstrap.protocol.services.Alarm
import org.openstrap.protocol.services.AlarmCapabilities
import org.openstrap.protocol.services.Setting
import org.openstrap.protocol.services.SettingsGroup
import org.openstrap.protocol.services.SportSession
import org.openstrap.protocol.services.StepTotals
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * End-to-end tests over the primary loopback HTTPS seam (`127.0.0.1:0` <-> [LanServer] / [LanServerController]), wired
 * to an in-memory [OpenStrapDatabase], real [CsvExporter], real [SettingsStore], and a fake [LanEnvironment].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanServerTest {
    private lateinit var db: OpenStrapDatabase
    private lateinit var exporter: CsvExporter
    private lateinit var strap: TestStrap
    private lateinit var tls: LanTlsIdentity
    private lateinit var tempDir: File
    private lateinit var testScope: CoroutineScope

    private var nowEpoch = 1_750_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OpenStrapDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        exporter = CsvExporter(db.healthDao())
        strap = TestStrap()
        tls = LanTls.createEphemeral()
        tempDir = File(context.cacheDir, "lan-test-${System.nanoTime()}").apply { mkdirs() }
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun `TLS handshake verifies pinned fingerprint and enforces bearer auth and HTTP methods`() {
        val token = "secret-test-token-1234"
        val server = startLoopbackServer(token = token)
        try {
            val noAuth = request(server.boundPort, "/v1/status", token = null)
            assertEquals(401, noAuth.code)
            assertEquals(tls.fingerprintSha256, noAuth.peerFingerprint)

            val wrongAuth = request(server.boundPort, "/v1/status", token = "wrong-token")
            assertEquals(401, wrongAuth.code)

            val postResp = request(server.boundPort, "/v1/status", token = token, method = "POST")
            assertEquals(405, postResp.code)

            val missing = request(server.boundPort, "/v1/nope", token = token)
            assertEquals(404, missing.code)

            strap.connection.value = ConnectionState.Connected(batteryPercent = 82, firmware = "3.25.0.3", charging = true)
            strap.syncRecord.value = SyncRecord(lastSuccess = 1_749_999_000L)
            val ok = request(server.boundPort, "/v1/status", token = token)
            assertEquals(200, ok.code)
            val json = JSONObject(ok.body)
            assertEquals(1, json.getInt("apiVersion"))
            assertEquals(nowEpoch, json.getLong("serverTime"))
            assertEquals("connected", json.getJSONObject("connection").getString("state"))
            assertEquals(82, json.getJSONObject("connection").getInt("batteryPercent"))
            assertTrue(json.getJSONObject("connection").getBoolean("charging"))
            assertEquals(1_749_999_000L, json.getJSONObject("sync").getLong("lastSuccess"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `SSE events stream delivers snapshot and live connection, syncEnded, steps, wearState, and healthAlert`() {
        val token = "events-token"
        val server = startLoopbackServer(token = token)
        try {
            val conn = openHttps(server.boundPort, "/v1/events", token)
            assertEquals(200, conn.responseCode)
            assertTrue(conn.contentType.startsWith("text/event-stream"))

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val snapshot = readNextEvent(reader)
                assertEquals("snapshot", snapshot.first)
                assertEquals("disconnected", JSONObject(snapshot.second).getJSONObject("connection").getString("state"))

                strap.connection.value = ConnectionState.Connected(batteryPercent = 75, firmware = "3.25", charging = false)
                val connEv = readNextEvent(reader)
                assertEquals("connection", connEv.first)
                assertEquals(75, JSONObject(connEv.second).getInt("batteryPercent"))

                strap.synced.tryEmit(Unit)
                val syncEv = readNextEvent(reader)
                assertEquals("syncEnded", syncEv.first)
                assertEquals(nowEpoch, JSONObject(syncEv.second).getLong("at"))

                strap.todaySteps.value = StepTotals(steps = 4321, distanceMeters = 3100, calories = 180)
                val stepsEv = readNextEvent(reader)
                assertEquals("todaySteps", stepsEv.first)
                assertEquals(4321, JSONObject(stepsEv.second).getInt("steps"))

                strap.wearState.value = WearEventRow(timestamp = nowEpoch, worn = true)
                val wearEv = readNextEvent(reader)
                assertEquals("wearState", wearEv.first)
                assertTrue(JSONObject(wearEv.second).getBoolean("worn"))

                strap.alerts.tryEmit(HealthAlertRow(timestamp = nowEpoch, type = 1, value = 165))
                val alertEv = readNextEvent(reader)
                assertEquals("healthAlert", alertEv.first)
                assertEquals(165L, JSONObject(alertEv.second).getLong("value"))
            }
            conn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun `live heart rate endpoint enforces opt-in and toggles strap live HR only while subscribed`() {
        val token = "hr-token"
        var allowLiveHr = false
        val server = startLoopbackServer(token = token, allowLiveHr = { allowLiveHr })
        try {
            val forbidden = request(server.boundPort, "/v1/events/heart-rate", token = token)
            assertEquals(403, forbidden.code)
            assertTrue(strap.lanHrTransitions.isEmpty())

            allowLiveHr = true
            val conn = openHttps(server.boundPort, "/v1/events/heart-rate", token)
            assertEquals(200, conn.responseCode)

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                waitUntil { strap.lanHrTransitions.lastOrNull() == true }
                nowEpoch += 1
                strap.readings.tryEmit(72)
                val ev1 = readNextEvent(reader)
                assertEquals("heartRate", ev1.first)
                assertEquals(72, JSONObject(ev1.second).getInt("bpm"))

                nowEpoch += 1
                strap.readings.tryEmit(74)
                val ev2 = readNextEvent(reader)
                assertEquals("heartRate", ev2.first)
                assertEquals(74, JSONObject(ev2.second).getInt("bpm"))
            }
            conn.disconnect()
            waitUntil { strap.lanHrTransitions == listOf(true, false) }
            assertEquals(listOf(true, false), strap.lanHrTransitions)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `backup zip and incremental sync changes serve real Room records with canonical columns`() = runBlocking {
        val token = "sync-token"
        db.healthDao().insertHeartRate(
            listOf(
                HeartRateSample(timestamp = 1_750_000_000L, bpm = 60),
                HeartRateSample(timestamp = 1_750_000_120L, bpm = 64),
                HeartRateSample(timestamp = 1_750_000_240L, bpm = 68),
            ),
        )
        nowEpoch = 1_750_000_300L
        val server = startLoopbackServer(token = token)
        try {
            // 1. Full backup.zip
            val zipConn = openHttps(server.boundPort, "/v1/backup.zip", token)
            assertEquals(200, zipConn.responseCode)
            val entries = LinkedHashMap<String, String>()
            ZipInputStream(zipConn.inputStream).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                }
            }
            zipConn.disconnect()
            assertTrue("heart_rate.csv" in entries)
            assertTrue(entries.getValue("heart_rate.csv").contains("1750000120,64"))

            // 2. Incremental changes since 1_750_000_100
            val changes = request(server.boundPort, "/v1/sync/changes?since=1750000100", token = token)
            assertEquals(200, changes.code)
            val json = JSONObject(changes.body)
            assertEquals(1_750_000_100L, json.getLong("since"))
            assertEquals(1_750_000_300L, json.getLong("nextSince"))
            assertFalse(json.getBoolean("hasMore"))
            val hr = json.getJSONObject("tables").getJSONObject("heart_rate")
            val cols = (0 until hr.getJSONArray("columns").length()).map { hr.getJSONArray("columns").getString(it) }
            assertEquals(listOf("time", "epoch", "bpm", "source"), cols)
            assertEquals(2, hr.getJSONArray("rows").length())
            assertEquals(64, hr.getJSONArray("rows").getJSONArray(0).getInt(2))
            assertEquals(68, hr.getJSONArray("rows").getJSONArray(1).getInt(2))

            // 3. Invalid since rejected
            val bad = request(server.boundPort, "/v1/sync/changes?since=abc", token = token)
            assertEquals(400, bad.code)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `controller enforces default-off, Wi-Fi and charging policies, mDNS toggle, and token rotation`() = runBlocking {
        val dataStore = PreferenceDataStoreFactory.create(scope = testScope) {
            File(tempDir, "settings.preferences_pb")
        }
        val settings = SettingsStore.of(dataStore)
        val env = FakeLanEnvironment(LanNetworkState(onWifi = true, charging = false, hostAddress = "127.0.0.1"))
        val controller = LanServerController(
            scope = testScope,
            settings = settings,
            strap = strap,
            dao = db.healthDao(),
            exporter = exporter,
            environment = env,
            tlsProvider = { tls },
            options = LanControllerOptions(
                bindAddress = InetAddress.getByName("127.0.0.1"),
                nowEpochSeconds = { nowEpoch },
            ),
        )
        controller.start()
        try {
            // Disabled by default
            assertEquals(LanServerState.Off, controller.state.value)
            assertFalse(env.monitoringActive)

            // Enable -> binds on configured port (pick an available high port)
            val testPort = 18_443
            settings.setLanServerPort(testPort)
            settings.setLanServerEnabled(true)
            waitUntil { controller.state.value is LanServerState.Running }
            assertTrue(env.monitoringActive)
            val running = controller.state.value as LanServerState.Running
            assertEquals(testPort, running.port)
            assertFalse(running.mdnsActive)

            val firstToken = settings.lanServer.first().token
            assertTrue(firstToken.isNotEmpty())
            assertEquals(200, request(running.port, "/v1/status", token = firstToken).code)

            // Enable mDNS
            settings.setLanServerMdnsEnabled(true)
            waitUntil { (controller.state.value as? LanServerState.Running)?.mdnsActive == true }
            assertEquals(1, env.mdnsRegistrations)

            // Rotate token invalidates old token and activates new token
            val newToken = controller.rotateToken()
            assertNotEquals(firstToken, newToken)
            waitUntil { request(running.port, "/v1/status", token = newToken).code == 200 }
            assertEquals(401, request(running.port, "/v1/status", token = firstToken).code)

            // Wi-Fi drops -> paused & mDNS unregistered
            env.setState(LanNetworkState(onWifi = false, charging = false, hostAddress = null))
            waitUntil { controller.state.value == LanServerState.Paused(LanPauseReason.NOT_ON_WIFI) }
            assertEquals(1, env.mdnsUnregistrations)

            // Wi-Fi returns + charging-only enabled while unplugged -> paused on NOT_CHARGING
            env.setState(LanNetworkState(onWifi = true, charging = false, hostAddress = "127.0.0.1"))
            settings.setLanServerChargingOnly(true)
            waitUntil { controller.state.value == LanServerState.Paused(LanPauseReason.NOT_CHARGING) }

            // Plugged in -> resumes running
            env.setState(LanNetworkState(onWifi = true, charging = true, hostAddress = "127.0.0.1"))
            waitUntil { controller.state.value is LanServerState.Running }

            // Disable -> stops cleanly
            settings.setLanServerEnabled(false)
            waitUntil { controller.state.value == LanServerState.Off }
            assertFalse(env.monitoringActive)
        } finally {
            controller.stop()
        }
    }

    @Test
    fun `QR pairing encoder produces a valid square matrix for a full pairing URI`() {
        val uri = LanServerController.pairingUri(
            host = "192.168.1.42",
            port = 8443,
            token = "0123456789abcdef0123456789abcdef0123456789abcdef",
            fingerprintSha256 = tls.fingerprintSha256,
        )
        val matrix = LanQr.encode(uri)
        assertNotNull(matrix)
        matrix!!
        assertTrue(matrix.size >= 21)
        // Top-left finder pattern center (3, 3) is always dark; separator (7, 0) is always light.
        assertTrue(matrix[3, 3])
        assertFalse(matrix[7, 0])
    }

    @Test
    fun `a socket closed before the reply is written is logged, not thrown`() {
        val log = CopyOnWriteArrayList<String>()
        lateinit var server: LanServer
        server = LanServer(
            strap = strap,
            dao = db.healthDao(),
            exporter = exporter,
            tls = tls,
            // Asked between reading the request and writing the reply, so the write meets a closed socket.
            tokenProvider = { server.disconnectAllClients().let { "token" } },
            allowLiveHeartRateProvider = { false },
            options = LanServerOptions(log = { log.add(it) }),
        )
        server.start(port = 0, bindAddress = InetAddress.getByName("127.0.0.1"))
        try {
            runCatching { request(server.boundPort, "/v1/status", token = "token") }
            waitUntil { log.any { it.startsWith("lan client dropped") } }
        } finally {
            server.stop()
        }
    }

    @Test
    fun `plain HTTP probe does not crash the server and subsequent HTTPS requests succeed`() {
        val token = "probe-token"
        val log = CopyOnWriteArrayList<String>()
        val server = LanServer(
            strap = strap,
            dao = db.healthDao(),
            exporter = exporter,
            tls = tls,
            tokenProvider = { token },
            allowLiveHeartRateProvider = { false },
            options = LanServerOptions(nowEpochSeconds = { nowEpoch }, log = { log.add(it) }),
        )
        server.start(port = 0, bindAddress = InetAddress.getByName("127.0.0.1"))
        try {
            // Send plain HTTP over a raw TCP socket to the TLS listener.
            Socket("127.0.0.1", server.boundPort).use { raw ->
                raw.soTimeout = 2000
                raw.getOutputStream().write("GET /v1/status HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(Charsets.US_ASCII))
                raw.getOutputStream().flush()
                runCatching { raw.getInputStream().read() }
            }
            waitUntil { log.any { it.startsWith("lan client dropped") } }

            // Server must still be alive and serving valid HTTPS requests.
            val ok = request(server.boundPort, "/v1/status", token = token)
            assertEquals(200, ok.code)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `disabling live heart rate mid-stream closes the stream and releases the strap immediately`() {
        val token = "hr-toggle-token"
        var allowLiveHr = true
        val server = LanServer(
            strap = strap,
            dao = db.healthDao(),
            exporter = exporter,
            tls = tls,
            tokenProvider = { token },
            allowLiveHeartRateProvider = { allowLiveHr },
            options = LanServerOptions(
                nowEpochSeconds = { nowEpoch },
                keepaliveIntervalMs = 50L,
            ),
        )
        server.start(port = 0, bindAddress = InetAddress.getByName("127.0.0.1"))
        try {
            val conn = openHttps(server.boundPort, "/v1/events/heart-rate", token)
            assertEquals(200, conn.responseCode)
            try {
                waitUntil { strap.lanHrTransitions == listOf(true) }

                // Toggle live HR off while the client still holds the socket open.
                allowLiveHr = false
                waitUntil { strap.lanHrTransitions == listOf(true, false) }
                assertEquals(listOf(true, false), strap.lanHrTransitions)
            } finally {
                conn.disconnect()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun `sync changes pagination advances nextSince to page max timestamp without duplicating boundary rows`() = runBlocking {
        val token = "page-token"
        db.healthDao().insertHeartRate(
            listOf(
                HeartRateSample(timestamp = 1_750_000_100L, bpm = 60),
                HeartRateSample(timestamp = 1_750_000_200L, bpm = 64),
                HeartRateSample(timestamp = 1_750_000_300L, bpm = 68),
            ),
        )
        nowEpoch = 1_750_000_500L
        val server = startLoopbackServer(token = token)
        try {
            val page1 = JSONObject(request(server.boundPort, "/v1/sync/changes?since=0&limit=2", token = token).body)
            assertTrue(page1.getBoolean("hasMore"))
            assertEquals(2, page1.getInt("rowCount"))
            assertEquals(1_750_000_200L, page1.getLong("nextSince"))
            val rows1 = page1.getJSONObject("tables").getJSONObject("heart_rate").getJSONArray("rows")
            assertEquals(2, rows1.length())
            assertEquals(60, rows1.getJSONArray(0).getInt(2))
            assertEquals(64, rows1.getJSONArray(1).getInt(2))

            // Next page starts strictly after nextSince (exclusive), so timestamp 1_750_000_200 is not duplicated.
            val nextSince = page1.getLong("nextSince")
            val page2 = JSONObject(request(server.boundPort, "/v1/sync/changes?since=$nextSince&limit=2", token = token).body)
            assertFalse(page2.getBoolean("hasMore"))
            assertEquals(1, page2.getInt("rowCount"))
            assertEquals(nowEpoch, page2.getLong("nextSince"))
            val rows2 = page2.getJSONObject("tables").getJSONObject("heart_rate").getJSONArray("rows")
            assertEquals(1, rows2.length())
            assertEquals(68, rows2.getJSONArray(0).getInt(2))
        } finally {
            server.stop()
        }
    }

    private fun startLoopbackServer(
        token: String,
        allowLiveHr: () -> Boolean = { false },
    ): LanServer = LanServer(
        strap = strap,
        dao = db.healthDao(),
        exporter = exporter,
        tls = tls,
        tokenProvider = { token },
        allowLiveHeartRateProvider = allowLiveHr,
        options = LanServerOptions(
            nowEpochSeconds = { nowEpoch },
            keepaliveIntervalMs = 60_000L,
        ),
    ).apply {
        start(port = 0, bindAddress = InetAddress.getByName("127.0.0.1"))
    }

    private data class HttpResult(val code: Int, val body: String, val peerFingerprint: String?)

    private fun request(port: Int, path: String, token: String?, method: String = "GET"): HttpResult {
        val conn = openHttps(port, path, token, method)
        return try {
            val code = conn.responseCode
            val peer = runCatching { conn.serverCertificates.firstOrNull() as? X509Certificate }.getOrNull()?.let(LanTls::sha256Hex)
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResult(code, body, peer)
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttps(port: Int, path: String, token: String?, method: String = "GET"): HttpsURLConnection {
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            },
        )
        val sc = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        val conn = (URL("https://127.0.0.1:$port$path").openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = sc.socketFactory
            setHostnameVerifier { _, _ -> true }
            requestMethod = method
            connectTimeout = 3000
            readTimeout = 3000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        conn.connect()
        return conn
    }

    private fun readNextEvent(reader: BufferedReader): Pair<String, String> {
        var event = ""
        val data = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: error("EOF before SSE event")
            if (line.isEmpty()) {
                if (event.isNotEmpty() || data.isNotEmpty()) return event to data.toString()
                continue
            }
            if (line.startsWith(":")) continue
            if (line.startsWith("event:")) event = line.removePrefix("event:").trim()
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").trim())
            }
        }
    }

    private fun waitUntil(timeoutMs: Long = 15_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }

    private class FakeLanEnvironment(initial: LanNetworkState) : LanEnvironment {
        private val _state = MutableStateFlow(initial)
        override val state: StateFlow<LanNetworkState> = _state.asStateFlow()
        var monitoringActive = false
            private set
        var mdnsRegistrations = 0
        var mdnsUnregistrations = 0

        fun setState(next: LanNetworkState) {
            _state.value = next
        }

        override fun setMonitoring(enabled: Boolean) {
            monitoringActive = enabled
        }

        override fun registerMdns(port: Int, fingerprintPrefix: String): Boolean {
            mdnsRegistrations++
            return true
        }

        override fun unregisterMdns() {
            mdnsUnregistrations++
        }
    }

    private class TestStrap : StrapController {
        override val connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        override val sync = MutableStateFlow<SyncState>(SyncState.Idle)
        override val syncSkipped = MutableSharedFlow<SyncSkip>(extraBufferCapacity = 8)
        override val syncRecord = MutableStateFlow(SyncRecord())
        val synced = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        override val syncEnded: SharedFlow<Unit> = synced
        override val liveHeartRate = MutableStateFlow<Int?>(null)
        val readings = MutableSharedFlow<Int>(extraBufferCapacity = 64)
        override val heartRateReadings: SharedFlow<Int> = readings
        override val todaySteps = MutableStateFlow<StepTotals?>(null)
        override val wearState = MutableStateFlow<WearEventRow?>(null)
        val alerts = MutableSharedFlow<HealthAlertRow>(extraBufferCapacity = 16)
        override val healthAlerts: SharedFlow<HealthAlertRow> = alerts
        override val info = MutableStateFlow<StrapInfo?>(null)
        override val firmwareUpdating = MutableStateFlow(false)
        override val log = MutableStateFlow<List<String>>(emptyList())
        override val alarmsChanged = MutableSharedFlow<Unit>()
        override val settingsChanged = MutableSharedFlow<SettingsGroup>()
        override val sportSessionPushes = MutableSharedFlow<SportSession.Push>()
        override val findingStrap = MutableStateFlow(false)

        val lanHrTransitions = CopyOnWriteArrayList<Boolean>()

        override fun connect() = Unit
        override fun autoConnect() = Unit
        override fun backgroundConnect() = Unit
        override fun disconnect() = Unit
        override fun syncNow() = Unit
        override fun setAppVisible(visible: Boolean) = Unit
        override fun setWorkoutActive(active: Boolean) = Unit
        override fun showLiveHeartRate(key: Any, shown: Boolean) = Unit
        override fun setLanLiveHeartRateActive(active: Boolean) {
            lanHrTransitions.add(active)
        }
        override suspend fun checkCanRestart() = Unit
        override suspend fun installFirmware(file: ByteArray, type: Int, onProgress: (org.openstrap.protocol.firmware.DfuProgress) -> Unit) = Unit
        override suspend fun readAlarms(): Pair<AlarmCapabilities, List<Alarm>> = throw StrapCommandException("not connected")
        override suspend fun saveAlarm(alarm: Alarm, isNew: Boolean) = Unit
        override suspend fun deleteAlarm(index: Int) = Unit
        override suspend fun clearAlarms() = Unit
        override suspend fun readHealthSettings(): SettingsGroup = throw StrapCommandException("not connected")
        override suspend fun writeHealthSettings(version: Int, settings: List<Setting>) = Unit
        override suspend fun restartStrap() = Unit
        override suspend fun buzz(pattern: List<Int>) = Unit
        override suspend fun sportSession(state: SportSession.State, sportType: Int, startTime: Long, elapsedSeconds: Long, reconnect: Boolean) = Unit
        override suspend fun sportSessionKeepAlive() = Unit
        override suspend fun startCallBuzz(style: CallBuzz) = Unit
        override suspend fun stopCallBuzz() = Unit
        override suspend fun findStrap() = Unit
        override suspend fun stopFindingStrap() = Unit
    }
}
