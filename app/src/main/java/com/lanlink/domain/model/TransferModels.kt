package com.lanlink.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class TransferDirection {
    OUTGOING,
    INCOMING
}

@Serializable
enum class TransferState {
    /** Waiting for receiver approval (NEW peer or manual accept policy). */
    PENDING_APPROVAL,
    /** Waiting for peer to come back online on the LAN. */
    QUEUED,
    /** Active chunked TCP transmission over dedicated file socket. */
    TRANSFERRING,
    /** Verifying SHA-256 hash after final byte arrives. */
    VERIFYING_HASH,
    /** Interrupted mid-transfer (e.g. Wi-Fi drop); can resume from [bytesTransferred]. */
    PAUSED_OFFLINE,
    /** Verified & saved to local storage. */
    COMPLETED,
    /** Explicitly cancelled by sender or receiver. */
    CANCELLED,
    /** Failed due to hash mismatch, rejection, or storage error. */
    FAILED
}

data class TransferProgress(
    val transferId: String,
    val messageId: String,
    val peerDeviceId: String,
    val direction: TransferDirection,
    val fileName: String,
    val mimeType: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedMBps: Double,
    val state: TransferState,
    val sha256Hex: String,
    val localUri: String? = null,
    val errorReason: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

@Serializable
data class FileOfferPayload(
    val transferId: String,
    val messageId: String,
    val messageType: MessageType,
    val fileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sha256Hex: String,
    val senderFilePort: Int,
    val voiceNote: VoiceNoteMetadata? = null,
    val videoNote: VideoNoteMetadata? = null
)

@Serializable
data class FileAcceptPayload(
    val transferId: String,
    val accepted: Boolean,
    /** Byte offset already persisted on receiver for seamless resume after Wi-Fi drop. */
    val resumeOffsetBytes: Long = 0L,
    val receiverFilePort: Int? = null,
    val rejectReason: String? = null
)

@Serializable
data class FileCancelPayload(
    val transferId: String,
    val reason: String
)
