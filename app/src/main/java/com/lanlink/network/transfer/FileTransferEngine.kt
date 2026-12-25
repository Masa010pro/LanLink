package com.lanlink.network.transfer

import android.net.Network
import com.lanlink.data.local.db.FileTransferEntity
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.repository.TransferRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.FileAcceptPayload
import com.lanlink.domain.model.FileAttachmentMetadata
import com.lanlink.domain.model.FileCancelPayload
import com.lanlink.domain.model.FileOfferPayload
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferDirection
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.TransferState
import com.lanlink.domain.model.VideoNoteMetadata
import com.lanlink.domain.model.VoiceNoteMetadata
import com.lanlink.domain.security.LanAddressValidator
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.control.IncomingFileAcceptEvent
import com.lanlink.network.control.IncomingFileCancelEvent
import com.lanlink.network.control.IncomingFileOfferEvent
import com.lanlink.network.security.EncryptedLanSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class TransferStreamRequest(
    val transferId: String,
    val resumeOffsetBytes: Long
)

@Serializable
private data class TransferStreamHeader(
    val ok: Boolean,
    val transferId: String,
    val totalBytes: Long,
    val resumeOffsetBytes: Long,
    val sha256Hex: String,
    val error: String? = null
)

/**
 * High-Speed Encrypted Chunked LAN File & Media Transfer Engine.
 *
 * Architecture:
 * - Dedicated TCP ServerSocket completely separate from [ControlChannelEngine] so large 4K videos
 *   or raw graphics never stall chat messages, ACKs, or WebRTC call signals.
 * - Transfers files in original quality (no forced compression) using 128 KB encrypted chunks
 *   (configurable 64 KB – 256 KB).
 * - Supports byte-offset resume (`resumeOffsetBytes`), SHA-256 integrity verification, user
 *   Cancel / Retry, live speed (MB/s) reporting, and mid-transfer Wi-Fi drop recovery.
 */
