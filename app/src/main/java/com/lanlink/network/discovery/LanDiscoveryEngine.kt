package com.lanlink.network.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.security.LanAddressValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface DiscoveryEvent {
    data class PeerOnline(
        val deviceId: String,
        val ipAddress: String,
        val controlPort: Int,
        val filePort: Int
    ) : DiscoveryEvent

    data class PeerOffline(val deviceId: String) : DiscoveryEvent
}

@Serializable
data class UdpHeartbeatBeacon(
    val v: Int = 1,
    val id: String,
    val name: String,
    val tag: String,
    val av: String,
    val cport: Int,
    val fport: Int,
    val pk: String
)

private data class LivePeerTracker(
    val deviceId: String,
    val ipAddress: String,
    val controlPort: Int,
    val filePort: Int,
    val lastSeenAtMs: Long
)

/**
 * Dual-layer automatic LAN discovery engine:
 * 1. Primary: Android [NsdManager] (mDNS / DNS-SD service type "_lanlink._tcp.") broadcasting
 *    identity & dynamic port metadata in TXT records.
 * 2. Fallback / Supplement: Local subnet UDP multicast (239.255.76.76:45845) + directed broadcast
 *    heartbeat every 3 seconds with 10-second TTL peer eviction.
 *
 * Handles:
 * - Android 14+ safe [WifiManager.MulticastLock] acquisition & guaranteed release.
 * - Stealth Mode (stops advertising mDNS & UDP beacons while keeping local history accessible).
 * - Duplicate discovery event coalescing across mDNS + UDP + rapid retries.
 * - Clean teardown & restart on Wi-Fi drop or IPv4 reassignment.
 */
