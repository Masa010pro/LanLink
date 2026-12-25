package com.lanlink.data.repository

import com.lanlink.data.local.db.PeerDao
import com.lanlink.data.local.db.PeerEntity
import com.lanlink.data.local.prefs.IdentityDataStore
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.DeviceIdentityKeys
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.security.LanCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Manages the local device's one-time cryptographic identity, profile metadata,
 * and local Peer Trust/Block policies.
 */
interface IdentityTrustRepository {
    suspend fun getIdentityKeys(): DeviceIdentityKeys
    fun observeLocalProfile(): Flow<LocalProfile>
    suspend fun saveLocalProfile(
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        markOnboarded: Boolean = true
    )
    suspend fun setDiscoverable(discoverable: Boolean)
    suspend fun setAutoAcceptTrustedFiles(enabled: Boolean)
    suspend fun setAutoAcceptTrustedCalls(enabled: Boolean)

    fun observePeers(): Flow<List<LanPeer>>
    fun observePeer(deviceId: String): Flow<LanPeer?>
    fun observePeersByTrust(trustState: PeerTrustState): Flow<List<LanPeer>>
    suspend fun getPeer(deviceId: String): LanPeer?
    suspend fun getTrustState(deviceId: String): PeerTrustState
    suspend fun isPeerBlocked(deviceId: String): Boolean
    suspend fun setPeerTrustState(deviceId: String, trustState: PeerTrustState)

    suspend fun upsertDiscoveredPeer(
        deviceId: String,
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        ed25519PublicKeyBase64: String,
        ipAddress: String,
        controlPort: Int,
        filePort: Int,
        seenAtMs: Long
    ): Boolean

    suspend fun markPeerOffline(deviceId: String, nowMs: Long = System.currentTimeMillis())
    suspend fun markAllPeersOffline()
    suspend fun incrementUnreadCount(deviceId: String)
    suspend fun clearUnreadCount(deviceId: String)
}

class LocalIdentityTrustRepository(
    private val identityDataStore: IdentityDataStore,
    private val peerDao: PeerDao
) : IdentityTrustRepository {

    @Volatile
    private var cachedKeys: DeviceIdentityKeys? = null

    override suspend fun getIdentityKeys(): DeviceIdentityKeys {
        return cachedKeys ?: identityDataStore.getOrCreateIdentityKeys().also { cachedKeys = it }
    }

    override fun observeLocalProfile(): Flow<LocalProfile> = flow {
        val keys = getIdentityKeys()
        emitAll(identityDataStore.observeProfile(keys))
    }

    override suspend fun saveLocalProfile(
        displayName: String,
        deviceTag: String,
        avatarColor: AvatarColorPreset,
        markOnboarded: Boolean
    ) {
        getIdentityKeys()
        identityDataStore.saveProfile(displayName, deviceTag, avatarColor, markOnboarded)
    }

    override suspend fun setDiscoverable(discoverable: Boolean) {
        identityDataStore.setDiscoverable(discoverable)
    }

    override suspend fun setAutoAcceptTrustedFiles(enabled: Boolean) {
        identityDataStore.setAutoAcceptTrustedFiles(enabled)
    }

    override suspend fun setAutoAcceptTrustedCalls(enabled: Boolean) {
        identityDataStore.setAutoAcceptTrustedCalls(enabled)
    }

    override fun observePeers(): Flow<List<LanPeer>> =
        peerDao.observeAllPeers().map { list -> list.map { it.toDomain() } }

    override fun observePeer(deviceId: String): Flow<LanPeer?> =
        peerDao.observePeer(deviceId).map { it?.toDomain() }

    override fun observePeersByTrust(trustState: PeerTrustState): Flow<List<LanPeer>> =
        peerDao.observePeersByTrust(trustState).map { list -> list.map { it.toDomain() } }

    override suspend fun getPeer(deviceId: String): LanPeer? =
        peerDao.getPeer(deviceId)?.toDomain()

    override suspend fun getTrustState(deviceId: String): PeerTrustState =
        peerDao.getPeer(deviceId)?.trustState ?: PeerTrustState.NEW

    override suspend fun isPeerBlocked(deviceId: String): Boolean =
        getTrustState(deviceId) == PeerTrustState.BLOCKED

    override suspend fun setPeerTrustState(deviceId: String, trustState: PeerTrustState) {
        peerDao.updateTrustState(deviceId, trustState)
    }

    /**
     * Validates that the advertised public key actually derives the claimed Device ID,
     * prevents key substitution attacks (TOFU pinning), and updates peer endpoint state.
     *
     * @return true if the peer transitioned from offline/new to online or changed endpoint.
     */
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
        val pubBytes = runCatching { LanCrypto.decodeBase64(ed25519PublicKeyBase64) }.getOrNull()
            ?: return false
        if (pubBytes.size != 32) return false
        val derivedId = LanCrypto.deriveShortDeviceId(pubBytes)
        if (derivedId != deviceId) return false
        val fingerprint = LanCrypto.sha256Hex(pubBytes)

        val existing = peerDao.getPeer(deviceId)
        if (existing != null && existing.publicKeyFingerprintHex != fingerprint) {
            // Key mismatch for an existing pinned Device ID — reject spoofed advertisement!
            return false
        }

        val becameOnlineOrMoved = existing == null ||
            !existing.isOnline ||
            existing.lastIpAddress != ipAddress ||
            existing.lastControlPort != controlPort ||
            existing.lastFilePort != filePort

        peerDao.upsertPeer(
            PeerEntity(
                deviceId = deviceId,
                displayName = displayName.trim().ifBlank { deviceId }.take(LocalProfile.MAX_DISPLAY_NAME_LENGTH),
                deviceTag = deviceTag.trim().take(LocalProfile.MAX_DEVICE_TAG_LENGTH),
                avatarColor = avatarColor,
                ed25519PublicKeyBase64 = ed25519PublicKeyBase64,
                publicKeyFingerprintHex = fingerprint,
                trustState = existing?.trustState ?: PeerTrustState.NEW,
                lastIpAddress = ipAddress,
                lastControlPort = controlPort,
                lastFilePort = filePort,
                isOnline = true,
                lastSeenAtMs = seenAtMs,
                unreadCount = existing?.unreadCount ?: 0
            )
        )
        return becameOnlineOrMoved
    }

    override suspend fun markPeerOffline(deviceId: String, nowMs: Long) {
        peerDao.updateOnlineStatus(deviceId, isOnline = false, lastSeenAtMs = nowMs)
    }

    override suspend fun markAllPeersOffline() {
        peerDao.markAllPeersOffline()
    }

    override suspend fun incrementUnreadCount(deviceId: String) {
        peerDao.incrementUnreadCount(deviceId)
    }

    override suspend fun clearUnreadCount(deviceId: String) {
        peerDao.clearUnreadCount(deviceId)
    }

    private fun PeerEntity.toDomain(): LanPeer = LanPeer(
        deviceId = deviceId,
        displayName = displayName,
        deviceTag = deviceTag,
        avatarColor = avatarColor,
        ed25519PublicKeyBase64 = ed25519PublicKeyBase64,
        publicKeyFingerprintHex = publicKeyFingerprintHex,
        trustState = trustState,
        ipAddress = lastIpAddress,
        controlPort = lastControlPort,
        filePort = lastFilePort,
        isOnline = isOnline,
        lastSeenAtMs = lastSeenAtMs,
        unreadCount = unreadCount
    )
}
