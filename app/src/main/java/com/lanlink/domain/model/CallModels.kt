package com.lanlink.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class CallType {
    VOICE,
    VIDEO
}

@Serializable
enum class CallState {
    IDLE,
    OUTGOING_RINGING,
    INCOMING_RINGING,
    CONNECTING,
    CONNECTED,
    ENDED
}

@Serializable
enum class CallDirection {
    OUTGOING,
    INCOMING
}

@Serializable
enum class CallEndReason {
    COMPLETED,
    DECLINED,
    MISSED,
    CANCELLED,
    BUSY,
    WIFI_DISCONNECTED,
    PEER_BLOCKED,
    ICE_FAILED,
    ERROR
}

enum class AudioRoute {
    EARPIECE,
    SPEAKER,
    BLUETOOTH,
    WIRED_HEADSET
}

data class ActiveCallSession(
    val callId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerAvatarColor: AvatarColorPreset,
    val direction: CallDirection,
    val callType: CallType,
    val state: CallState,
    val isMuted: Boolean = false,
    val isCameraEnabled: Boolean = false,
    val isFrontCamera: Boolean = true,
    val isPipMode: Boolean = false,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val availableAudioRoutes: Set<AudioRoute> = setOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
    val connectedAtMs: Long? = null,
    val endedReason: CallEndReason? = null,
    val peerVideoUpgradeRequested: Boolean = false
)

data class CallLogEntry(
    val callId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val direction: CallDirection,
    val callType: CallType,
    val endReason: CallEndReason,
    val startedAtMs: Long,
    val durationMs: Long
)
