package com.horizon.browser.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of the device's default network state.
 */
data class NetworkState(
    val isConnected: Boolean = false,
    val isValidated: Boolean = false,
    val isMetered: Boolean = true,
    val downstreamKbps: Int = 0,
    val transportLabel: String = "Offline",
)

/**
 * Monitors the default Android network via [ConnectivityManager.registerDefaultNetworkCallback]
 * and exposes updates as a [StateFlow] of [NetworkState].
 *
 * Safe to construct and call [start]/[stop] repeatedly even if [ConnectivityManager] is unavailable.
 */
class NetworkMonitor(context: Context) {

    private val connectivityManager: ConnectivityManager? =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _state = MutableStateFlow(readCurrentState())
    val state: StateFlow<NetworkState> = _state.asStateFlow()

    @Volatile
    private var isRegistered: Boolean = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateFromNetwork(network)
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) {
            _state.value = mapCapabilities(networkCapabilities)
        }

        override fun onLost(network: Network) {
            _state.value = readCurrentState()
        }

        override fun onUnavailable() {
            _state.value = NetworkState()
        }
    }

    @Synchronized
    fun start() {
        val cm = connectivityManager ?: run {
            _state.value = NetworkState()
            return
        }
        _state.value = readCurrentState()
        if (isRegistered) return
        try {
            cm.registerDefaultNetworkCallback(callback)
            isRegistered = true
        } catch (_: SecurityException) {
            isRegistered = false
        } catch (_: RuntimeException) {
            isRegistered = false
        }
    }

    @Synchronized
    fun stop() {
        val cm = connectivityManager ?: return
        if (!isRegistered) return
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // Already unregistered by the platform.
        } catch (_: RuntimeException) {
            // Ignore teardown races on some vendor ROMs.
        } finally {
            isRegistered = false
        }
    }

    private fun updateFromNetwork(network: Network) {
        val cm = connectivityManager ?: return
        val caps = try {
            cm.getNetworkCapabilities(network)
        } catch (_: SecurityException) {
            null
        }
        _state.value = if (caps != null) {
            mapCapabilities(caps)
        } else {
            NetworkState(
                isConnected = true,
                isValidated = false,
                isMetered = cm.isActiveNetworkMetered,
                downstreamKbps = 0,
                transportLabel = "Connected",
            )
        }
    }

    private fun readCurrentState(): NetworkState {
        val cm = connectivityManager ?: return NetworkState()
        return try {
            val activeNetwork = cm.activeNetwork ?: return NetworkState()
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkState(
                isConnected = true,
                isValidated = false,
                isMetered = cm.isActiveNetworkMetered,
                downstreamKbps = 0,
                transportLabel = "Connected",
            )
            mapCapabilities(caps)
        } catch (_: SecurityException) {
            NetworkState()
        }
    }

    private fun mapCapabilities(caps: NetworkCapabilities): NetworkState {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val downstreamKbps = caps.linkDownstreamBandwidthKbps.coerceAtLeast(0)
        val transportLabel = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
            hasInternet -> "Connected"
            else -> "Offline"
        }
        return NetworkState(
            isConnected = hasInternet,
            isValidated = isValidated,
            isMetered = isMetered,
            downstreamKbps = downstreamKbps,
            transportLabel = transportLabel,
        )
    }
}