class FileTransferEngine(
    private val identityTrustRepository: IdentityTrustRepository,
    private val chatRepository: ChatRepository,
    private val transferRepository: TransferRepository,
    private val fileStorage: LanFileStorage,
    private val controlChannel: ControlChannelEngine,
    private val externalScope: CoroutineScope,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    private val allowLoopbackForTests: Boolean = false
) {
    init {
        require(chunkSizeBytes in MIN_CHUNK_SIZE_BYTES..MAX_CHUNK_SIZE_BYTES) {
            "Chunk size must be between 64 KB and 256 KB"
        }
    }

    private val engineJob = SupervisorJob(externalScope.coroutineContext[Job])
    private val scope = CoroutineScope(Dispatchers.IO + engineJob)
    private val json = Json { ignoreUnknownKeys = true }

    private val _listeningPort = MutableStateFlow(0)
    val listeningPort: StateFlow<Int> = _listeningPort.asStateFlow()

    private val _activeTransfers = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    val activeTransfers: StateFlow<Map<String, TransferProgress>> = _activeTransfers.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var activeWifiNetwork: Network? = null

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeSockets = ConcurrentHashMap<String, EncryptedLanSocket>()
    private val pendingIncomingOffers = ConcurrentHashMap<String, IncomingFileOfferEvent>()

    init {
        controlChannel.setFilePortProvider { _listeningPort.value }
        subscribeControlEvents()
    }

    private fun subscribeControlEvents() {
        scope.launch {
            controlChannel.incomingFileOffers.collect { event ->
                handleIncomingFileOffer(event)
            }
        }
        scope.launch {
            controlChannel.incomingFileAccepts.collect { event ->
                handleIncomingFileAccept(event)
            }
        }
        scope.launch {
            controlChannel.incomingFileCancels.collect { event ->
                handleIncomingFileCancel(event)
            }
        }
    }

    @Synchronized
    fun startServer(bindIpv4: String, wifiNetwork: Network? = null): Int {
        stopServer(markInFlightPaused = false)
        if (!LanAddressValidator.isAllowedLanIpv4(bindIpv4, allowLoopbackForTests)) {
            throw IllegalArgumentException("Refusing to bind file server to non-LAN address: $bindIpv4")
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
                val raw = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                launch { handleIncomingDownloadClient(raw) }
            }
        }
        return port
    }

    @Synchronized
    fun stopServer(markInFlightPaused: Boolean = true) {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _listeningPort.value = 0
        activeWifiNetwork = null

        val socketsToClose = activeSockets.values.toList()
        activeSockets.clear()
        socketsToClose.forEach { runCatching { it.close() } }

        val jobsToCancel = activeJobs.toMap()
        activeJobs.clear()
        jobsToCancel.forEach { (transferId, job) ->
            job.cancel()
            if (markInFlightPaused) {
                scope.launch { markTransferPausedOffline(transferId, "Wi-Fi connection interrupted") }
            }
        }
    }

    fun shutdown() {
        stopServer(markInFlightPaused = true)
        engineJob.cancelChildren()
    }

    /**
     * Called when Discovery detects a peer has come back online (or reconnected with a new IP).
     * Automatically re-offers queued outgoing transfers and resumes paused incoming transfers.
     */
    fun onPeerOnline(peerDeviceId: String, ipAddress: String, filePort: Int) {
        scope.launch {
            if (identityTrustRepository.isPeerBlocked(peerDeviceId)) return@launch
            val resumable = transferRepository.getResumableTransfersForPeer(peerDeviceId)
            for (record in resumable) {
                if (activeJobs.containsKey(record.transferId)) continue
                when (record.direction) {
                    TransferDirection.OUTGOING -> {
                        val msg = chatRepository.getMessage(record.messageId)
                        val offer = FileOfferPayload(
                            transferId = record.transferId,
                            messageId = record.messageId,
                            messageType = msg?.type ?: MessageType.FILE,
                            fileName = record.fileName,
                            mimeType = record.mimeType,
                            fileSizeBytes = record.totalBytes,
                            sha256Hex = record.sha256Hex,
                            senderFilePort = _listeningPort.value,
                            voiceNote = msg?.voiceNote,
                            videoNote = msg?.videoNote
                        )
                        controlChannel.sendFileOffer(peerDeviceId, offer)
                    }
                    TransferDirection.INCOMING -> {
                        val targetPort = if (filePort > 0) filePort else (record.remoteFilePort ?: 0)
                        if (targetPort > 0) {
                            startIncomingDownload(
                                transferId = record.transferId,
                                peerDeviceId = peerDeviceId,
                                senderIp = ipAddress,
                                senderFilePort = targetPort
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Initiates an outgoing file, image, video, voice note, or circular video note transfer.
     * Preserves original quality and computes SHA-256 before offering.
     */
    suspend fun sendFile(
        peerDeviceId: String,
        sourceUriOrPath: String,
        messageType: MessageType? = null,
        voiceNote: VoiceNoteMetadata? = null,
        videoNote: VideoNoteMetadata? = null
    ): TransferProgress = withContext(Dispatchers.IO) {
        val keys = identityTrustRepository.getIdentityKeys()
        val resolved = fileStorage.inspectFile(sourceUriOrPath)
        val inferredType = messageType ?: when {
            voiceNote != null -> MessageType.VOICE_NOTE
            videoNote != null -> MessageType.CIRCULAR_VIDEO_NOTE
            resolved.mimeType.startsWith("image/") -> MessageType.IMAGE
            resolved.mimeType.startsWith("video/") -> MessageType.VIDEO
            else -> MessageType.FILE
        }

        val now = System.currentTimeMillis()
        val transferId = UUID.randomUUID().toString()
        val messageId = UUID.randomUUID().toString()

        val chatMessage = ChatMessage(
            messageId = messageId,
            peerDeviceId = peerDeviceId,
            senderDeviceId = keys.deviceId,
            isOutgoing = true,
            type = inferredType,
            status = MessageStatus.QUEUED,
            createdAtMs = now,
            updatedAtMs = now,
            voiceNote = voiceNote,
            videoNote = videoNote,
            attachment = FileAttachmentMetadata(
                transferId = transferId,
                fileName = resolved.fileName,
                mimeType = resolved.mimeType,
                fileSizeBytes = resolved.sizeBytes,
                sha256Hex = resolved.sha256Hex,
                localFileUri = resolved.uriString
            )
        )
        chatRepository.insertMessageIfAbsent(chatMessage)

        val entity = FileTransferEntity(
            transferId = transferId,
            messageId = messageId,
            peerDeviceId = peerDeviceId,
            direction = TransferDirection.OUTGOING,
            fileName = resolved.fileName,
            mimeType = resolved.mimeType,
            bytesTransferred = 0L,
            totalBytes = resolved.sizeBytes,
            sha256Hex = resolved.sha256Hex,
            state = TransferState.QUEUED,
            sourceOrTargetUri = resolved.uriString,
            partialFilePath = null,
            remoteFilePort = null,
            errorReason = null,
            createdAtMs = now,
            updatedAtMs = now
        )
        transferRepository.upsertRecord(entity)

        val progress = TransferProgress(
            transferId = transferId,
            messageId = messageId,
            peerDeviceId = peerDeviceId,
            direction = TransferDirection.OUTGOING,
            fileName = resolved.fileName,
            mimeType = resolved.mimeType,
            bytesTransferred = 0L,
            totalBytes = resolved.sizeBytes,
            speedMBps = 0.0,
            state = TransferState.QUEUED,
            sha256Hex = resolved.sha256Hex,
            localUri = resolved.uriString
        )
        emitProgress(progress)

        if (identityTrustRepository.isPeerBlocked(peerDeviceId)) {
            val failed = progress.copy(state = TransferState.FAILED, errorReason = "Peer is blocked")
            transferRepository.updateProgress(transferId, 0L, TransferState.FAILED, failed.errorReason)
            chatRepository.updateMessageStatus(messageId, MessageStatus.FAILED)
            emitProgress(failed)
            return@withContext failed
        }

        val offer = FileOfferPayload(
            transferId = transferId,
            messageId = messageId,
            messageType = inferredType,
            fileName = resolved.fileName,
            mimeType = resolved.mimeType,
            fileSizeBytes = resolved.sizeBytes,
            sha256Hex = resolved.sha256Hex,
            senderFilePort = _listeningPort.value,
            voiceNote = voiceNote,
            videoNote = videoNote
        )
        controlChannel.sendFileOffer(peerDeviceId, offer)
        progress
    }

    /**
     * Explicitly accepts a pending incoming transfer (for NEW peers or manual accept mode).
     */
    suspend fun acceptIncomingTransfer(transferId: String) {
        val offerEvent = pendingIncomingOffers[transferId]
        val record = transferRepository.getTransferRecord(transferId) ?: return
        if (identityTrustRepository.isPeerBlocked(record.peerDeviceId)) return

        val partialFile = fileStorage.getPartialTransferFile(transferId)
        val resumeOffset = if (partialFile.exists() && partialFile.length() <= record.totalBytes) {
            partialFile.length()
        } else {
            0L
        }

        controlChannel.sendFileAccept(
            peerDeviceId = record.peerDeviceId,
            accept = FileAcceptPayload(
                transferId = transferId,
                accepted = true,
                resumeOffsetBytes = resumeOffset,
                receiverFilePort = _listeningPort.value
            )
        )

        val peer = identityTrustRepository.getPeer(record.peerDeviceId)
        val senderIp = offerEvent?.peerIpAddress ?: peer?.ipAddress ?: return
        val senderFilePort = offerEvent?.offer?.senderFilePort ?: record.remoteFilePort ?: peer?.filePort ?: return
        if (senderFilePort <= 0) return

        startIncomingDownload(
            transferId = transferId,
            peerDeviceId = record.peerDeviceId,
            senderIp = senderIp,
            senderFilePort = senderFilePort
        )
    }

    suspend fun declineIncomingTransfer(transferId: String) {
        pendingIncomingOffers.remove(transferId)
        val record = transferRepository.getTransferRecord(transferId) ?: return
        transferRepository.updateProgress(transferId, record.bytesTransferred, TransferState.CANCELLED, "Declined by user")
        chatRepository.updateMessageStatus(record.messageId, MessageStatus.FAILED)
        controlChannel.sendFileAccept(
            peerDeviceId = record.peerDeviceId,
            accept = FileAcceptPayload(
                transferId = transferId,
                accepted = false,
                rejectReason = "Declined by user"
            )
        )
        updateMapState(transferId, TransferState.CANCELLED, record.bytesTransferred, 0.0, "Declined by user")
    }

    suspend fun cancelTransfer(transferId: String) {
        activeJobs.remove(transferId)?.cancel()
        activeSockets.remove(transferId)?.let { runCatching { it.close() } }
        pendingIncomingOffers.remove(transferId)

        val record = transferRepository.getTransferRecord(transferId) ?: return
        transferRepository.updateProgress(transferId, record.bytesTransferred, TransferState.CANCELLED, "Cancelled")
        chatRepository.updateMessageStatus(record.messageId, MessageStatus.FAILED)
        if (record.direction == TransferDirection.INCOMING) {
            fileStorage.deleteFileQuietly(record.partialFilePath)
        }
        controlChannel.sendFileCancel(
            peerDeviceId = record.peerDeviceId,
            cancel = FileCancelPayload(transferId = transferId, reason = "Cancelled by user")
        )
        updateMapState(transferId, TransferState.CANCELLED, record.bytesTransferred, 0.0, "Cancelled")
    }

    suspend fun retryTransfer(transferId: String) {
        val record = transferRepository.getTransferRecord(transferId) ?: return
        val peer = identityTrustRepository.getPeer(record.peerDeviceId) ?: return
        if (identityTrustRepository.isPeerBlocked(record.peerDeviceId)) return

        when (record.direction) {
            TransferDirection.OUTGOING -> {
                val msg = chatRepository.getMessage(record.messageId)
                transferRepository.updateProgress(transferId, record.bytesTransferred, TransferState.QUEUED, null)
                updateMapState(transferId, TransferState.QUEUED, record.bytesTransferred, 0.0, null)
                controlChannel.sendFileOffer(
                    peerDeviceId = record.peerDeviceId,
                    offer = FileOfferPayload(
                        transferId = record.transferId,
                        messageId = record.messageId,
                        messageType = msg?.type ?: MessageType.FILE,
                        fileName = record.fileName,
                        mimeType = record.mimeType,
                        fileSizeBytes = record.totalBytes,
                        sha256Hex = record.sha256Hex,
                        senderFilePort = _listeningPort.value,
                        voiceNote = msg?.voiceNote,
                        videoNote = msg?.videoNote
                    )
                )
            }
            TransferDirection.INCOMING -> {
                val ip = peer.ipAddress ?: return
                val port = record.remoteFilePort ?: peer.filePort ?: return
                if (port > 0) {
                    startIncomingDownload(transferId, record.peerDeviceId, ip, port)
                }
            }
        }
    }

    // =========================================================================
    // Incoming Control Signal Handlers
    // =========================================================================

    private suspend fun handleIncomingFileOffer(event: IncomingFileOfferEvent) {
        if (identityTrustRepository.isPeerBlocked(event.peerDeviceId)) return
        val offer = event.offer
        pendingIncomingOffers[offer.transferId] = event

        val partialFile = fileStorage.getPartialTransferFile(offer.transferId)
        val existingBytes = if (partialFile.exists()) partialFile.length().coerceAtMost(offer.fileSizeBytes) else 0L

        val trustState = identityTrustRepository.getTrustState(event.peerDeviceId)
        val profile = identityTrustRepository.observeLocalProfile().first()
        val shouldAutoAccept = trustState == PeerTrustState.TRUSTED && profile.autoAcceptTrustedFiles

        val initialState = if (shouldAutoAccept) TransferState.QUEUED else TransferState.PENDING_APPROVAL
        val now = System.currentTimeMillis()

        val incomingMsg = ChatMessage(
            messageId = offer.messageId,
            peerDeviceId = event.peerDeviceId,
            senderDeviceId = event.peerDeviceId,
            isOutgoing = false,
            type = offer.messageType,
            status = MessageStatus.DELIVERED,
            createdAtMs = event.timestampMs,
            updatedAtMs = now,
            voiceNote = offer.voiceNote,
            videoNote = offer.videoNote,
            attachment = FileAttachmentMetadata(
                transferId = offer.transferId,
                fileName = offer.fileName,
                mimeType = offer.mimeType,
                fileSizeBytes = offer.fileSizeBytes,
                sha256Hex = offer.sha256Hex,
                localFileUri = null
            )
        )
        val inserted = chatRepository.insertMessageIfAbsent(incomingMsg)
        if (inserted) {
            identityTrustRepository.incrementUnreadCount(event.peerDeviceId)
        }

        val existingRecord = transferRepository.getTransferRecord(offer.transferId)
        if (existingRecord == null) {
            transferRepository.upsertRecord(
                FileTransferEntity(
                    transferId = offer.transferId,
                    messageId = offer.messageId,
                    peerDeviceId = event.peerDeviceId,
                    direction = TransferDirection.INCOMING,
                    fileName = offer.fileName,
                    mimeType = offer.mimeType,
                    bytesTransferred = existingBytes,
                    totalBytes = offer.fileSizeBytes,
                    sha256Hex = offer.sha256Hex,
                    state = initialState,
                    sourceOrTargetUri = null,
                    partialFilePath = partialFile.absolutePath,
                    remoteFilePort = offer.senderFilePort,
                    errorReason = null,
                    createdAtMs = now,
                    updatedAtMs = now
                )
            )
        }

        emitProgress(
            TransferProgress(
                transferId = offer.transferId,
                messageId = offer.messageId,
                peerDeviceId = event.peerDeviceId,
                direction = TransferDirection.INCOMING,
                fileName = offer.fileName,
                mimeType = offer.mimeType,
                bytesTransferred = existingBytes,
                totalBytes = offer.fileSizeBytes,
                speedMBps = 0.0,
                state = initialState,
                sha256Hex = offer.sha256Hex
            )
        )

        if (shouldAutoAccept) {
            acceptIncomingTransfer(offer.transferId)
        }
    }

    private suspend fun handleIncomingFileAccept(event: IncomingFileAcceptEvent) {
        val accept = event.accept
        val record = transferRepository.getTransferRecord(accept.transferId) ?: return
        if (!accept.accepted) {
            transferRepository.updateProgress(
                accept.transferId,
                record.bytesTransferred,
                TransferState.CANCELLED,
                accept.rejectReason ?: "Rejected by peer"
            )
            chatRepository.updateMessageStatus(record.messageId, MessageStatus.FAILED)
            updateMapState(
                accept.transferId,
                TransferState.CANCELLED,
                record.bytesTransferred,
                0.0,
                accept.rejectReason
            )
        }
        // When accepted == true, receiver immediately connects to our file server port and streams from resumeOffsetBytes.
    }

    private suspend fun handleIncomingFileCancel(event: IncomingFileCancelEvent) {
        val transferId = event.cancel.transferId
        activeJobs.remove(transferId)?.cancel()
        activeSockets.remove(transferId)?.let { runCatching { it.close() } }
        pendingIncomingOffers.remove(transferId)
        val record = transferRepository.getTransferRecord(transferId) ?: return
        transferRepository.updateProgress(transferId, record.bytesTransferred, TransferState.CANCELLED, event.cancel.reason)
        chatRepository.updateMessageStatus(record.messageId, MessageStatus.FAILED)
        updateMapState(transferId, TransferState.CANCELLED, record.bytesTransferred, 0.0, event.cancel.reason)
    }

    // =========================================================================
    // Dedicated High-Speed Chunked TCP Server (Sender Side)
    // =========================================================================

    private suspend fun handleIncomingDownloadClient(rawSocket: Socket) {
        val remoteIp = rawSocket.inetAddress?.hostAddress.orEmpty()
        if (!LanAddressValidator.isAllowedLanIpv4(remoteIp, allowLoopbackForTests)) {
            runCatching { rawSocket.close() }
            return
        }
        var encrypted: EncryptedLanSocket? = null
        var transferId: String? = null
        try {
            rawSocket.sendBufferSize = SOCKET_BUFFER_BYTES
            rawSocket.receiveBufferSize = SOCKET_BUFFER_BYTES
            rawSocket.soTimeout = STREAM_SOCKET_TIMEOUT_MS

            val keys = identityTrustRepository.getIdentityKeys()
            val profile = identityTrustRepository.observeLocalProfile().first()
            encrypted = EncryptedLanSocket.handshakeAsServer(
                socket = rawSocket,
                localKeys = keys,
                localProfile = profile,
                localControlPort = controlChannel.listeningPort.value,
                localFilePort = _listeningPort.value,
                isPeerBlocked = { id -> identityTrustRepository.isPeerBlocked(id) }
            )

            val reqBytes = encrypted.readFrame() ?: return
            val request = json.decodeFromString<TransferStreamRequest>(reqBytes.decodeToString())
            transferId = request.transferId

            val record = transferRepository.getTransferRecord(request.transferId)
            if (record == null ||
                record.direction != TransferDirection.OUTGOING ||
                record.peerDeviceId != encrypted.peer.deviceId
            ) {
                val errHeader = TransferStreamHeader(
                    ok = false,
                    transferId = request.transferId,
                    totalBytes = 0L,
                    resumeOffsetBytes = 0L,
                    sha256Hex = "",
                    error = "Transfer not found or unauthorized"
                )
                encrypted.writeFrame(json.encodeToString(errHeader).toByteArray(Charsets.UTF_8))
                return
            }

            val sourceUri = record.sourceOrTargetUri ?: return
            val safeOffset = request.resumeOffsetBytes.coerceIn(0L, record.totalBytes)
            activeSockets[request.transferId] = encrypted

            val okHeader = TransferStreamHeader(
                ok = true,
                transferId = record.transferId,
                totalBytes = record.totalBytes,
                resumeOffsetBytes = safeOffset,
                sha256Hex = record.sha256Hex
            )
            encrypted.writeFrame(json.encodeToString(okHeader).toByteArray(Charsets.UTF_8))

            chatRepository.updateMessageStatus(record.messageId, MessageStatus.SENDING)
            transferRepository.updateProgress(record.transferId, safeOffset, TransferState.TRANSFERRING, null)
            emitProgressFromRecord(record, safeOffset, 0.0, TransferState.TRANSFERRING)

            val buffer = ByteArray(chunkSizeBytes)
            var bytesSent = safeOffset
            val startedNs = System.nanoTime()
            var lastEmitNs = startedNs

            fileStorage.openInputStream(sourceUri, offsetBytes = safeOffset).use { input ->
                while (bytesSent < record.totalBytes) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    val chunk = if (read == buffer.size) buffer else buffer.copyOf(read)
                    encrypted.writeFrame(chunk)
                    bytesSent += read

                    val nowNs = System.nanoTime()
                    if (nowNs - lastEmitNs >= PROGRESS_EMIT_INTERVAL_NS || bytesSent == record.totalBytes) {
                        val elapsedSec = ((nowNs - startedNs) / 1_000_000_000.0).coerceAtLeast(0.001)
                        val speedMBps = ((bytesSent - safeOffset) / (1024.0 * 1024.0)) / elapsedSec
                        emitProgressFromRecord(record, bytesSent, speedMBps, TransferState.TRANSFERRING)
                        transferRepository.updateProgress(record.transferId, bytesSent, TransferState.TRANSFERRING, null)
                        lastEmitNs = nowNs
                    }
                }
            }

            // Wait for receiver's SHA-256 verification ACK ("OK" or "HASH_MISMATCH")
            val verifyAck = encrypted.readFrame()?.decodeToString()
            if (verifyAck == VERIFY_OK) {
                transferRepository.markCompleted(record.transferId, sourceUri)
                chatRepository.updateMessageStatus(record.messageId, MessageStatus.DELIVERED)
                emitProgressFromRecord(record, record.totalBytes, 0.0, TransferState.COMPLETED)
            } else {
                val reason = verifyAck ?: "Connection closed before verification"
                markTransferPausedOffline(record.transferId, reason)
            }
        } catch (_: CancellationException) {
            // Cancelled cleanly
        } catch (e: Exception) {
            transferId?.let { id ->
                markTransferPausedOffline(id, e.message ?: "Stream interrupted")
            }
        } finally {
            transferId?.let { activeSockets.remove(it) }
            runCatching { encrypted?.close() }
            runCatching { rawSocket.close() }
        }
    }

    // =========================================================================
    // Dedicated High-Speed Chunked TCP Client (Receiver Side with Resume + SHA-256)
    // =========================================================================

    private fun startIncomingDownload(
        transferId: String,
        peerDeviceId: String,
        senderIp: String,
        senderFilePort: Int
    ) {
        if (activeJobs.containsKey(transferId)) return
        val job = scope.launch {
            var rawSocket: Socket? = null
            var encrypted: EncryptedLanSocket? = null
            val record = transferRepository.getTransferRecord(transferId) ?: return@launch
            try {
                if (!LanAddressValidator.isAllowedLanIpv4(senderIp, allowLoopbackForTests)) {
                    throw IOException("Rejected non-LAN transfer host: $senderIp")
                }

                val partialFile = fileStorage.getPartialTransferFile(transferId)
                val resumeOffset = if (partialFile.exists() && partialFile.length() <= record.totalBytes) {
                    partialFile.length()
                } else {
                    if (partialFile.exists()) partialFile.delete()
                    0L
                }

                val keys = identityTrustRepository.getIdentityKeys()
                val profile = identityTrustRepository.observeLocalProfile().first()
                rawSocket = Socket().apply {
                    activeWifiNetwork?.let { net -> runCatching { net.bindSocket(this) } }
                    receiveBufferSize = SOCKET_BUFFER_BYTES
                    sendBufferSize = SOCKET_BUFFER_BYTES
                    soTimeout = STREAM_SOCKET_TIMEOUT_MS
                    connect(InetSocketAddress(senderIp, senderFilePort), CONNECT_TIMEOUT_MS)
                }

                encrypted = EncryptedLanSocket.handshakeAsClient(
                    socket = rawSocket,
                    localKeys = keys,
                    localProfile = profile,
                    localControlPort = controlChannel.listeningPort.value,
                    localFilePort = _listeningPort.value,
                    isPeerBlocked = { id -> identityTrustRepository.isPeerBlocked(id) },
                    expectedPeerDeviceId = peerDeviceId
                )
                activeSockets[transferId] = encrypted

                val request = TransferStreamRequest(
                    transferId = transferId,
                    resumeOffsetBytes = resumeOffset
                )
                encrypted.writeFrame(json.encodeToString(request).toByteArray(Charsets.UTF_8))

                val headerBytes = encrypted.readFrame()
                    ?: throw IOException("Sender closed connection before stream header")
                val header = json.decodeFromString<TransferStreamHeader>(headerBytes.decodeToString())
                if (!header.ok) {
                    throw IOException(header.error ?: "Sender rejected transfer stream")
                }

                var bytesReceived = header.resumeOffsetBytes
                transferRepository.updateProgress(transferId, bytesReceived, TransferState.TRANSFERRING, null)
                emitProgressFromRecord(record, bytesReceived, 0.0, TransferState.TRANSFERRING)

                val startedNs = System.nanoTime()
                var lastEmitNs = startedNs

                RandomAccessFile(partialFile, "rw").use { raf ->
                    raf.seek(header.resumeOffsetBytes)
                    while (bytesReceived < header.totalBytes) {
                        if (!isActive) throw CancellationException("Transfer cancelled")
                        val chunk = encrypted.readFrame()
                            ?: throw IOException("Stream truncated at $bytesReceived / ${header.totalBytes}")
                        raf.write(chunk)
                        bytesReceived += chunk.size

                        val nowNs = System.nanoTime()
                        if (nowNs - lastEmitNs >= PROGRESS_EMIT_INTERVAL_NS || bytesReceived == header.totalBytes) {
                            val elapsedSec = ((nowNs - startedNs) / 1_000_000_000.0).coerceAtLeast(0.001)
                            val speedMBps = ((bytesReceived - header.resumeOffsetBytes) / (1024.0 * 1024.0)) / elapsedSec
                            emitProgressFromRecord(record, bytesReceived, speedMBps, TransferState.TRANSFERRING)
                            transferRepository.updateProgress(transferId, bytesReceived, TransferState.TRANSFERRING, null)
                            lastEmitNs = nowNs
                        }
                    }
                    raf.fd.sync()
                }

                // Verify SHA-256 integrity
                emitProgressFromRecord(record, bytesReceived, 0.0, TransferState.VERIFYING_HASH)
                transferRepository.updateProgress(transferId, bytesReceived, TransferState.VERIFYING_HASH, null)

                val actualSha256 = fileStorage.computeSha256(partialFile)
                if (!actualSha256.equals(header.sha256Hex, ignoreCase = true)) {
                    encrypted.writeFrame(VERIFY_HASH_MISMATCH.toByteArray(Charsets.UTF_8))
                    partialFile.delete()
                    val reason = "SHA-256 verification failed"
                    transferRepository.updateProgress(transferId, 0L, TransferState.FAILED, reason)
                    emitProgressFromRecord(record, 0L, 0.0, TransferState.FAILED, errorReason = reason)
                    return@launch
                }

                val msg = chatRepository.getMessage(record.messageId)
                val isInlineNote = msg?.type == MessageType.VOICE_NOTE ||
                    msg?.type == MessageType.CIRCULAR_VIDEO_NOTE
                val exportToGallery = !isInlineNote && profile.saveToGallery
                val exportToDownloads = !isInlineNote && profile.saveToFiles
                val finalLocalUri = fileStorage.finalizeReceivedFile(
                    partialFile = partialFile,
                    transferId = transferId,
                    fileName = record.fileName,
                    mimeType = record.mimeType,
                    exportToDownloads = exportToDownloads,
                    exportToGallery = exportToGallery
                )

                encrypted.writeFrame(VERIFY_OK.toByteArray(Charsets.UTF_8))
                transferRepository.markCompleted(transferId, finalLocalUri)
                chatRepository.updateAttachmentLocalUri(record.messageId, finalLocalUri)
                pendingIncomingOffers.remove(transferId)
                emitProgressFromRecord(
                    record = record,
                    bytes = header.totalBytes,
                    speedMBps = 0.0,
                    state = TransferState.COMPLETED,
                    localUriOverride = finalLocalUri
                )
            } catch (_: CancellationException) {
                // Handled by cancelTransfer or stopServer
            } catch (e: Exception) {
                markTransferPausedOffline(transferId, e.message ?: "Network interrupted")
            } finally {
                activeJobs.remove(transferId)
                activeSockets.remove(transferId)
                runCatching { encrypted?.close() }
                runCatching { rawSocket?.close() }
            }
        }
        activeJobs[transferId] = job
    }

    private suspend fun markTransferPausedOffline(transferId: String, reason: String) {
        val record = transferRepository.getTransferRecord(transferId) ?: return
        if (record.state == TransferState.COMPLETED || record.state == TransferState.CANCELLED) return
        val currentBytes = if (record.direction == TransferDirection.INCOMING) {
            val part = fileStorage.getPartialTransferFile(transferId)
            if (part.exists()) part.length() else record.bytesTransferred
        } else {
            record.bytesTransferred
        }
        transferRepository.updateProgress(transferId, currentBytes, TransferState.PAUSED_OFFLINE, reason)
        emitProgressFromRecord(record, currentBytes, 0.0, TransferState.PAUSED_OFFLINE, errorReason = reason)
    }

    private fun emitProgressFromRecord(
        record: FileTransferEntity,
        bytes: Long,
        speedMBps: Double,
        state: TransferState,
        localUriOverride: String? = null,
        errorReason: String? = null
    ) {
        emitProgress(
            TransferProgress(
                transferId = record.transferId,
                messageId = record.messageId,
                peerDeviceId = record.peerDeviceId,
                direction = record.direction,
                fileName = record.fileName,
                mimeType = record.mimeType,
                bytesTransferred = bytes,
                totalBytes = record.totalBytes,
                speedMBps = speedMBps,
                state = state,
                sha256Hex = record.sha256Hex,
                localUri = localUriOverride ?: record.sourceOrTargetUri,
                errorReason = errorReason
            )
        )
    }

    private fun emitProgress(progress: TransferProgress) {
        val updated = _activeTransfers.value.toMutableMap()
        updated[progress.transferId] = progress
        _activeTransfers.value = updated
    }

    private fun updateMapState(
        transferId: String,
        state: TransferState,
        bytes: Long,
        speedMBps: Double,
        errorReason: String?
    ) {
        val existing = _activeTransfers.value[transferId] ?: return
        emitProgress(
            existing.copy(
                state = state,
                bytesTransferred = bytes,
                speedMBps = speedMBps,
                errorReason = errorReason
            )
        )
    }

    companion object {
        const val MIN_CHUNK_SIZE_BYTES = 64 * 1024
        const val DEFAULT_CHUNK_SIZE_BYTES = 128 * 1024
        const val MAX_CHUNK_SIZE_BYTES = 256 * 1024
        private const val SOCKET_BUFFER_BYTES = 512 * 1024
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val STREAM_SOCKET_TIMEOUT_MS = 15_000
        private const val PROGRESS_EMIT_INTERVAL_NS = 100_000_000L // 100ms UI updates
        private const val VERIFY_OK = "VERIFY_OK"
        private const val VERIFY_HASH_MISMATCH = "VERIFY_HASH_MISMATCH"
    }
}
