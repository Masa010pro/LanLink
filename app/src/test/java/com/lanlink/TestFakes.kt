package com.lanlink

import com.lanlink.data.local.db.FileTransferEntity
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.repository.TransferRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.data.storage.ResolvedSourceFile
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.DeviceIdentityKeys
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.MessageReaction
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.TransferState
import com.lanlink.domain.security.LanCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

class InMemoryIdentityTrustRepository(
    displayName: String,
    deviceTag: String = "Test Device",
    private val keys: DeviceIdentityKeys = LanCrypto.generateIdentityKeys()
) : IdentityTrustRepository {

    private val profileFlow = MutableStateFlow(
        LocalProfile(
            deviceId = keys.deviceId,
            instanceUuid = keys.instanceUuid,
            displayName = displayName,
            deviceTag = deviceTag,
            avatarColor = AvatarColorPreset.SKY_INDIGO,
            publicKeyFingerprintHex = keys.publicKeyFingerprintHex,
            isDiscoverable = true,
            autoAcceptTrustedFiles = true,
            autoAcceptTrustedCalls = false,
            isOnboarded = true
        )
    )

    private val peersMap = ConcurrentHashMap<String, LanPeer>()
    private val peersFlow = MutableStateFlow<List<LanPeer>>(emptyList())

    override suspend fun getIdentityKeys(): DeviceIdentityKeys = keys
    override fun observeLocalProfile(): Flow<LocalProfile> = profileFlow

    override suspend fun saveLocalProfile(
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        markOnboarded: Boolean
    ) {
        profileFlow.value = profileFlow.value.copy(
            displayName = displayName,
            deviceTag = deviceTag,
            avatarColor = avatarColor,
            isOnboarded = markOnboarded || profileFlow.value.isOnboarded
        )
    }

    override suspend fun setAvatarPhotoPath(path: String?) {
        profileFlow.value = profileFlow.value.copy(avatarPhotoPath = path)
    }

    override suspend fun setDiscoverable(discoverable: Boolean) {
        profileFlow.value = profileFlow.value.copy(isDiscoverable = discoverable)
    }

    override suspend fun setAutoAcceptTrustedFiles(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(autoAcceptTrustedFiles = enabled)
    }

    override suspend fun setAutoAcceptTrustedCalls(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(autoAcceptTrustedCalls = enabled)
    }

    override suspend fun setReadReceipts(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(readReceiptsEnabled = enabled)
    }

    override suspend fun setNotificationsMaster(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(
            notifications = profileFlow.value.notifications.copy(masterEnabled = enabled)
        )
    }

    override suspend fun setNotificationCategory(
        category: com.lanlink.domain.model.NotificationCategory,
        enabled: Boolean
    ) {
        val n = profileFlow.value.notifications
        val updated = when (category) {
            com.lanlink.domain.model.NotificationCategory.CALLS -> n.copy(calls = enabled)
            com.lanlink.domain.model.NotificationCategory.MESSAGES -> n.copy(messages = enabled)
            com.lanlink.domain.model.NotificationCategory.IMAGES -> n.copy(images = enabled)
            com.lanlink.domain.model.NotificationCategory.MEDIA -> n.copy(media = enabled)
            com.lanlink.domain.model.NotificationCategory.FILES -> n.copy(files = enabled)
            com.lanlink.domain.model.NotificationCategory.OTHERS -> n.copy(others = enabled)
        }
        profileFlow.value = profileFlow.value.copy(notifications = updated)
    }

    override suspend fun setCallBackgroundPath(isVideo: Boolean, path: String?) {
        profileFlow.value = if (isVideo) {
            profileFlow.value.copy(videoCallBgPath = path)
        } else {
            profileFlow.value.copy(audioCallBgPath = path)
        }
    }

    override suspend fun setKeepInBackground(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(keepInBackground = enabled)
    }

    override suspend fun setAutoScan(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(autoScan = enabled)
    }

    override suspend fun setVideoQuality(quality: com.lanlink.domain.model.CallVideoQuality) {
        profileFlow.value = profileFlow.value.copy(videoQuality = quality)
    }

    override suspend fun setAudioQuality(quality: com.lanlink.domain.model.CallAudioQuality) {
        profileFlow.value = profileFlow.value.copy(audioQuality = quality)
    }

    override suspend fun setSaveToGallery(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(saveToGallery = enabled)
    }

    override suspend fun setSaveToFiles(enabled: Boolean) {
        profileFlow.value = profileFlow.value.copy(saveToFiles = enabled)
    }

    override suspend fun setThemeMode(mode: com.lanlink.domain.model.ThemeMode) {
        profileFlow.value = profileFlow.value.copy(themeMode = mode)
    }

    override fun observePeers(): Flow<List<LanPeer>> = peersFlow
    override fun observePeer(deviceId: String): Flow<LanPeer?> =
        peersFlow.map { list -> list.firstOrNull { it.deviceId == deviceId } }
    override fun observePeersByTrust(trustState: PeerTrustState): Flow<List<LanPeer>> =
        peersFlow.map { list -> list.filter { it.trustState == trustState } }
    override suspend fun getPeer(deviceId: String): LanPeer? = peersMap[deviceId]
    override suspend fun getTrustState(deviceId: String): PeerTrustState =
        peersMap[deviceId]?.trustState ?: PeerTrustState.NEW
    override suspend fun isPeerBlocked(deviceId: String): Boolean =
        getTrustState(deviceId) == PeerTrustState.BLOCKED

    override suspend fun setPeerTrustState(deviceId: String, trustState: PeerTrustState) {
        val existing = peersMap[deviceId] ?: return
        peersMap[deviceId] = existing.copy(trustState = trustState)
        publishPeers()
    }

    override suspend fun upsertDiscoveredPeer(
        deviceId: String,
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        ed25519PublicKeyBase64: String,
        ipAddress: String,
        controlPort: Int,
        filePort: Int,
        seenAtMs: Long
    ): Boolean {
        val pubBytes = LanCrypto.decodeBase64(ed25519PublicKeyBase64)
        if (LanCrypto.deriveShortDeviceId(pubBytes) != deviceId) return false
        val fp = LanCrypto.sha256Hex(pubBytes)
        val existing = peersMap[deviceId]
        if (existing != null && existing.publicKeyFingerprintHex != fp) return false

        peersMap[deviceId] = LanPeer(
            deviceId = deviceId,
            displayName = displayName,
            deviceTag = deviceTag,
            avatarColor = avatarColor,
            ed25519PublicKeyBase64 = ed25519PublicKeyBase64,
            publicKeyFingerprintHex = fp,
            trustState = existing?.trustState ?: PeerTrustState.NEW,
            ipAddress = ipAddress,
            controlPort = controlPort,
            filePort = filePort,
            isOnline = true,
            lastSeenAtMs = seenAtMs,
            unreadCount = existing?.unreadCount ?: 0
        )
        publishPeers()
        return true
    }

    override suspend fun markPeerOffline(deviceId: String, nowMs: Long) {
        peersMap[deviceId]?.let {
            peersMap[deviceId] = it.copy(isOnline = false, lastSeenAtMs = nowMs)
            publishPeers()
        }
    }

    override suspend fun markAllPeersOffline() {
        peersMap.keys.forEach { k -> peersMap[k] = peersMap[k]!!.copy(isOnline = false) }
        publishPeers()
    }

    override suspend fun incrementUnreadCount(deviceId: String) {
        peersMap[deviceId]?.let {
            peersMap[deviceId] = it.copy(unreadCount = it.unreadCount + 1)
            publishPeers()
        }
    }

    override suspend fun clearUnreadCount(deviceId: String) {
        peersMap[deviceId]?.let {
            peersMap[deviceId] = it.copy(unreadCount = 0)
            publishPeers()
        }
    }

    private fun publishPeers() {
        peersFlow.value = peersMap.values.sortedByDescending { it.lastSeenAtMs }
    }
}

