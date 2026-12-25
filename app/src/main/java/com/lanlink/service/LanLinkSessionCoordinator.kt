package com.lanlink.service

import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.NetworkStatus
import com.lanlink.domain.security.LanCrypto
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.discovery.DiscoveryEvent
import com.lanlink.network.discovery.LanDiscoveryEngine
import com.lanlink.network.discovery.WifiLinkSnapshot
import com.lanlink.network.discovery.WifiNetworkMonitor
import com.lanlink.network.transfer.FileTransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Orchestrates all offline LAN subsystems as a single cohesive state machine:
 * - Reacts to Wi-Fi connect/drop and IPv4 address reassignments from [WifiNetworkMonitor].
 * - Binds/restarts [ControlChannelEngine] & [FileTransferEngine] servers on dynamic ports.
 * - Starts/restarts [LanDiscoveryEngine] (mDNS + UDP heartbeat) respecting Stealth Mode.
 * - Auto-flushes offline queued messages & resumes paused transfers on [DiscoveryEvent.PeerOnline].
 * - Tears down active WebRTC calls cleanly if Wi-Fi drops mid-call.
 */
class LanLinkSessionCoordinator(
    private val identityTrustRepository: IdentityTrustRepository,
    private val wifiNetworkMonitor: WifiNetworkMonitor,
    private val discoveryEngine: LanDiscoveryEngine,
    private val controlChannelEngine: ControlChannelEngine,
    private val fileTransferEngine: FileTransferEngine,
    private val callEngine: LanWebRtcCallEngine,
    externalScope: CoroutineScope
) {
    private val coordinatorJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + coordinatorJob)
    private val running = AtomicBoolean(false)

    private val _networkStatus = MutableStateFlow(NetworkStatus())
    val networkStatus: StateFlow<NetworkStatus> = _networkStatus.asStateFlow()

    @Volatile private var lastBoundIpv4: String? = null
    @Volatile private var lastControlPort: Int = 0
    @Volatile private var lastFilePort: Int = 0
    @Volatile private var lastProfileSignature: String? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        wifiNetworkMonitor.start()

        // 1. Coordinate Wi-Fi link & local profile changes -> servers + discovery lifecycle
        scope.launch {
            val keys = identityTrustRepository.getIdentityKeys()
            val edPubB64 = LanCrypto.encodeBase64(keys.ed25519PublicKey)

            combine(
                wifiNetworkMonitor.linkState,
                identityTrustRepository.observeLocalProfile()
            ) { link, profile -> link to profile }
                .collect { (link, profile) ->
                    reconcileLanEngines(link, profile, edPubB64)
                }
        }

        // 2. Auto-flush offline queued texts and resume interrupted transfers when peer returns online
        scope.launch {
            discoveryEngine.events.collect { event ->
                when (event) {
                    is DiscoveryEvent.PeerOnline -> {
                        controlChannelEngine.onPeerOnline(
                            peerDeviceId = event.deviceId,
                            ipAddress = event.ipAddress,
                            controlPort = event.controlPort
                        )
                        fileTransferEngine.onPeerOnline(
                            peerDeviceId = event.deviceId,
                            ipAddress = event.ipAddress,
                            filePort = event.filePort
                        )
                    }
                    is DiscoveryEvent.PeerOffline -> {
                        controlChannelEngine.disconnectPeer(event.deviceId)
                    }
                }
            }
        }

        // 3. Publish live NetworkStatus for the persistent top LAN strip & Settings diagnostics
        scope.launch {
            combine(
                wifiNetworkMonitor.linkState,
                identityTrustRepository.observeLocalProfile(),
                identityTrustRepository.observePeers(),
                controlChannelEngine.listeningPort,
                fileTransferEngine.listeningPort,
                discoveryEngine.isMulticastLockHeld
            ) { values ->
                val link = values[0] as WifiLinkSnapshot
                val profile = values[1] as LocalProfile
                @Suppress("UNCHECKED_CAST")
                val peers = values[2] as List<com.lanlink.domain.model.LanPeer>
                val cPort = values[3] as Int
                val fPort = values[4] as Int
                val lockHeld = values[5] as Boolean
                NetworkStatus(
                    isWifiConnected = link.isWifiConnected,
                    isLocalHotspotActive = link.isHotspotActive,
                    ssid = link.ssid,
                    localIpv4 = link.localIpv4,
                    subnetBroadcastIpv4 = link.broadcastIpv4,
                    networkInterfaceName = link.interfaceName,
                    controlPort = cPort,
                    filePort = fPort,
                    isDiscoverable = profile.isDiscoverable,
                    isMulticastLockHeld = lockHeld,
                    onlinePeerCount = peers.count { it.isOnline }
                )
            }.collect { status ->
                _networkStatus.value = status
            }
        }
    }

    @Synchronized
    private fun reconcileLanEngines(
        link: WifiLinkSnapshot,
        profile: LocalProfile,
        ed25519PubB64: String
    ) {
        if (!profile.isOnboarded) {
            // Keep servers dormant until user completes One-Time Setup
            teardownLanSockets(wifiDropped = false)
            return
        }

        val newIp = link.localIpv4
        if (!link.isLanAvailable || newIp.isNullOrBlank()) {
            // Edge Case: Wi-Fi dropped mid-call or mid-file-transfer
            teardownLanSockets(wifiDropped = true)
            return
        }

        val ipChanged = lastBoundIpv4 != newIp || lastControlPort <= 0 || lastFilePort <= 0
        if (ipChanged) {
            // Edge Case: IPv4 address reassignment (DHCP renew or router switch)
            controlChannelEngine.stopServer()
            fileTransferEngine.stopServer(markInFlightPaused = true)

            val cPort = runCatching {
                controlChannelEngine.startServer(newIp, link.wifiNetwork)
            }.getOrDefault(0)
            val fPort = runCatching {
                fileTransferEngine.startServer(newIp, link.wifiNetwork)
            }.getOrDefault(0)

            lastBoundIpv4 = newIp
            lastControlPort = cPort
            lastFilePort = fPort
            lastProfileSignature = null // Force discovery refresh with new ports/IP
        }

        val profileSignature = "${profile.displayName}|${profile.deviceTag}|${profile.avatarColor}|${profile.isDiscoverable}|${profile.autoScan}|$newIp|$lastControlPort|$lastFilePort"
        if (profileSignature != lastProfileSignature && lastControlPort > 0) {
            lastProfileSignature = profileSignature
            discoveryEngine.startOrRestart(
                link = link,
                profile = profile,
                ed25519PublicKeyBase64 = ed25519PubB64,
                controlPort = lastControlPort,
                filePort = lastFilePort
            )
        }
    }

    private fun teardownLanSockets(wifiDropped: Boolean) {
        if (wifiDropped) {
            callEngine.onWifiDisconnected()
        }
        discoveryEngine.stop(markPeersOffline = true)
        fileTransferEngine.stopServer(markInFlightPaused = true)
        controlChannelEngine.stopServer()
        lastBoundIpv4 = null
        lastControlPort = 0
        lastFilePort = 0
        lastProfileSignature = null
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        teardownLanSockets(wifiDropped = false)
        wifiNetworkMonitor.stop()
        coordinatorJob.cancelChildren()
    }
}
