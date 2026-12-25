package com.lanlink.network.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.lanlink.domain.security.LanAddressValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean

data class WifiLinkSnapshot(
    val isWifiConnected: Boolean = false,
    val isHotspotActive: Boolean = false,
    val ssid: String? = null,
    val localIpv4: String? = null,
    val broadcastIpv4: String? = null,
    val interfaceName: String? = null,
    val wifiNetwork: Network? = null
) {
    val isLanAvailable: Boolean
        get() = (isWifiConnected || isHotspotActive) && !localIpv4.isNullOrBlank()
}

/**
 * Monitors local Wi-Fi connectivity, SSID, IPv4 reassignment, and local-only hotspot interfaces
 * via Android's [ConnectivityManager.NetworkCallback].
 *
 * Notice we NEVER require NET_CAPABILITY_INTERNET or NET_CAPABILITY_VALIDATED, because LanLink
 * must work on 100% offline routers and isolated local Wi-Fi hotspots with zero internet upstream.
 */
class WifiNetworkMonitor(private val context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _linkState = MutableStateFlow(WifiLinkSnapshot())
    val linkState: StateFlow<WifiLinkSnapshot> = _linkState.asStateFlow()

    private val started = AtomicBoolean(false)
    @Volatile
    private var currentNetwork: Network? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onAvailable(network: Network) {
            currentNetwork = network
            refreshSnapshot(network)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                currentNetwork = network
                val ssid = extractSsid(networkCapabilities)
                refreshSnapshot(network, ssidOverride = ssid)
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (network == currentNetwork || currentNetwork == null) {
                currentNetwork = network
                refreshSnapshot(network, linkPropertiesOverride = linkProperties)
            }
        }

        override fun onLost(network: Network) {
            if (network == currentNetwork) {
                currentNetwork = null
                // Check if a local Wi-Fi hotspot AP interface is still active before marking offline
                val hotspot = detectLocalHotspotInterface()
                _linkState.value = hotspot ?: WifiLinkSnapshot()
            }
        }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            // Intentionally omit NET_CAPABILITY_INTERNET so offline LAN routers trigger onAvailable
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching {
            connectivityManager.registerNetworkCallback(request, networkCallback)
        }
        // Perform immediate synchronous snapshot for cold-start responsiveness
        refreshNow()
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        runCatching {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        }
        currentNetwork = null
        _linkState.value = WifiLinkSnapshot()
    }

    fun refreshNow() {
        val activeWifi = findActiveWifiNetwork()
        if (activeWifi != null) {
            currentNetwork = activeWifi
            refreshSnapshot(activeWifi)
        } else {
            val hotspot = detectLocalHotspotInterface()
            _linkState.value = hotspot ?: WifiLinkSnapshot()
        }
    }

    private fun refreshSnapshot(
        network: Network,
        ssidOverride: String? = null,
        linkPropertiesOverride: LinkProperties? = null
    ) {
        val lp = linkPropertiesOverride ?: runCatching {
            connectivityManager.getLinkProperties(network)
        }.getOrNull()
        val caps = runCatching {
            connectivityManager.getNetworkCapabilities(network)
        }.getOrNull()

        val ipv4 = lp?.linkAddresses
            ?.mapNotNull { it.address as? Inet4Address }
            ?.firstOrNull { LanAddressValidator.isAllowedLanAddress(it) }
            ?.hostAddress
            ?: findInterfaceIpv4AndBroadcast(lp?.interfaceName)?.first

        val ifaceInfo = findInterfaceIpv4AndBroadcast(lp?.interfaceName, expectedIpv4 = ipv4)
        val resolvedIpv4 = ipv4 ?: ifaceInfo?.first
        val broadcastIpv4 = ifaceInfo?.second ?: computeFallbackBroadcast(resolvedIpv4)
        val ssid = ssidOverride ?: extractSsid(caps) ?: readLegacyWifiSsid()

        val newSnapshot = if (!resolvedIpv4.isNullOrBlank()) {
            WifiLinkSnapshot(
                isWifiConnected = true,
                isHotspotActive = false,
                ssid = ssid ?: "Local Wi-Fi",
                localIpv4 = resolvedIpv4,
                broadcastIpv4 = broadcastIpv4,
                interfaceName = lp?.interfaceName ?: ifaceInfo?.third,
                wifiNetwork = network
            )
        } else {
            detectLocalHotspotInterface() ?: WifiLinkSnapshot()
        }

        if (_linkState.value != newSnapshot) {
            _linkState.value = newSnapshot
        }
    }

    @Suppress("DEPRECATION")
    private fun findActiveWifiNetwork(): Network? {
        return runCatching {
            val active = connectivityManager.activeNetwork
            if (active != null && connectivityManager.getNetworkCapabilities(active)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            ) {
                return@runCatching active
            }
            connectivityManager.allNetworks.firstOrNull { net ->
                connectivityManager.getNetworkCapabilities(net)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        }.getOrNull()
    }

    private fun extractSsid(caps: NetworkCapabilities?): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val wifiInfo = caps?.transportInfo as? WifiInfo
            val raw = wifiInfo?.ssid
            if (!raw.isNullOrBlank() && raw != "<unknown ssid>") {
                return raw.removePrefix("\"").removeSuffix("\"")
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun readLegacyWifiSsid(): String? {
        return runCatching {
            val raw = wifiManager.connectionInfo?.ssid
            if (!raw.isNullOrBlank() && raw != "<unknown ssid>") {
                raw.removePrefix("\"").removeSuffix("\"")
            } else {
                null
            }
        }.getOrNull()
    }

    private fun detectLocalHotspotInterface(): WifiLinkSnapshot? {
        val hotspotNames = listOf("ap0", "swlan0", "wlan1", "softap0")
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val matchesHotspot = hotspotNames.any { iface.name.startsWith(it, ignoreCase = true) }
                if (!matchesHotspot) continue
                val addr = iface.interfaceAddresses.firstOrNull { ia ->
                    val ip = ia.address
                    ip is Inet4Address && LanAddressValidator.isAllowedLanAddress(ip)
                } ?: continue
                val ipStr = addr.address.hostAddress ?: continue
                val bcastStr = addr.broadcast?.hostAddress ?: computeFallbackBroadcast(ipStr)
                return@runCatching WifiLinkSnapshot(
                    isWifiConnected = false,
                    isHotspotActive = true,
                    ssid = "Local Hotspot (${iface.name})",
                    localIpv4 = ipStr,
                    broadcastIpv4 = bcastStr,
                    interfaceName = iface.name,
                    wifiNetwork = null
                )
            }
            null
        }.getOrNull()
    }

    private fun findInterfaceIpv4AndBroadcast(
        preferredIface: String?,
        expectedIpv4: String? = null
    ): Triple<String, String?, String>? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
            val ordered = if (preferredIface != null) {
                interfaces.sortedByDescending { it.name == preferredIface }
            } else {
                interfaces.sortedByDescending { it.name.startsWith("wlan") }
            }
            for (iface in ordered) {
                for (ia in iface.interfaceAddresses) {
                    val ip = ia.address
                    if (ip is Inet4Address && LanAddressValidator.isAllowedLanAddress(ip)) {
                        val host = ip.hostAddress ?: continue
                        if (expectedIpv4 == null || expectedIpv4 == host) {
                            return@runCatching Triple(host, ia.broadcast?.hostAddress, iface.name)
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun computeFallbackBroadcast(ipv4: String?): String? {
        if (ipv4.isNullOrBlank()) return null
        val parts = ipv4.split('.')
        if (parts.size != 4) return null
        return "${parts[0]}.${parts[1]}.${parts[2]}.255"
    }
}