class InMemoryChatRepository : ChatRepository {
    private val messages = ConcurrentHashMap<String, ChatMessage>()
    private val allFlow = MutableStateFlow<List<ChatMessage>>(emptyList())

    override fun observeMessages(peerDeviceId: String): Flow<List<ChatMessage>> =
        allFlow.map { list -> list.filter { it.peerDeviceId == peerDeviceId }.sortedBy { it.createdAtMs } }

    override fun observeLatestMessagePerPeer(): Flow<Map<String, ChatMessage>> =
        allFlow.map { list ->
            list.groupBy { it.peerDeviceId }
                .mapValues { (_, msgs) -> msgs.maxBy { it.createdAtMs } }
        }

    override suspend fun getMessage(messageId: String): ChatMessage? = messages[messageId]

    override suspend fun insertMessageIfAbsent(message: ChatMessage): Boolean {
        val prev = messages.putIfAbsent(message.messageId, message)
        if (prev == null) {
            publish()
            return true
        }
        return false
    }

    override suspend fun updateMessageStatus(messageId: String, status: MessageStatus, updatedAtMs: Long) {
        val existing = messages[messageId] ?: return
        if (existing.status == MessageStatus.READ && status != MessageStatus.READ) return
        if (existing.status == MessageStatus.DELIVERED && status == MessageStatus.SENT) return
        messages[messageId] = existing.copy(status = status, updatedAtMs = updatedAtMs)
        publish()
    }

