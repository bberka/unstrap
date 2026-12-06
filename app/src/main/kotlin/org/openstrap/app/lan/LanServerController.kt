package org.openstrap.app.lan

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.openstrap.app.data.catching
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.settings.LanServerConfig
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.StrapController
import org.openstrap.app.export.CsvExporter
import org.openstrap.app.export.SettingsBackup
import java.net.InetAddress
import java.net.URLEncoder

/** Pause reason when the LAN server is enabled in settings but a policy currently holds it off. */
enum class LanPauseReason {
    NOT_ON_WIFI,
    NOT_CHARGING,
}

/** Observable state of the LAN server for settings UI and diagnostics. */
sealed interface LanServerState {
    data object Off : LanServerState
    data class Paused(val reason: LanPauseReason) : LanServerState
    data class Running(
        val port: Int,
        val hostAddress: String?,
        val fingerprintSha256: String,
        val formattedFingerprint: String,
        val activeClients: Int,
        val mdnsActive: Boolean,
    ) : LanServerState
    data class Error(val message: String) : LanServerState
}

/** Optional runtime configuration for [LanServerController]. */
data class LanControllerOptions(
    val bindAddress: InetAddress? = null,
    val nowEpochSeconds: () -> Long = { System.currentTimeMillis() / MILLIS_PER_SECOND },
    val keepaliveIntervalMs: Long = LanServerOptions.DEFAULT_KEEPALIVE_MS,
    val log: (String) -> Unit = {},
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        private const val MILLIS_PER_SECOND = 1000L
    }
}

/**
 * Reconciles [SettingsStore.lanServer] and [LanEnvironment.state] with a single [LanServer] instance: starts/stops the
 * TLS listener, registers/unregisters mDNS, disconnects clients immediately on token rotation, and publishes
 * [LanServerState].
 */
