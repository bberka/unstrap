package org.openstrap.app.lan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.BatteryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/** Platform signals the LAN server policy checks. */
data class LanNetworkState(
    val onWifi: Boolean,
    val charging: Boolean,
    val hostAddress: String?,
)

/**
 * Android platform boundary for the LAN server: Wi-Fi state, charging state, local LAN IPv4 address, and mDNS
 * (`NsdManager`) registration. Replaced by a deterministic fake in unit tests.
 */
interface LanEnvironment {
    val state: StateFlow<LanNetworkState>
    fun setMonitoring(enabled: Boolean) {}
    fun registerMdns(port: Int, fingerprintPrefix: String): Boolean
    fun unregisterMdns()
}

/** Real Android implementation of [LanEnvironment]. */
class AndroidLanEnvironment(
    private val context: Context,
    private val log: (String) -> Unit = {},
) : LanEnvironment {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val nsd = context.getSystemService(NsdManager::class.java)

    private val _state = MutableStateFlow(snapshot())
    override val state: StateFlow<LanNetworkState> = _state.asStateFlow()

    @Volatile private var registeredListener: NsdManager.RegistrationListener? = null
    @Volatile private var monitoring: Boolean = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) = refresh()
    }

    @Synchronized
    override fun setMonitoring(enabled: Boolean) {
        if (enabled == monitoring) return
        monitoring = enabled
        if (enabled) {
            refresh()
            runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            runCatching { context.registerReceiver(powerReceiver, filter) }
        } else {
            runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
            runCatching { context.unregisterReceiver(powerReceiver) }
        }
    }

    fun refresh() {
        _state.value = snapshot()
    }

    private fun snapshot(): LanNetworkState = LanNetworkState(
        onWifi = isOnWifi(),
        charging = isCharging(),
        hostAddress = localIpv4Address(),
    )

    private fun isOnWifi(): Boolean = connectivity?.activeNetwork
        ?.let { connectivity.getNetworkCapabilities(it) }
        ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

    private fun isCharging(): Boolean {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return plugged != 0
    }

    private fun localIpv4Address(): String? = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val candidates = interfaces
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        candidates.firstOrNull { it.isSiteLocalAddress }?.hostAddress ?: candidates.firstOrNull()?.hostAddress
    }.getOrNull()

    override fun registerMdns(port: Int, fingerprintPrefix: String): Boolean {
        unregisterMdns()
        val manager = nsd ?: return false
        val info = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("v", "1")
            setAttribute("fp", fingerprintPrefix)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                log("lan mdns registered: ${serviceInfo.serviceName} on $port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                log("lan mdns registration failed: $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                log("lan mdns unregistered")
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                log("lan mdns unregistration failed: $errorCode")
            }
        }
        return runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            registeredListener = listener
            true
        }.getOrElse {
            log("lan mdns register error: $it")
            false
        }
    }

    override fun unregisterMdns() {
        val listener = registeredListener ?: return
        registeredListener = null
        runCatching { nsd?.unregisterService(listener) }
    }

    companion object {
        const val SERVICE_NAME = "unstrap"
        const val SERVICE_TYPE = "_unstrap._tcp."
    }
}
