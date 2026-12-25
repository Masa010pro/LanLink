package com.lanlink.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferState
import kotlinx.coroutines.flow.Flow

@Dao
interface PeerDao {
    @Query("SELECT * FROM peers ORDER BY isOnline DESC, lastSeenAtMs DESC")
    fun observeAllPeers(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers WHERE deviceId = :deviceId LIMIT 1")
    fun observePeer(deviceId: String): Flow<PeerEntity?>

    @Query("SELECT * FROM peers WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getPeer(deviceId: String): PeerEntity?

    @Query("SELECT * FROM peers WHERE trustState = :trustState ORDER BY displayName ASC")
    fun observePeersByTrust(trustState: PeerTrustState): Flow<List<PeerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: PeerEntity)

    @Query("UPDATE peers SET trustState = :trustState WHERE deviceId = :deviceId")
    suspend fun updateTrustState(deviceId: String, trustState: PeerTrustState)

    @Query("UPDATE peers SET isOnline = :isOnline, lastSeenAtMs = :lastSeenAtMs WHERE deviceId = :deviceId")
    suspend fun updateOnlineStatus(deviceId: String, isOnline: Boolean, lastSeenAtMs: Long)

    @Query("UPDATE peers SET isOnline = 0")
    suspend fun markAllPeersOffline()

    @Query("UPDATE peers SET unreadCount = unreadCount + 1 WHERE deviceId = :deviceId")
    suspend fun incrementUnreadCount(deviceId: String)

    @Query("UPDATE peers SET unreadCount = 0 WHERE deviceId = :deviceId")
    suspend fun clearUnreadCount(deviceId: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE peerDeviceId = :peerDeviceId ORDER BY createdAtMs ASC")
    fun observeThreadMessages(peerDeviceId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE messageId = :messageId LIMIT 1")
    suspend fun getById(messageId: String): MessageEntity?

    @Query(
        """
        SELECT * FROM messages 
        WHERE peerDeviceId = :peerDeviceId 
          AND isOutgoing = 1 
          AND status = :queuedStatus 
        ORDER BY createdAtMs ASC
        """
    )
    suspend fun getQueuedMessagesForPeer(
        peerDeviceId: String,
        queuedStatus: MessageStatus = MessageStatus.QUEUED
    ): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages m1
        WHERE createdAtMs = (
            SELECT MAX(m2.createdAtMs) FROM messages m2 WHERE m2.peerDeviceId = m1.peerDeviceId
        )
        """
    )
    fun observeLatestMessagePerPeer(): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE peerDeviceId = :peerDeviceId AND isOutgoing = 1 AND status = 'QUEUED'")
    suspend fun countQueuedOutgoing(peerDeviceId: String): Int

    /**
     * IGNORE on conflict enforces strict deduplication by messageId (UUID).
     * Returns -1L if the message already existed locally.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status, updatedAtMs = :updatedAtMs WHERE messageId = :messageId")
    suspend fun updateStatus(messageId: String, status: MessageStatus, updatedAtMs: Long)

    @Query("UPDATE messages SET reactionsJson = :reactionsJson, updatedAtMs = :updatedAtMs WHERE messageId = :messageId")
    suspend fun updateReactions(messageId: String, reactionsJson: String, updatedAtMs: Long)

    @Query("UPDATE messages SET attachmentJson = :attachmentJson, updatedAtMs = :updatedAtMs WHERE messageId = :messageId")
    suspend fun updateAttachment(messageId: String, attachmentJson: String, updatedAtMs: Long)

    @Query(
        """
        SELECT messageId FROM messages 
        WHERE peerDeviceId = :peerDeviceId AND isOutgoing = 0 AND status != 'READ'
        """
    )
    suspend fun getUnreadIncomingMessageIds(peerDeviceId: String): List<String>

    @Query(
        """
        UPDATE messages SET status = 'READ', updatedAtMs = :updatedAtMs 
        WHERE peerDeviceId = :peerDeviceId AND isOutgoing = 0 AND status != 'READ'
        """
    )
    suspend fun markIncomingThreadRead(peerDeviceId: String, updatedAtMs: Long)
}

@Dao
interface FileTransferDao {
    @Query("SELECT * FROM file_transfers ORDER BY updatedAtMs DESC")
    fun observeAllTransfers(): Flow<List<FileTransferEntity>>

    @Query("SELECT * FROM file_transfers WHERE peerDeviceId = :peerDeviceId ORDER BY createdAtMs DESC")
    fun observeTransfersForPeer(peerDeviceId: String): Flow<List<FileTransferEntity>>

    @Query("SELECT * FROM file_transfers WHERE transferId = :transferId LIMIT 1")
    suspend fun getTransfer(transferId: String): FileTransferEntity?

    @Query("SELECT * FROM file_transfers WHERE peerDeviceId = :peerDeviceId AND state IN (:states)")
    suspend fun getResumableTransfersForPeer(
        peerDeviceId: String,
        states: List<TransferState> = listOf(TransferState.QUEUED, TransferState.PAUSED_OFFLINE)
    ): List<FileTransferEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(transfer: FileTransferEntity)

    @Query(
        """
        UPDATE file_transfers 
        SET bytesTransferred = :bytesTransferred, state = :state, errorReason = :errorReason, updatedAtMs = :updatedAtMs 
        WHERE transferId = :transferId
        """
    )
    suspend fun updateProgress(
        transferId: String,
        bytesTransferred: Long,
        state: TransferState,
        errorReason: String?,
        updatedAtMs: Long
    )

    @Query(
        """
        UPDATE file_transfers
        SET state = :state, sourceOrTargetUri = :localUri, bytesTransferred = totalBytes, errorReason = NULL, updatedAtMs = :updatedAtMs
        WHERE transferId = :transferId
        """
    )
    suspend fun markCompleted(
        transferId: String,
        localUri: String,
        state: TransferState = TransferState.COMPLETED,
        updatedAtMs: Long
    )
}

@Dao
interface CallLogDao {
    @Query("SELECT * FROM call_logs ORDER BY startedAtMs DESC")
    fun observeAllCallLogs(): Flow<List<CallLogEntity>>

    @Query("SELECT * FROM call_logs WHERE peerDeviceId = :peerDeviceId ORDER BY startedAtMs DESC")
    fun observeCallLogsForPeer(peerDeviceId: String): Flow<List<CallLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: CallLogEntity)
}