    override suspend fun getQueuedMessagesForPeer(peerDeviceId: String): List<ChatMessage> =
        messages.values
            .filter { it.peerDeviceId == peerDeviceId && it.isOutgoing && it.status == MessageStatus.QUEUED }
            .sortedBy { it.createdAtMs }

    override suspend fun addOrUpdateReaction(messageId: String, reaction: MessageReaction) {
        val existing = messages[messageId] ?: return
        val updated = existing.reactions
            .filterNot { it.reactorDeviceId == reaction.reactorDeviceId }
            .plus(reaction)
        messages[messageId] = existing.copy(reactions = updated)
        publish()
    }

    override suspend fun updateAttachmentLocalUri(messageId: String, localUri: String) {
        val existing = messages[messageId] ?: return
        val att = existing.attachment ?: return
        messages[messageId] = existing.copy(attachment = att.copy(localFileUri = localUri))
        publish()
    }

    override suspend fun markIncomingThreadRead(peerDeviceId: String): List<String> {
        val ids = messages.values
            .filter { it.peerDeviceId == peerDeviceId && !it.isOutgoing && it.status != MessageStatus.READ }
            .map { it.messageId }
        ids.forEach { id ->
            messages[id] = messages[id]!!.copy(status = MessageStatus.READ)
        }
        if (ids.isNotEmpty()) publish()
        return ids
    }

    fun snapshotAll(): List<ChatMessage> = messages.values.sortedBy { it.createdAtMs }

    private fun publish() {
        allFlow.value = messages.values.sortedBy { it.createdAtMs }
    }
}

class InMemoryTransferRepository : TransferRepository {
    private val map = ConcurrentHashMap<String, FileTransferEntity>()
    private val flow = MutableStateFlow<List<FileTransferEntity>>(emptyList())

    override fun observeAllTransfers(): Flow<List<TransferProgress>> =
        flow.map { list -> list.map { it.toProgress() } }

    override fun observeTransfersForPeer(peerDeviceId: String): Flow<List<TransferProgress>> =
        flow.map { list -> list.filter { it.peerDeviceId == peerDeviceId }.map { it.toProgress() } }

    override suspend fun getTransferRecord(transferId: String): FileTransferEntity? = map[transferId]

    override suspend fun getResumableTransfersForPeer(peerDeviceId: String): List<FileTransferEntity> =
        map.values.filter {
            it.peerDeviceId == peerDeviceId &&
                (it.state == TransferState.QUEUED || it.state == TransferState.PAUSED_OFFLINE)
        }

    override suspend fun upsertRecord(record: FileTransferEntity) {
        map[record.transferId] = record
        flow.value = map.values.toList()
    }

