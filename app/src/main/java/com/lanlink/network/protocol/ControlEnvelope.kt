package com.lanlink.network.protocol

import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.FileAcceptPayload
import com.lanlink.domain.model.FileCancelPayload
import com.lanlink.domain.model.FileOfferPayload
import kotlinx.serialization.Serializable

@Serializable
enum class EnvelopeType {
    TEXT,
    REACTION,
    TYPING,
    ACK_DELIVERED,
    ACK_READ,
    CALL_SIGNAL,
    FILE_OFFER,
    FILE_ACCEPT,
    FILE_CANCEL,
    PEER_PROFILE_UPDATE
}

@Serializable
enum class CallSignalKind {
    OFFER,
    ANSWER,
    ICE_CANDIDATE,
    HANGUP,
    DECLINE,
    BUSY,
    VIDEO_UPGRADE_REQUEST,
    VIDEO_UPGRADE_ACCEPT,
    VIDEO_UPGRADE_REJECT
}

@Serializable
data class TextPayload(
    val text: String,
    val replyToMessageId: String? = null
)

@Serializable
data class ReactionPayload(
    val targetMessageId: String,
    val emoji: String
)

@Serializable
data class TypingPayload(
    val isTyping: Boolean
)

@Serializable
data class AckPayload(
    val messageIds: List<String>
)

@Serializable
data class CallSignalPayload(
    val callId: String,
    val kind: CallSignalKind,
    val callType: CallType = CallType.VOICE,
    val sdp: String? = null,
    val iceCandidateSdp: String? = null,
    val iceSdpMid: String? = null,
    val iceSdpMLineIndex: Int? = null,
    val reason: String? = null
)

@Serializable
data class PeerProfileUpdatePayload(
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val controlPort: Int,
    val filePort: Int
)

/**
 * Unified envelope carried over LanLink's AES-256-GCM encrypted LAN Control Channel.
 */
@Serializable
data class ControlEnvelope(
    val protocolVersion: Int = PROTOCOL_VERSION,
    val type: EnvelopeType,
    val messageId: String,
    val senderDeviceId: String,
    val timestampMs: Long,
    val text: TextPayload? = null,
    val reaction: ReactionPayload? = null,
    val typing: TypingPayload? = null,
    val ack: AckPayload? = null,
    val callSignal: CallSignalPayload? = null,
    val fileOffer: FileOfferPayload? = null,
    val fileAccept: FileAcceptPayload? = null,
    val fileCancel: FileCancelPayload? = null,
    val profileUpdate: PeerProfileUpdatePayload? = null
) {
    companion object {
        const val PROTOCOL_VERSION = 1
    }
}
