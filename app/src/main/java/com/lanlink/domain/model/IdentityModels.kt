package com.lanlink.domain.model

import kotlinx.serialization.Serializable

/**
 * Trust classification stored locally per peer public-key fingerprint.
 * Enforced on every incoming LAN connection, file offer, and WebRTC call.
 */
@Serializable
enum class PeerTrustState {
    /** Newly discovered peer on the subnet; calls/files require manual approval. */
    NEW,
    /** Explicitly trusted peer; eligible for auto-accept policies. */
    TRUSTED,
    /** Explicitly blocked peer; control connections, messages, files, and calls are dropped immediately. */
    BLOCKED
}

/**
 * Curated avatar gradient presets matching the LanLink Material 3 UI swatches.
 */
@Serializable
enum class AvatarColorPreset(val hexStart: String, val hexEnd: String) {
    SKY_INDIGO("#0EA5E9", "#4F46E5"),
    EMERALD_TEAL("#10B981", "#0D9488"),
    AMBER_ORANGE("#F59E0B", "#EA580C"),
    ROSE_PINK("#F43F5E", "#DB2777"),
    VIOLET_PURPLE("#8B5CF6", "#7C3AED"),
    SLATE_CYAN("#475569", "#0891B2")
}

/**
 * Local device cryptographic key material persisted strictly on-device.
 * - Ed25519 keypair: Long-term device identity & handshake signing.
 * - Device ID: Deterministic short fingerprint derived from SHA-256(ed25519PublicKey), e.g. "LN-84F2-A9C1".
 */
data class DeviceIdentityKeys(
    val instanceUuid: String,
    val deviceId: String,
    val ed25519PublicKey: ByteArray,
    val ed25519PrivateKey: ByteArray,
    val publicKeyFingerprintHex: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceIdentityKeys) return false
        return instanceUuid == other.instanceUuid &&
            deviceId == other.deviceId &&
            ed25519PublicKey.contentEquals(other.ed25519PublicKey) &&
            ed25519PrivateKey.contentEquals(other.ed25519PrivateKey)
    }

    override fun hashCode(): Int {
        var result = instanceUuid.hashCode()
        result = 31 * result + deviceId.hashCode()
        result = 31 * result + ed25519PublicKey.contentHashCode()
        return result
    }
}

/**
 * Local user profile created during one-time onboarding and editable in Settings.
 */
data class LocalProfile(
    val deviceId: String,
    val instanceUuid: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val publicKeyFingerprintHex: String,
    val isDiscoverable: Boolean = true,
    val autoAcceptTrustedFiles: Boolean = true,
    val autoAcceptTrustedCalls: Boolean = false,
    val isOnboarded: Boolean = false
) {
    val initials: String
        get() = computeInitials(displayName)

    companion object {
        const val MAX_DISPLAY_NAME_LENGTH = 24
        const val MAX_DEVICE_TAG_LENGTH = 28

        fun computeInitials(name: String): String {
            val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return when {
                parts.isEmpty() -> "LL"
                parts.size == 1 -> parts[0].take(2).uppercase()
                else -> "${parts.first().first()}${parts.last().first()}".uppercase()
            }
        }
    }
}

/**
 * Represents a peer discovered on the local Wi-Fi/Hotspot subnet or persisted from prior chats.
 */
data class LanPeer(
    val deviceId: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val ed25519PublicKeyBase64: String,
    val publicKeyFingerprintHex: String,
    val trustState: PeerTrustState,
    val ipAddress: String?,
    val controlPort: Int?,
    val filePort: Int?,
    val isOnline: Boolean,
    val lastSeenAtMs: Long,
    val unreadCount: Int = 0
) {
    val initials: String
        get() = LocalProfile.computeInitials(displayName)

    val hasReachableEndpoint: Boolean
        get() = isOnline && !ipAddress.isNullOrBlank() && (controlPort ?: 0) > 0
}

/**
 * Live local Wi-Fi / Hotspot network state displayed in LanLink's persistent top status strip.
 */
data class NetworkStatus(
    val isWifiConnected: Boolean = false,
    val isLocalHotspotActive: Boolean = false,
    val ssid: String? = null,
    val localIpv4: String? = null,
    val subnetBroadcastIpv4: String? = null,
    val networkInterfaceName: String? = null,
    val controlPort: Int = 0,
    val filePort: Int = 0,
    val isDiscoverable: Boolean = true,
    val isMulticastLockHeld: Boolean = false,
    val onlinePeerCount: Int = 0
) {
    val isLanReady: Boolean
        get() = (isWifiConnected || isLocalHotspotActive) && !localIpv4.isNullOrBlank()
}
