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
 * Curated avatar gradient presets used as fallback when no profile picture is uploaded.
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

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
enum class CallVideoQuality(
    val label: String,
    val badge: String,
    val hint: String,
    val widthPx: Int,
    val heightPx: Int,
    val fps: Int,
    val maxBitrateBps: Int
) {
    HIGHEST("Highest", "1080p • 60fps", "1080p • 60fps Direct LAN (Default)", 1920, 1080, 60, 6_000_000),
    MEDIUM("Medium", "720p • 30fps", "720p • 30fps Balanced LAN", 1280, 720, 30, 2_500_000),
    LOW("Low", "480p • 24fps", "480p • 24fps Battery Saver", 854, 480, 24, 900_000)
}

@Serializable
enum class CallAudioQuality(
    val label: String,
    val badge: String,
    val hint: String,
    val maxBitrateBps: Int
) {
    HIGHEST("Highest", "Opus 128k HD", "Opus 128 kbps • Fullband HD (Default)", 128_000),
    MEDIUM("Medium", "Opus 64k", "Opus 64 kbps • Clear Voice", 64_000),
    LOW("Low", "Opus 24k", "Opus 24 kbps • Low Bandwidth", 24_000)
}

@Serializable
enum class NotificationCategory(val title: String, val description: String) {
    CALLS("Calls", "Incoming LAN voice & video calls"),
    MESSAGES("Messages", "Text, voice & circular video notes"),
    IMAGES("Images", "Photos & local graphics received"),
    MEDIA("Media", "Videos & high-speed media clips"),
    FILES("Files", "Documents, APKs, ZIPs & archives"),
    OTHERS("Others", "Peer discoveries & subnet alerts")
}

data class NotificationPreferences(
    val masterEnabled: Boolean = true,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val images: Boolean = true,
    val media: Boolean = true,
    val files: Boolean = true,
    val others: Boolean = false
) {
    fun isCategoryActive(category: NotificationCategory): Boolean {
        if (!masterEnabled) return false
        return when (category) {
            NotificationCategory.CALLS -> calls
            NotificationCategory.MESSAGES -> messages
            NotificationCategory.IMAGES -> images
            NotificationCategory.MEDIA -> media
            NotificationCategory.FILES -> files
            NotificationCategory.OTHERS -> others
        }
    }
}

data class LocalUsageSummary(
    val videoCallsCount: Int = 0,
    val audioCallsCount: Int = 0,
    val callsSpaceMB: Double = 0.0,
    val mediaSpaceMB: Double = 0.0,
    val docsSpaceMB: Double = 0.0,
    val otherSpaceMB: Double = 0.0
) {
    val totalSpaceMB: Double
        get() = callsSpaceMB + mediaSpaceMB + docsSpaceMB + otherSpaceMB
}

/**
 * Local device cryptographic key material persisted strictly on-device.
 * - Ed25519 keypair: Long-term immutable cryptographic identity & handshake signing.
 * - [deviceId]: Immutable cryptographic short ID used internally as Room key & trust identity.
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
 * Local user profile & app settings persisted strictly on-device in Jetpack DataStore.
 */
data class LocalProfile(
    val deviceId: String,
    val instanceUuid: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val publicKeyFingerprintHex: String,
    val avatarPhotoPath: String? = null,
    val isDiscoverable: Boolean = true,
    val autoAcceptTrustedFiles: Boolean = true,
    val autoAcceptTrustedCalls: Boolean = false,
    val readReceiptsEnabled: Boolean = true,
    val notifications: NotificationPreferences = NotificationPreferences(),
    val audioCallBgPath: String? = null,
    val videoCallBgPath: String? = null,
    val keepInBackground: Boolean = true,
    val autoScan: Boolean = true,
    val videoQuality: CallVideoQuality = CallVideoQuality.HIGHEST,
    val audioQuality: CallAudioQuality = CallAudioQuality.HIGHEST,
    val saveToGallery: Boolean = false,
    val saveToFiles: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isOnboarded: Boolean = false
) {
    val initials: String
        get() = computeInitials(displayName)

    companion object {
        const val MAX_DISPLAY_NAME_LENGTH = 28
        const val MAX_DEVICE_TAG_LENGTH = 28

        fun computeInitials(name: String): String {
            val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return when {
                parts.isEmpty() -> "LL"
                parts.size == 1 -> parts[0].take(2).uppercase()
                else -> "${parts.first().first()}${parts.last().first()}".uppercase()
            }
        }

        /**
         * Deterministically derives the displayed Local Device ID from the active local IPv4 address
         * (e.g. "192.168.1.42" -> "LN-C0A8-012A"), matching the LanLink UI specification.
         */
        fun deriveDisplayIdFromIpv4(ipv4: String?): String {
            if (ipv4.isNullOrBlank()) return "LN-OFFLINE-0000"
            val octets = ipv4.trim().split('.').mapNotNull { it.toIntOrNull()?.coerceIn(0, 255) }
            if (octets.size != 4) return "LN-OFFLINE-0000"
            return "LN-%02X%02X-%02X%02X".format(octets[0], octets[1], octets[2], octets[3])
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
 * Live local Wi-Fi / Hotspot network state displayed in LanLink's Nearby heading & diagnostics.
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

    val ipv4DisplayDeviceId: String
        get() = if (isLanReady) LocalProfile.deriveDisplayIdFromIpv4(localIpv4) else "LN-OFFLINE-0000"
}
