package com.lanlink.network.control

import android.net.Network
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.FileAcceptPayload
import com.lanlink.domain.model.FileCancelPayload
import com.lanlink.domain.model.FileOfferPayload
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.MessageReaction
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.TypingIndicator
import com.lanlink.domain.security.LanAddressValidator
import com.lanlink.network.protocol.AckPayload
import com.lanlink.network.protocol.CallSignalPayload
import com.lanlink.network.protocol.ControlEnvelope
import com.lanlink.network.protocol.EnvelopeType
import com.lanlink.network.protocol.ReactionPayload
import com.lanlink.network.protocol.TextPayload
import com.lanlink.network.protocol.TypingPayload
import com.lanlink.network.security.EncryptedLanSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class IncomingCallSignalEvent(
    val peerDeviceId: String,
    val peerIpAddress: String,
    val signal: CallSignalPayload
)

data class IncomingFileOfferEvent(
    val peerDeviceId: String,
    val peerIpAddress: String,
    val offer: FileOfferPayload,
    val timestampMs: Long
)

data class IncomingFileAcceptEvent(
    val peerDeviceId: String,
    val peerIpAddress: String,
    val accept: FileAcceptPayload
)

data class IncomingFileCancelEvent(
    val peerDeviceId: String,
    val cancel: FileCancelPayload
)

/**
 * Embedded LAN TCP Control Channel & Store-and-Forward Messaging Engine.
 *
 * Responsibilities:
 * 1. Hosts a dynamic-port TCP ServerSocket strictly bound to the local LAN IPv4 address.
 * 2. Authenticates and AES-256-GCM encrypts every peer connection via [EncryptedLanSocket].
 * 3. Enforces local Trust/Block policies on every incoming and outgoing envelope.
 * 4. Persists outgoing texts as QUEUED when offline and auto-flushes immediately upon [onPeerOnline].
 * 5. Strictly deduplicates incoming messages by UUID [ControlEnvelope.messageId] while remaining
 *    idempotent on ACK_DELIVERED and ACK_READ receipts.
 * 6. Dispatches real-time CALL_SIGNAL, FILE_OFFER, FILE_ACCEPT, FILE_CANCEL, and TYPING streams.
 */
