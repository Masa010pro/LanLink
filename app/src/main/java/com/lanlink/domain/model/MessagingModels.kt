package com.lanlink.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class MessageType {
    TEXT,
    VOICE_NOTE,
    CIRCULAR_VIDEO_NOTE,
    FILE,
    IMAGE,
    VIDEO
}

@Serializable
enum class MessageStatus {
    /** Persisted locally while peer or Wi-Fi is offline; auto-flushed on PeerOnline. */
    QUEUED,
    /** Currently transmitting over the encrypted LAN control/file channel. */
    SENDING,
    /** Written to peer socket, awaiting ACK_DELIVERED. */
    SENT,
    /** Peer confirmed persistence via ACK_DELIVERED. */
    DELIVERED,
    /** Peer opened thread and sent ACK_READ. */
    READ,
    /** Permanent failure (e.g. blocked by peer, canceled by user, or unrecoverable IO error). */
    FAILED
}

@Serializable
data class VoiceNoteMetadata(
    val durationMs: Long,
    /** Normalized amplitude bars in [0.0f..1.0f] for waveform rendering in chat bubbles. */
    val waveform: List<Float>,
    val codec: String = "audio/mp4a-latm",
    val sampleRateHz: Int = 44100
)

@Serializable
data class VideoNoteMetadata(
    val durationMs: Long,
    val widthPx: Int = 720,
    val heightPx: Int = 720,
    val isCircularVideoNote: Boolean = true
)

@Serializable
data class FileAttachmentMetadata(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sha256Hex: String,
    val localFileUri: String? = null
)

@Serializable
data class MessageReaction(
    val emoji: String,
    val reactorDeviceId: String,
    val timestampMs: Long
)

data class ChatMessage(
    val messageId: String,
    val peerDeviceId: String,
    val senderDeviceId: String,
    val isOutgoing: Boolean,
    val type: MessageType,
    val textContent: String? = null,
    val status: MessageStatus,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val reactions: List<MessageReaction> = emptyList(),
    val voiceNote: VoiceNoteMetadata? = null,
    val videoNote: VideoNoteMetadata? = null,
    val attachment: FileAttachmentMetadata? = null,
    val replyToMessageId: String? = null
)

data class TypingIndicator(
    val peerDeviceId: String,
    val isTyping: Boolean,
    val updatedAtMs: Long
)

data class ChatThreadSummary(
    val peer: LanPeer,
    val lastMessage: ChatMessage?,
    val unreadCount: Int,
    val queuedOutgoingCount: Int
)