class LanDiscoveryEngine(
    private val context: Context,
    private val identityTrustRepository: IdentityTrustRepository,
    private val externalScope: CoroutineScope
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + engineJob)
    private val callbackExecutor: Executor = Executors.newSingleThreadExecutor()
    private val json = Json { ignoreUnknownKeys = true }

    private val _events = MutableSharedFlow<DiscoveryEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<DiscoveryEvent> = _events.asSharedFlow()

    private val _isMulticastLockHeld = MutableStateFlow(false)
    val isMulticastLockHeld: StateFlow<Boolean> = _isMulticastLockHeld.asStateFlow()

    private val livePeers = ConcurrentHashMap<String, LivePeerTracker>()
    private val pendingResolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val isResolvingLegacy = AtomicBoolean(false)
    private val activeServiceCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

    @Volatile private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var registeredNsdListener: NsdManager.RegistrationListener? = null
    @Volatile private var activeDiscoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var registeredServiceName: String? = null
    @Volatile private var udpSocket: MulticastSocket? = null
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var udpListenJob: Job? = null
    @Volatile private var evictionJob: Job? = null

    @Volatile private var activeLocalProfile: LocalProfile? = null
    @Volatile private var activeLocalPubKeyB64: String? = null
    @Volatile private var activeControlPort: Int = 0
    @Volatile private var activeFilePort: Int = 0
    @Volatile private var activeLink: WifiLinkSnapshot = WifiLinkSnapshot()

    @Synchronized
    fun startOrRestart(
        link: WifiLinkSnapshot,
        profile: LocalProfile,
        ed25519PublicKeyBase64: String,
        controlPort: Int,
        filePort: Int
    ) {
        stopInternal(markPeersOffline = !link.isLanAvailable)

        activeLink = link
        activeLocalProfile = profile
        activeLocalPubKeyB64 = ed25519PublicKeyBase64
        activeControlPort = controlPort
        activeFilePort = filePort

        if (!link.isLanAvailable || controlPort <= 0) {
            return
        }

        // In Stealth Mode or when Auto Scan is disabled, do not broadcast/scan; local history stays readable.
        if (!profile.isDiscoverable || !profile.autoScan) {
            return
        }

        acquireMulticastLock()
        startMdnsRegistration(profile, ed25519PublicKeyBase64, controlPort, filePort)
        startMdnsDiscovery()
        startUdpMulticastAndBroadcast(link, profile, ed25519PublicKeyBase64, controlPort, filePort)
        startTtlEvictionLoop()
    }

    @Synchronized
    fun stop(markPeersOffline: Boolean = true) {
        stopInternal(markPeersOffline)
    }

    private fun stopInternal(markPeersOffline: Boolean) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        udpListenJob?.cancel()
        udpListenJob = null
        evictionJob?.cancel()
        evictionJob = null

        stopMdnsDiscovery()
        stopMdnsRegistration()
        closeUdpSocket()
        releaseMulticastLock()

        pendingResolveQueue.clear()
        isResolvingLegacy.set(false)

        if (markPeersOffline) {
            val evictedIds = livePeers.keys.toList()
            livePeers.clear()
            scope.launch {
                identityTrustRepository.markAllPeersOffline()
                evictedIds.forEach { id -> _events.tryEmit(DiscoveryEvent.PeerOffline(id)) }
            }
        }
    }

    fun shutdown() {
        stop(markPeersOffline = true)
        engineJob.cancelChildren()
    }

    // =========================================================================
    // 1. Android NsdManager (mDNS / DNS-SD "_lanlink._tcp.")
    // =========================================================================

    private fun startMdnsRegistration(
        profile: LocalProfile,
        ed25519PubB64: String,
        controlPort: Int,
        filePort: Int
    ) {
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "LanLink-${profile.deviceId}"
            serviceType = SERVICE_TYPE
            port = controlPort
            setAttribute(TXT_ID, profile.deviceId)
            setAttribute(TXT_NAME, profile.displayName.ifBlank { profile.deviceId }.take(24))
            setAttribute(TXT_TAG, profile.deviceTag.take(28))
            setAttribute(TXT_AVATAR, profile.avatarColor.name)
            setAttribute(TXT_CPORT, controlPort.toString())
            setAttribute(TXT_FPORT, filePort.toString())
            setAttribute(TXT_PUBKEY, ed25519PubB64)
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registeredServiceName = null
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }

        registeredNsdListener = listener
        runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun stopMdnsRegistration() {
        val listener = registeredNsdListener ?: return
        registeredNsdListener = null
        runCatching { nsdManager.unregisterService(listener) }
        registeredServiceName = null
    }

    private fun startMdnsDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopMdnsDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != SERVICE_TYPE &&
                    !serviceInfo.serviceType.startsWith(SERVICE_TYPE_PREFIX)
                ) {
                    return
                }
                if (serviceInfo.serviceName == registeredServiceName) return
                resolveNsdService(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    activeServiceCallbacks.remove(serviceInfo.serviceName)?.let { cb ->
                        runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                    }
                }
            }
        }
        activeDiscoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun stopMdnsDiscovery() {
        val listener = activeDiscoveryListener
        activeDiscoveryListener = null
        if (listener != null) {
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activeServiceCallbacks.values.forEach { cb ->
                runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
            }
            activeServiceCallbacks.clear()
        }
    }

    private fun resolveNsdService(serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (activeServiceCallbacks.containsKey(serviceInfo.serviceName)) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    activeServiceCallbacks.remove(serviceInfo.serviceName)
                }

                override fun onServiceUpdated(updated: NsdServiceInfo) {
                    handleResolvedNsdService(updated)
                }

                override fun onServiceLost() {
                    activeServiceCallbacks.remove(serviceInfo.serviceName)
                }

                override fun onServiceInfoCallbackUnregistered() {
                    activeServiceCallbacks.remove(serviceInfo.serviceName)
                }
            }
            activeServiceCallbacks[serviceInfo.serviceName] = callback
            runCatching {
                nsdManager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
            }.onFailure {
                activeServiceCallbacks.remove(serviceInfo.serviceName)
            }
        } else {
            pendingResolveQueue.offer(serviceInfo)
            drainLegacyResolveQueue()
        }
    }

    @Suppress("DEPRECATION")
    private fun drainLegacyResolveQueue() {
        if (!isResolvingLegacy.compareAndSet(false, true)) return
        val next = pendingResolveQueue.poll()
        if (next == null) {
            isResolvingLegacy.set(false)
            return
        }
        runCatching {
            nsdManager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    isResolvingLegacy.set(false)
                    drainLegacyResolveQueue()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    handleResolvedNsdService(info)
                    isResolvingLegacy.set(false)
                    drainLegacyResolveQueue()
                }
            })
        }.onFailure {
            isResolvingLegacy.set(false)
        }
    }

    private fun handleResolvedNsdService(info: NsdServiceInfo) {
        val attrs = info.attributes ?: return
        val deviceId = attrs[TXT_ID]?.decodeToString()?.trim() ?: return
        val localId = activeLocalProfile?.deviceId
        if (deviceId == localId) return

        val ipv4: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses
                .filterIsInstance<Inet4Address>()
                .firstOrNull { LanAddressValidator.isAllowedLanAddress(it) }
                ?.hostAddress
        } else {
            @Suppress("DEPRECATION")
            (info.host as? Inet4Address)
                ?.takeIf { LanAddressValidator.isAllowedLanAddress(it) }
                ?.hostAddress
        } ?: return

        val displayName = attrs[TXT_NAME]?.decodeToString() ?: deviceId
        val deviceTag = attrs[TXT_TAG]?.decodeToString().orEmpty()
        val avatar = attrs[TXT_AVATAR]?.decodeToString()
            ?.let { runCatching { AvatarColorPreset.valueOf(it) }.getOrNull() }
            ?: AvatarColorPreset.SKY_INDIGO
        val cport = attrs[TXT_CPORT]?.decodeToString()?.toIntOrNull() ?: info.port
        val fport = attrs[TXT_FPORT]?.decodeToString()?.toIntOrNull() ?: 0
        val pubKeyB64 = attrs[TXT_PUBKEY]?.decodeToString() ?: return

        if (cport <= 0) return

        scope.launch {
            onPeerObserved(
                deviceId = deviceId,
                displayName = displayName,
                deviceTag = deviceTag,
                avatarColor = avatar,
                ed25519PubB64 = pubKeyB64,
                ipAddress = ipv4,
                controlPort = cport,
                filePort = fport
            )
        }
    }

    // =========================================================================
    // 2. UDP Multicast + Directed Broadcast Heartbeat (3s interval, 10s TTL)
    // =========================================================================

    private fun startUdpMulticastAndBroadcast(
        link: WifiLinkSnapshot,
        profile: LocalProfile,
        ed25519PubB64: String,
        controlPort: Int,
        filePort: Int
    ) {
        val socket = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 2000
                bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                val group = InetAddress.getByName(MULTICAST_GROUP_IPV4)
                val iface = link.interfaceName?.let { runCatching { NetworkInterface.getByName(it) }.getOrNull() }
                if (iface != null) {
                    runCatching { joinGroup(InetSocketAddress(group, UDP_DISCOVERY_PORT), iface) }
                } else {
                    @Suppress("DEPRECATION")
                    runCatching { joinGroup(group) }
                }
            }
        }.getOrNull() ?: return

        udpSocket = socket

        // Listener coroutine
        udpListenJob = scope.launch {
            val buffer = ByteArray(2048)
            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val senderAddr = packet.address as? Inet4Address ?: continue
                    if (!LanAddressValidator.isAllowedLanAddress(senderAddr)) continue
                    val senderIp = senderAddr.hostAddress ?: continue
                    if (senderIp == link.localIpv4) continue

                    val payload = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                        .decodeToString()
                    val beacon = runCatching { json.decodeFromString<UdpHeartbeatBeacon>(payload) }.getOrNull()
                        ?: continue
                    if (beacon.id == profile.deviceId || beacon.cport <= 0) continue

                    val avatar = runCatching { AvatarColorPreset.valueOf(beacon.av) }
                        .getOrDefault(AvatarColorPreset.SKY_INDIGO)

                    onPeerObserved(
                        deviceId = beacon.id,
                        displayName = beacon.name,
                        deviceTag = beacon.tag,
                        avatarColor = avatar,
                        ed25519PubB64 = beacon.pk,
                        ipAddress = senderIp,
                        controlPort = beacon.cport,
                        filePort = beacon.fport
                    )
                } catch (_: java.net.SocketTimeoutException) {
                    // Normal periodic wake to check coroutine cancellation
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }

        // Broadcaster coroutine (every 3 seconds)
        heartbeatJob = scope.launch {
            val beaconJson = json.encodeToString(
                UdpHeartbeatBeacon(
                    id = profile.deviceId,
                    name = profile.displayName.ifBlank { profile.deviceId }.take(24),
                    tag = profile.deviceTag.take(28),
                    av = profile.avatarColor.name,
                    cport = controlPort,
                    fport = filePort,
                    pk = ed25519PubB64
                )
            ).toByteArray(Charsets.UTF_8)

            val multicastDest = InetAddress.getByName(MULTICAST_GROUP_IPV4)
            val broadcastDest = link.broadcastIpv4?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }

            DatagramSocket().use { txSocket ->
                txSocket.broadcast = true
                link.wifiNetwork?.let { net -> runCatching { net.bindSocket(txSocket) } }
                while (isActive) {
                    runCatching {
                        txSocket.send(
                            DatagramPacket(beaconJson, beaconJson.size, multicastDest, UDP_DISCOVERY_PORT)
                        )
                    }
                    if (broadcastDest != null) {
                        runCatching {
                            txSocket.send(
                                DatagramPacket(beaconJson, beaconJson.size, broadcastDest, UDP_DISCOVERY_PORT)
                            )
                        }
                    }
                    delay(HEARTBEAT_INTERVAL_MS)
                }
            }
        }
    }

    private fun closeUdpSocket() {
        val sock = udpSocket ?: return
        udpSocket = null
        runCatching {
            val group = InetAddress.getByName(MULTICAST_GROUP_IPV4)
            @Suppress("DEPRECATION")
            sock.leaveGroup(group)
        }
        runCatching { sock.close() }
    }

    // =========================================================================
    // 3. Coalescing & TTL Peer Eviction (10s silence -> offline)
    // =========================================================================

    private suspend fun onPeerObserved(
        deviceId: String,
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        ed25519PubB64: String,
        ipAddress: String,
        controlPort: Int,
        filePort: Int
    ) {
        val now = System.currentTimeMillis()
        val previous = livePeers[deviceId]
        val endpointChanged = previous == null ||
            previous.ipAddress != ipAddress ||
            previous.controlPort != controlPort ||
            previous.filePort != filePort

        // Coalesce duplicate rapid mDNS + UDP events when nothing changed within 1.5s
        if (!endpointChanged && previous != null && (now - previous.lastSeenAtMs) < DUPLICATE_COALESCE_MS) {
            return
        }

        val accepted = identityTrustRepository.upsertDiscoveredPeer(
            deviceId = deviceId,
            displayName = displayName,
            deviceTag = deviceTag,
            avatarColor = avatarColor,
            ed25519PublicKeyBase64 = ed25519PubB64,
            ipAddress = ipAddress,
            controlPort = controlPort,
            filePort = filePort,
            seenAtMs = now
        )

        // upsertDiscoveredPeer returns true on transition/change, and false either if unchanged OR spoofed.
        // Verify peer exists in repo before tracking as live.
        val storedPeer = identityTrustRepository.getPeer(deviceId) ?: return
        if (storedPeer.ed25519PublicKeyBase64 != ed25519PubB64) return

        livePeers[deviceId] = LivePeerTracker(
            deviceId = deviceId,
            ipAddress = ipAddress,
            controlPort = controlPort,
            filePort = filePort,
            lastSeenAtMs = now
        )

        if (endpointChanged || accepted) {
            _events.emit(
                DiscoveryEvent.PeerOnline(
                    deviceId = deviceId,
                    ipAddress = ipAddress,
                    controlPort = controlPort,
                    filePort = filePort
                )
            )
        }
    }

    private fun startTtlEvictionLoop() {
        evictionJob = scope.launch {
            while (isActive) {
                delay(EVICTION_SWEEP_MS)
                val now = System.currentTimeMillis()
                val expired = livePeers.values.filter { now - it.lastSeenAtMs > PEER_TTL_MS }
                for (tracker in expired) {
                    if (livePeers.remove(tracker.deviceId, tracker)) {
                        identityTrustRepository.markPeerOffline(tracker.deviceId, now)
                        _events.emit(DiscoveryEvent.PeerOffline(tracker.deviceId))
                    }
                }
            }
        }
    }

    // =========================================================================
    // 4. MulticastLock Lifecycle Safety
    // =========================================================================

    private fun acquireMulticastLock() {
        runCatching {
            val lock = multicastLock ?: wifiManager.createMulticastLock("LanLinkMulticastLock").apply {
                setReferenceCounted(false)
                multicastLock = this
            }
            if (!lock.isHeld) {
                lock.acquire()
            }
            _isMulticastLockHeld.value = lock.isHeld
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            multicastLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
        _isMulticastLockHeld.value = false
    }

    companion object {
        const val SERVICE_TYPE = "_lanlink._tcp."
        private const val SERVICE_TYPE_PREFIX = "_lanlink._tcp"
        const val UDP_DISCOVERY_PORT = 45845
        const val MULTICAST_GROUP_IPV4 = "239.255.76.76"
        const val HEARTBEAT_INTERVAL_MS = 3_000L
        const val PEER_TTL_MS = 10_000L
        private const val EVICTION_SWEEP_MS = 2_000L
        private const val DUPLICATE_COALESCE_MS = 1_500L

        private const val TXT_ID = "id"
        private const val TXT_NAME = "name"
        private const val TXT_TAG = "tag"
        private const val TXT_AVATAR = "av"
        private const val TXT_CPORT = "port"
        private const val TXT_FPORT = "fport"
        private const val TXT_PUBKEY = "pk"
    }
}