class ControlChannelEngine(
    private val identityTrustRepository: IdentityTrustRepository,
    private val chatRepository: ChatRepository,
    private val externalScope: CoroutineScope,
    private val allowLoopbackForTests: Boolean = false
) {
    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + engineJob)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _listeningPort = MutableStateFlow(0)
    val listeningPort: StateFlow<Int> = _listeningPort.asStateFlow()

    private val _typingIndicators = MutableStateFlow<Map<String, TypingIndicator>>(emptyMap())
    val typingIndicators: StateFlow<Map<String, TypingIndicator>> = _typingIndicators.asStateFlow()

    private val _incomingCallSignals = MutableSharedFlow<IncomingCallSignalEvent>(extraBufferCapacity = 64)
    val incomingCallSignals: SharedFlow<IncomingCallSignalEvent> = _incomingCallSignals.asSharedFlow()

    private val _incomingFileOffers = MutableSharedFlow<IncomingFileOfferEvent>(extraBufferCapacity = 32)
    val incomingFileOffers: SharedFlow<IncomingFileOfferEvent> = _incomingFileOffers.asSharedFlow()

    private val _incomingFileAccepts = MutableSharedFlow<IncomingFileAcceptEvent>(extraBufferCapacity = 32)
    val incomingFileAccepts: SharedFlow<IncomingFileAcceptEvent> = _incomingFileAccepts.asSharedFlow()

    private val _incomingFileCancels = MutableSharedFlow<IncomingFileCancelEvent>(extraBufferCapacity = 32)
    val incomingFileCancels: SharedFlow<IncomingFileCancelEvent> = _incomingFileCancels.asSharedFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var activeWifiNetwork: Network? = null
    @Volatile private var currentFilePortProvider: () -> Int = { 0 }
    @Volatile private var activeChatPeerDeviceId: String? = null

    private val peerConnections = ConcurrentHashMap<String, EncryptedLanSocket>()
    private val peerConnectLocks = ConcurrentHashMap<String, Mutex>()
    private val flushLocks = ConcurrentHashMap<String, Mutex>()

    fun setFilePortProvider(provider: () -> Int) {
        currentFilePortProvider = provider
    }

    fun setActiveChatPeer(peerDeviceId: String?) {
        activeChatPeerDeviceId = peerDeviceId
    }

    /**
     * Starts or restarts the embedded control TCP server bound to [bindIpv4] on a dynamic port.
     */
    @Synchronized
    fun startServer(bindIpv4: String, wifiNetwork: Network? = null): Int {
        stopServer()
        if (!LanAddressValidator.isAllowedLanIpv4(bindIpv4, allowLoopbackForTests)) {
            throw IllegalArgumentException("Refusing to bind control server to non-LAN address: $bindIpv4")
        }
        activeWifiNetwork = wifiNetwork
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(bindIpv4), 0))
        }
        serverSocket = server
        val port = server.localPort
        _listeningPort.value = port

        acceptJob = scope.launch {
            while (isActive && !server.isClosed) {
                val clientRaw = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                launch { handleIncomingSocket(clientRaw) }
            }
        }
        return port
    }

    @Synchronized
    fun stopServer() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _listeningPort.value = 0
        activeWifiNetwork = null
        closeAllPeerConnections()
    }

    fun shutdown() {
        stopServer()
        engineJob.cancelChildren()
    }

    private fun closeAllPeerConnections() {
        val sockets = peerConnections.values.toList()
        peerConnections.clear()
        sockets.forEach { runCatching { it.close() } }
    }

    fun disconnectPeer(peerDeviceId: String) {
        peerConnections.remove(peerDeviceId)?.let { runCatching { it.close() } }
    }

    /**
     * Triggered automatically by [com.lanlink.network.discovery.LanDiscoveryEngine] whenever a peer
     * comes online or changes its local LAN IP/port. Drops stale sockets and flushes all QUEUED messages.
     */
    fun onPeerOnline(peerDeviceId: String, ipAddress: String, controlPort: Int) {
        scope.launch {
            if (identityTrustRepository.isPeerBlocked(peerDeviceId)) return@launch

            val existing = peerConnections[peerDeviceId]
            if (existing != null && existing.peer.remoteIpAddress != ipAddress) {
                peerConnections.remove(peerDeviceId, existing)
                runCatching { existing.close() }
            }
            flushQueuedMessages(peerDeviceId, ipOverride = ipAddress, portOverride = controlPort)
        }
    }

    /**
     * Persists a text message locally first (store-and-forward) and transmits immediately if peer is online.
     */
    suspend fun sendTextMessage(
        peerDeviceId: String,
        text: String,
        replyToMessageId: String? = null
    ): ChatMessage = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "Message text cannot be empty" }

        val keys = identityTrustRepository.getIdentityKeys()
        val now = System.currentTimeMillis()
        val messageId = UUID.randomUUID().toString()
        val message = ChatMessage(
            messageId = messageId,
            peerDeviceId = peerDeviceId,
            senderDeviceId = keys.deviceId,
            isOutgoing = true,
            type = MessageType.TEXT,
            textContent = trimmed,
            status = MessageStatus.QUEUED,
            createdAtMs = now,
            updatedAtMs = now,
            replyToMessageId = replyToMessageId
        )

        chatRepository.insertMessageIfAbsent(message)

        if (identityTrustRepository.isPeerBlocked(peerDeviceId)) {
            chatRepository.updateMessageStatus(messageId, MessageStatus.FAILED)
            return@withContext message.copy(status = MessageStatus.FAILED)
        }

        val deliveredToSocket = trySendTextEnvelope(message)
        val newStatus = if (deliveredToSocket) MessageStatus.SENT else MessageStatus.QUEUED
        if (deliveredToSocket) {
            chatRepository.updateMessageStatus(messageId, MessageStatus.SENT)
        }
        message.copy(status = newStatus)
    }

    suspend fun sendReaction(peerDeviceId: String, targetMessageId: String, emoji: String) {
        val keys = identityTrustRepository.getIdentityKeys()
        val now = System.currentTimeMillis()
        chatRepository.addOrUpdateReaction(
            messageId = targetMessageId,
            reaction = MessageReaction(emoji = emoji, reactorDeviceId = keys.deviceId, timestampMs = now)
        )
        val envelope = ControlEnvelope(
            type = EnvelopeType.REACTION,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = now,
            reaction = ReactionPayload(targetMessageId = targetMessageId, emoji = emoji)
        )
        sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun sendTypingIndicator(peerDeviceId: String, isTyping: Boolean) {
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.TYPING,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            typing = TypingPayload(isTyping = isTyping)
        )
        sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun markThreadReadAndNotify(peerDeviceId: String) {
        identityTrustRepository.clearUnreadCount(peerDeviceId)
        val unreadIds = chatRepository.markIncomingThreadRead(peerDeviceId)
        if (unreadIds.isEmpty()) return
        val profile = identityTrustRepository.observeLocalProfile().first()
        if (!profile.readReceiptsEnabled) return
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.ACK_READ,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            ack = AckPayload(messageIds = unreadIds)
        )
        sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun sendCallSignal(peerDeviceId: String, signal: CallSignalPayload): Boolean {
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.CALL_SIGNAL,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            callSignal = signal
        )
        return sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun sendFileOffer(peerDeviceId: String, offer: FileOfferPayload): Boolean {
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.FILE_OFFER,
            messageId = offer.messageId,
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            fileOffer = offer
        )
        return sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun sendFileAccept(peerDeviceId: String, accept: FileAcceptPayload): Boolean {
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.FILE_ACCEPT,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            fileAccept = accept
        )
        return sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    suspend fun sendFileCancel(peerDeviceId: String, cancel: FileCancelPayload): Boolean {
        val keys = identityTrustRepository.getIdentityKeys()
        val envelope = ControlEnvelope(
            type = EnvelopeType.FILE_CANCEL,
            messageId = UUID.randomUUID().toString(),
            senderDeviceId = keys.deviceId,
            timestampMs = System.currentTimeMillis(),
            fileCancel = cancel
        )
        return sendEnvelopeBestEffort(peerDeviceId, envelope)
    }

    /**
     * Flushes all Room-persisted QUEUED outgoing messages for [peerDeviceId] in FIFO order.
     */
    suspend fun flushQueuedMessages(
        peerDeviceId: String,
        ipOverride: String? = null,
        portOverride: Int? = null
    ) {
        val lock = flushLocks.computeIfAbsent(peerDeviceId) { Mutex() }
        lock.withLock {
            if (identityTrustRepository.isPeerBlocked(peerDeviceId)) return
            val queued = chatRepository.getQueuedMessagesForPeer(peerDeviceId)
            for (msg in queued) {
                if (msg.type != MessageType.TEXT) continue
                chatRepository.updateMessageStatus(msg.messageId, MessageStatus.SENDING)
                val sent = trySendTextEnvelope(msg, ipOverride, portOverride)
                if (sent) {
                    chatRepository.updateMessageStatus(msg.messageId, MessageStatus.SENT)
                } else {
                    chatRepository.updateMessageStatus(msg.messageId, MessageStatus.QUEUED)
                    break // Peer went unreachable again; stop flushing and wait for next PeerOnline
                }
            }
        }
    }

    private suspend fun trySendTextEnvelope(
        message: ChatMessage,
        ipOverride: String? = null,
        portOverride: Int? = null
    ): Boolean {
        val envelope = ControlEnvelope(
            type = EnvelopeType.TEXT,
            messageId = message.messageId,
            senderDeviceId = message.senderDeviceId,
            timestampMs = message.createdAtMs,
            text = TextPayload(
                text = message.textContent.orEmpty(),
                replyToMessageId = message.replyToMessageId
            )
        )
        return sendEnvelopeBestEffort(message.peerDeviceId, envelope, ipOverride, portOverride)
    }

    private suspend fun sendEnvelopeBestEffort(
        peerDeviceId: String,
        envelope: ControlEnvelope,
        ipOverride: String? = null,
        portOverride: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (identityTrustRepository.isPeerBlocked(peerDeviceId)) return@withContext false
        val socket = getOrOpenConnection(peerDeviceId, ipOverride, portOverride) ?: return@withContext false
        val payloadBytes = json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
        try {
            socket.writeFrame(payloadBytes)
            true
        } catch (_: IOException) {
            peerConnections.remove(peerDeviceId, socket)
            runCatching { socket.close() }
            false
        }
    }

    private suspend fun getOrOpenConnection(
        peerDeviceId: String,
        ipOverride: String? = null,
        portOverride: Int? = null
    ): EncryptedLanSocket? {
        peerConnections[peerDeviceId]?.takeIf { it.isOpen }?.let { return it }

        val mutex = peerConnectLocks.computeIfAbsent(peerDeviceId) { Mutex() }
        return mutex.withLock {
            peerConnections[peerDeviceId]?.takeIf { it.isOpen }?.let { return it }

            val peer = identityTrustRepository.getPeer(peerDeviceId)
            val ip = ipOverride ?: peer?.ipAddress ?: return null
            val port = portOverride ?: peer?.controlPort ?: return null
            if (port <= 0 || !LanAddressValidator.isAllowedLanIpv4(ip, allowLoopbackForTests)) {
                return null
            }

            val keys = identityTrustRepository.getIdentityKeys()
            val profile = identityTrustRepository.observeLocalProfile().first()
            val rawSocket = Socket()
            try {
                activeWifiNetwork?.let { net -> runCatching { net.bindSocket(rawSocket) } }
                rawSocket.tcpNoDelay = true
                rawSocket.keepAlive = true
                rawSocket.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)

                val encrypted = EncryptedLanSocket.handshakeAsClient(
                    socket = rawSocket,
                    localKeys = keys,
                    localProfile = profile,
                    localControlPort = _listeningPort.value,
                    localFilePort = currentFilePortProvider(),
                    isPeerBlocked = { id -> identityTrustRepository.isPeerBlocked(id) },
                    expectedPeerDeviceId = peerDeviceId
                )
                registerConnectionAndStartReader(encrypted)
                encrypted
            } catch (_: Exception) {
                runCatching { rawSocket.close() }
                null
            }
        }
    }

    private suspend fun handleIncomingSocket(rawSocket: Socket) {
        val remoteIp = rawSocket.inetAddress?.hostAddress.orEmpty()
        if (!LanAddressValidator.isAllowedLanIpv4(remoteIp, allowLoopbackForTests)) {
            runCatching { rawSocket.close() }
            return
        }
        try {
            rawSocket.tcpNoDelay = true
            rawSocket.keepAlive = true
            val keys = identityTrustRepository.getIdentityKeys()
            val profile = identityTrustRepository.observeLocalProfile().first()
            val encrypted = EncryptedLanSocket.handshakeAsServer(
                socket = rawSocket,
                localKeys = keys,
                localProfile = profile,
                localControlPort = _listeningPort.value,
                localFilePort = currentFilePortProvider(),
                isPeerBlocked = { id -> identityTrustRepository.isPeerBlocked(id) }
            )

            // Upsert peer metadata from verified handshake so unknown LAN peers appear immediately
            identityTrustRepository.upsertDiscoveredPeer(
                deviceId = encrypted.peer.deviceId,
                displayName = encrypted.peer.displayName,
                deviceTag = encrypted.peer.deviceTag,
                avatarColor = encrypted.peer.avatarColor,
                ed25519PublicKeyBase64 = encrypted.peer.ed25519PublicKeyBase64,
                ipAddress = remoteIp,
                controlPort = encrypted.peer.controlPort,
                filePort = encrypted.peer.filePort,
                seenAtMs = System.currentTimeMillis()
            )
            registerConnectionAndStartReader(encrypted)
        } catch (_: Exception) {
            runCatching { rawSocket.close() }
        }
    }

    private fun registerConnectionAndStartReader(encrypted: EncryptedLanSocket) {
        val peerId = encrypted.peer.deviceId
        val previous = peerConnections.put(peerId, encrypted)
        if (previous != null && previous !== encrypted) {
            runCatching { previous.close() }
        }
        scope.launch {
            try {
                while (isActive && encrypted.isOpen) {
                    val frameBytes = encrypted.readFrame() ?: break
                    val envelope = runCatching {
                        json.decodeFromString<ControlEnvelope>(frameBytes.decodeToString())
                    }.getOrNull() ?: continue

                    // Authenticate envelope sender against verified socket peer identity
                    if (envelope.senderDeviceId != peerId) continue
                    if (identityTrustRepository.isPeerBlocked(peerId)) {
                        encrypted.close()
                        break
                    }
                    handleIncomingEnvelope(encrypted, envelope)
                }
            } catch (_: Exception) {
                // Socket disconnected or authentication failed; cleanup in finally
            } finally {
                peerConnections.remove(peerId, encrypted)
                runCatching { encrypted.close() }
            }
        }
    }

    private suspend fun handleIncomingEnvelope(
        socket: EncryptedLanSocket,
        envelope: ControlEnvelope
    ) {
        val peerId = socket.peer.deviceId
        val localKeys = identityTrustRepository.getIdentityKeys()

        when (envelope.type) {
            EnvelopeType.TEXT -> {
                val payload = envelope.text ?: return
                val now = System.currentTimeMillis()
                val isThreadOpen = activeChatPeerDeviceId == peerId
                val incomingMsg = ChatMessage(
                    messageId = envelope.messageId,
                    peerDeviceId = peerId,
                    senderDeviceId = peerId,
                    isOutgoing = false,
                    type = MessageType.TEXT,
                    textContent = payload.text,
                    status = if (isThreadOpen) MessageStatus.READ else MessageStatus.DELIVERED,
                    createdAtMs = envelope.timestampMs,
                    updatedAtMs = now,
                    replyToMessageId = payload.replyToMessageId
                )
                val inserted = chatRepository.insertMessageIfAbsent(incomingMsg)
                if (inserted && !isThreadOpen) {
                    identityTrustRepository.incrementUnreadCount(peerId)
                }
                // Always send ACK_DELIVERED (idempotent for retries); upgrade to ACK_READ only when readReceiptsEnabled
                val profile = identityTrustRepository.observeLocalProfile().first()
                val ackType = if (isThreadOpen && profile.readReceiptsEnabled) {
                    EnvelopeType.ACK_READ
                } else {
                    EnvelopeType.ACK_DELIVERED
                }
                val ackEnvelope = ControlEnvelope(
                    type = ackType,
                    messageId = UUID.randomUUID().toString(),
                    senderDeviceId = localKeys.deviceId,
                    timestampMs = now,
                    ack = AckPayload(messageIds = listOf(envelope.messageId))
                )
                runCatching {
                    socket.writeFrame(json.encodeToString(ackEnvelope).toByteArray(Charsets.UTF_8))
                }
            }

            EnvelopeType.ACK_DELIVERED -> {
                val ids = envelope.ack?.messageIds.orEmpty()
                ids.forEach { msgId ->
                    chatRepository.updateMessageStatus(msgId, MessageStatus.DELIVERED)
                }
            }

            EnvelopeType.ACK_READ -> {
                val ids = envelope.ack?.messageIds.orEmpty()
                ids.forEach { msgId ->
                    chatRepository.updateMessageStatus(msgId, MessageStatus.READ)
                }
            }

            EnvelopeType.REACTION -> {
                val payload = envelope.reaction ?: return
                chatRepository.addOrUpdateReaction(
                    messageId = payload.targetMessageId,
                    reaction = MessageReaction(
                        emoji = payload.emoji,
                        reactorDeviceId = peerId,
                        timestampMs = envelope.timestampMs
                    )
                )
            }

            EnvelopeType.TYPING -> {
                val payload = envelope.typing ?: return
                val updated = _typingIndicators.value.toMutableMap()
                updated[peerId] = TypingIndicator(
                    peerDeviceId = peerId,
                    isTyping = payload.isTyping,
                    updatedAtMs = System.currentTimeMillis()
                )
                _typingIndicators.value = updated
            }

            EnvelopeType.CALL_SIGNAL -> {
                val payload = envelope.callSignal ?: return
                _incomingCallSignals.emit(
                    IncomingCallSignalEvent(
                        peerDeviceId = peerId,
                        peerIpAddress = socket.peer.remoteIpAddress,
                        signal = payload
                    )
                )
            }

            EnvelopeType.FILE_OFFER -> {
                val offer = envelope.fileOffer ?: return
                _incomingFileOffers.emit(
                    IncomingFileOfferEvent(
                        peerDeviceId = peerId,
                        peerIpAddress = socket.peer.remoteIpAddress,
                        offer = offer,
                        timestampMs = envelope.timestampMs
                    )
                )
            }

            EnvelopeType.FILE_ACCEPT -> {
                val accept = envelope.fileAccept ?: return
                _incomingFileAccepts.emit(
                    IncomingFileAcceptEvent(
                        peerDeviceId = peerId,
                        peerIpAddress = socket.peer.remoteIpAddress,
                        accept = accept
                    )
                )
            }

            EnvelopeType.FILE_CANCEL -> {
                val cancel = envelope.fileCancel ?: return
                _incomingFileCancels.emit(
                    IncomingFileCancelEvent(
                        peerDeviceId = peerId,
                        cancel = cancel
                    )
                )
            }

            EnvelopeType.PEER_PROFILE_UPDATE -> {
                val update = envelope.profileUpdate ?: return
                identityTrustRepository.upsertDiscoveredPeer(
                    deviceId = peerId,
                    displayName = update.displayName,
                    deviceTag = update.deviceTag,
                    avatarColor = update.avatarColor,
                    ed25519PublicKeyBase64 = socket.peer.ed25519PublicKeyBase64,
                    ipAddress = socket.peer.remoteIpAddress,
                    controlPort = update.controlPort,
                    filePort = update.filePort,
                    seenAtMs = System.currentTimeMillis()
                )
            }
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000
    }
}
