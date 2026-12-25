package com.lanlink.data.local.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallDirection
import com.lanlink.domain.model.CallEndReason
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferDirection
import com.lanlink.domain.model.TransferState

@Entity(
    tableName = "peers",
    indices = [Index(value = ["publicKeyFingerprintHex"], unique = true)]
)
data class PeerEntity(
    @PrimaryKey val deviceId: String,
    val displayName: String,
    val deviceTag: String,
    val avatarColor: AvatarColorPreset,
    val ed25519PublicKeyBase64: String,
    val publicKeyFingerprintHex: String,
    val trustState: PeerTrustState,
    val lastIpAddress: String?,
    val lastControlPort: Int?,
    val lastFilePort: Int?,
    val isOnline: Boolean,
    val lastSeenAtMs: Long,
    val unreadCount: Int
)

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["peerDeviceId", "createdAtMs"]),
        Index(value = ["status"]),
        Index(value = ["peerDeviceId", "status"])
    ]
)
data class MessageEntity(
    /** UUIDv4 messageId enforces strict deduplication across retransmissions. */
    @PrimaryKey val messageId: String,
    val peerDeviceId: String,
    val senderDeviceId: String,
    val isOutgoing: Boolean,
    val type: MessageType,
    val textContent: String?,
    val status: MessageStatus,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val reactionsJson: String,
    val voiceNoteJson: String?,
    val videoNoteJson: String?,
    val attachmentJson: String?,
    val replyToMessageId: String?
)

@Entity(
    tableName = "file_transfers",
    indices = [
        Index(value = ["peerDeviceId"]),
        Index(value = ["messageId"]),
        Index(value = ["state"])
    ]
)
data class FileTransferEntity(
    @PrimaryKey val transferId: String,
    val messageId: String,
    val peerDeviceId: String,
    val direction: TransferDirection,
    val fileName: String,
    val mimeType: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val sha256Hex: String,
    val state: TransferState,
    val sourceOrTargetUri: String?,
    val partialFilePath: String?,
    val remoteFilePort: Int?,
    val errorReason: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "call_logs",
    indices = [Index(value = ["peerDeviceId"]), Index(value = ["startedAtMs"])]
)
data class CallLogEntity(
    @PrimaryKey val callId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val direction: CallDirection,
    val callType: CallType,
    val endReason: CallEndReason,
    val startedAtMs: Long,
    val durationMs: Long
)