class LanServerController(
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val strap: StrapController,
    private val dao: HealthDao,
    private val exporter: CsvExporter,
    private val environment: LanEnvironment,
    private val tlsProvider: () -> LanTlsIdentity,
    private val options: LanControllerOptions = LanControllerOptions(),
) {
    private val _state = MutableStateFlow<LanServerState>(LanServerState.Off)
    val state: StateFlow<LanServerState> = _state.asStateFlow()

    @Volatile private var currentConfig = LanServerConfig()
    @Volatile private var tls: LanTlsIdentity? = null
    @Volatile private var server: LanServer? = null
    @Volatile private var activePort: Int = 0
    @Volatile private var mdnsActive: Boolean = false
    @Volatile private var lastToken: String = ""

    private var reconcileJob: Job? = null
    private var clientsJob: Job? = null

    /** Starts watching settings and network/power policy. Safe to call once at app startup. */
    fun start() {
        if (reconcileJob != null) return
        reconcileJob = scope.launch {
            combine(settings.lanServer, environment.state) { cfg, net -> cfg to net }
                .collectLatest { (cfg, net) ->
                    reconcile(cfg, net)
                }
        }
    }

    /** Stops the server, unregisters mDNS, and cancels reconciliation. */
    fun stop() {
        reconcileJob?.cancel()
        reconcileJob = null
        stopServer()
        environment.setMonitoring(false)
        _state.value = LanServerState.Off
    }

    /**
     * Rotates the bearer token in [SettingsStore] and immediately drops all active client connections so previously
     * paired clients cannot stay connected on an old SSE stream.
     */
    suspend fun rotateToken(): String {
        val fresh = settings.rotateLanServerToken()
        server?.disconnectAllClients()
        return fresh
    }

    private suspend fun reconcile(config: LanServerConfig, net: LanNetworkState) {
        environment.setMonitoring(config.enabled)
        val tokenChanged = lastToken.isNotEmpty() && lastToken != config.token
        lastToken = config.token
        currentConfig = config

        val stoppedState = stoppedStateFor(config, net)
        if (stoppedState != null) {
            stopServer()
            _state.value = stoppedState
            return
        }
        if (tokenChanged) server?.disconnectAllClients()
        _state.value = ensureRunning(config, net)
    }

    private fun stoppedStateFor(config: LanServerConfig, net: LanNetworkState): LanServerState? = when {
        !config.enabled -> LanServerState.Off
        config.wifiOnly && !net.onWifi -> LanServerState.Paused(LanPauseReason.NOT_ON_WIFI)
        config.chargingOnly && !net.charging -> LanServerState.Paused(LanPauseReason.NOT_CHARGING)
        else -> null
    }

    private suspend fun ensureRunning(config: LanServerConfig, net: LanNetworkState): LanServerState {
        val identity = catching { tls ?: tlsProvider().also { tls = it } }.getOrElse { e ->
            options.log("lan tls setup failed: $e")
            stopServer()
            return LanServerState.Error(e.message ?: "TLS error")
        }

        val needsRestart = server == null || server?.isRunning != true || activePort != config.port
        val startError = if (needsRestart) startServer(config, identity) else null
        return if (startError != null) {
            startError
        } else {
            val boundPort = server?.boundPort ?: config.port
            syncMdns(config.mdnsEnabled, boundPort, identity.fingerprintSha256)
            LanServerState.Running(
                port = boundPort,
                hostAddress = net.hostAddress,
                fingerprintSha256 = identity.fingerprintSha256,
                formattedFingerprint = identity.formattedFingerprint,
                activeClients = server?.activeClients?.value ?: 0,
                mdnsActive = mdnsActive,
            )
        }
    }

    private suspend fun startServer(config: LanServerConfig, identity: LanTlsIdentity): LanServerState.Error? {
        stopServer()
        val instance = LanServer(
            strap = strap,
            dao = dao,
            exporter = exporter,
            tls = identity,
            tokenProvider = { currentConfig.token },
            allowLiveHeartRateProvider = { currentConfig.allowLiveHeartRate },
            options = LanServerOptions(
                settingsBackupJson = { SettingsBackup.toJson(settings.backupValues(SettingsBackup::carries)) },
                nowEpochSeconds = options.nowEpochSeconds,
                keepaliveIntervalMs = options.keepaliveIntervalMs,
                log = options.log,
                ioDispatcher = options.ioDispatcher,
            ),
        )
        val failure = catching { instance.start(config.port, options.bindAddress) }.exceptionOrNull()
        if (failure != null) {
            options.log("lan server start failed on port ${config.port}: $failure")
            return LanServerState.Error(failure.message ?: "Could not bind port ${config.port}")
        }
        server = instance
        activePort = config.port
        clientsJob?.cancel()
        clientsJob = scope.launch {
            instance.activeClients.collect { count ->
                val current = _state.value
                if (current is LanServerState.Running) {
                    _state.value = current.copy(activeClients = count)
                }
            }
        }
        return null
    }

    private fun syncMdns(enabled: Boolean, port: Int, fingerprint: String) {
        if (enabled && !mdnsActive) {
            mdnsActive = environment.registerMdns(port, fingerprint.take(MDNS_FP_PREFIX_LEN))
        } else if (!enabled && mdnsActive) {
            environment.unregisterMdns()
            mdnsActive = false
        }
    }

    private fun stopServer() {
        clientsJob?.cancel()
        clientsJob = null
        if (mdnsActive) {
            environment.unregisterMdns()
            mdnsActive = false
        }
        server?.stop()
        server = null
        activePort = 0
    }

    companion object {
        private const val MDNS_FP_PREFIX_LEN = 16

        /** Builds the QR pairing URI for local clients. */
        fun pairingUri(host: String, port: Int, token: String, fingerprintSha256: String): String {
            val encHost = URLEncoder.encode(host, "UTF-8")
            val encToken = URLEncoder.encode(token, "UTF-8")
            val encFp = URLEncoder.encode(fingerprintSha256, "UTF-8")
            return "unstrap://lan?host=$encHost&port=$port&token=$encToken&fp=$encFp"
        }
    }
}
