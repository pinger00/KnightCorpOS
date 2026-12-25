package com.castla.mirror.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

sealed class NetworkState {
    object Disconnected : NetworkState()
    data class Connected(val ip: String) : NetworkState()
}

class NetworkMonitor(private val context: Context) {

    companion object {
        private const val TAG = "NetworkMonitor"
        // Android/Huawei LAN interface names; rmnet/ccmni and tun/wg are not LAN.
        private val LAN_INTERFACE = Regex("^(?:wlan|swlan|ap|softap|wifi|eth|usb|rndis)\\d+(?:\\.\\d+)?$|^p2p(?:\\d+|-wlan\\d+-\\d+)$")
    }

    private val _state = MutableStateFlow<NetworkState>(NetworkState.Disconnected)
    val state: StateFlow<NetworkState> = _state

    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshNetworkState()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            refreshNetworkState()
        }

        override fun onLost(network: Network) {
            // A cellular/VPN callback must not hide an existing Wi-Fi or hotspot.
            refreshNetworkState()
        }
    }

    fun startMonitoring() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .build()
        connectivityManager.registerNetworkCallback(request, networkCallback)

        // Set initial state — also covers hotspot mode where callback may not fire
        refreshNetworkState()
    }

    private fun refreshNetworkState() {
        val ip = getDeviceIp()
        _state.value = if (ip == "0.0.0.0") NetworkState.Disconnected else NetworkState.Connected(ip)
        Log.i(TAG, "Local network: $ip")
    }

    fun stopMonitoring() {
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
    }

    internal fun getDeviceIp(privateOnly: Boolean = false): String {
        try {
            val allInterfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return "0.0.0.0"

            // Log ALL interfaces for debugging
            for (iface in allInterfaces) {
                if (privateOnly || !iface.isUp) continue
                val addrs = iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .map { it.hostAddress }
                if (addrs.isNotEmpty()) {
                    Log.i(TAG, "Interface: ${iface.name} IPs: $addrs loopback=${iface.isLoopback}")
                }
            }

            // Collect all candidate IPs with their priority
            data class Candidate(val ip: String, val iface: String, val priority: Int)
            val candidates = mutableListOf<Candidate>()

            for (iface in allInterfaces) {
                if (iface.isLoopback || !iface.isUp) continue
                val name = iface.name.lowercase()
                if (!LAN_INTERFACE.matches(name)) continue

                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && !address.isLoopbackAddress &&
                        (!privateOnly || address.isSiteLocalAddress)) {
                        val ip = address.hostAddress ?: continue

                        val priority = when {
                            // Hotspot gateway IPs — highest priority (reachable by hotspot clients)
                            ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") -> 20
                            // Other private IPs on known hotspot interfaces
                            (name.startsWith("swlan") || name.startsWith("ap") || name.startsWith("softap")) -> 15
                            // wlan with private IP (WiFi connected to router)
                            name.startsWith("wlan") && ip.startsWith("192.168.") -> 10
                            name.startsWith("wlan") && ip.startsWith("10.") -> 5
                            name.startsWith("eth") -> 3
                            // Remaining recognized LAN interfaces (e.g. USB or Wi-Fi Direct).
                            else -> 1
                        }

                        if (!privateOnly) Log.d(TAG, "Candidate: $ip on ${iface.name} priority=$priority")
                        candidates.add(Candidate(ip, iface.name, priority))
                    }
                }
            }

            val best = candidates.maxByOrNull { it.priority }
            if (best != null) {
                if (!privateOnly) Log.i(TAG, "Selected IP ${best.ip} on ${best.iface} (priority=${best.priority})")
                return best.ip
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get device IP", e)
        }
        return "0.0.0.0"
    }
}