    override suspend fun updateProgress(
        transferId: String,
        bytesTransferred: Long,
        state: TransferState,
        errorReason: String?
    ) {
        val rec = map[transferId] ?: return
        map[transferId] = rec.copy(
            bytesTransferred = bytesTransferred,
            state = state,
            errorReason = errorReason,
            updatedAtMs = System.currentTimeMillis()
        )
        flow.value = map.values.toList()
    }

    override suspend fun markCompleted(transferId: String, localUri: String) {
        val rec = map[transferId] ?: return
        map[transferId] = rec.copy(
            bytesTransferred = rec.totalBytes,
            state = TransferState.COMPLETED,
            sourceOrTargetUri = localUri,
            errorReason = null,
            updatedAtMs = System.currentTimeMillis()
        )
        flow.value = map.values.toList()
    }

    private fun FileTransferEntity.toProgress() = TransferProgress(
        transferId = transferId,
        messageId = messageId,
        peerDeviceId = peerDeviceId,
        direction = direction,
        fileName = fileName,
        mimeType = mimeType,
        bytesTransferred = bytesTransferred,
        totalBytes = totalBytes,
        speedMBps = 0.0,
        state = state,
        sha256Hex = sha256Hex,
        localUri = sourceOrTargetUri,
        errorReason = errorReason
    )
}

class TempDirFileStorage(private val rootDir: File) : LanFileStorage {
    init {
        rootDir.mkdirs()
    }

    override fun getPartialTransferFile(transferId: String): File =
        File(File(rootDir, "partial").apply { mkdirs() }, "$transferId.part")

    override fun getVoiceNoteOutputFile(messageId: String): File =
        File(File(rootDir, "voice").apply { mkdirs() }, "$messageId.m4a")

    override fun getVideoNoteOutputFile(messageId: String): File =
        File(File(rootDir, "video").apply { mkdirs() }, "$messageId.mp4")

    override fun getReceivedMediaFile(transferId: String, fileName: String): File =
        File(File(rootDir, "received").apply { mkdirs() }, "${transferId}_$fileName")

    override suspend fun inspectFile(uriOrPath: String): ResolvedSourceFile {
        val f = File(uriOrPath)
        val hash = FileInputStream(f).use { LanCrypto.sha256Hex(it) }
        return ResolvedSourceFile(
            uriString = f.absolutePath,
            fileName = f.name,
            mimeType = "application/octet-stream",
            sizeBytes = f.length(),
            sha256Hex = hash
        )
    }

    override fun openInputStream(uriOrPath: String, offsetBytes: Long): InputStream {
        val raf = RandomAccessFile(File(uriOrPath), "r")
        if (offsetBytes > 0L) raf.seek(offsetBytes)
        return object : InputStream() {
            override fun read(): Int = raf.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
            override fun close() = raf.close()
        }
    }

    override suspend fun computeSha256(file: File): String =
        FileInputStream(file).use { LanCrypto.sha256Hex(it) }

    override suspend fun finalizeReceivedFile(
        partialFile: File,
        transferId: String,
        fileName: String,
        mimeType: String,
        exportToDownloads: Boolean,
        exportToGallery: Boolean
    ): String {
        val dest = getReceivedMediaFile(transferId, fileName)
        partialFile.copyTo(dest, overwrite = true)
        partialFile.delete()
        return dest.absolutePath
    }

    override suspend fun saveUserPickedImage(sourceUriString: String, targetName: String): String =
        sourceUriString

    override suspend fun exportExistingFileToDevice(
        sourcePathOrUri: String,
        fileName: String,
        mimeType: String
    ): String = sourcePathOrUri

    override suspend fun computeDiskUsage(
        videoCallsCount: Int,
        audioCallsCount: Int
    ): com.lanlink.domain.model.LocalUsageSummary = com.lanlink.domain.model.LocalUsageSummary(
        videoCallsCount = videoCallsCount,
        audioCallsCount = audioCallsCount
    )

    override suspend fun clearLocalMediaCache() = Unit

    override fun deleteFileQuietly(pathOrUri: String?) {
        if (pathOrUri != null) runCatching { File(pathOrUri).delete() }
    }
}
