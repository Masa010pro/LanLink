package com.lanlink.data.repository

import com.lanlink.data.local.db.CallLogDao
import com.lanlink.data.local.db.CallLogEntity
import com.lanlink.data.local.db.FileTransferDao
import com.lanlink.data.local.db.FileTransferEntity
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.TransferProgress
import com.lanlink.domain.model.TransferState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface TransferRepository {
    fun observeAllTransfers(): Flow<List<TransferProgress>>
    fun observeTransfersForPeer(peerDeviceId: String): Flow<List<TransferProgress>>
    suspend fun getTransferRecord(transferId: String): FileTransferEntity?
    suspend fun getResumableTransfersForPeer(peerDeviceId: String): List<FileTransferEntity>
    suspend fun upsertRecord(record: FileTransferEntity)
    suspend fun updateProgress(
        transferId: String,
        bytesTransferred: Long,
        state: TransferState,
        errorReason: String? = null
    )
    suspend fun markCompleted(transferId: String, localUri: String)
}

class LocalTransferRepository(
    private val fileTransferDao: FileTransferDao
) : TransferRepository {

    override fun observeAllTransfers(): Flow<List<TransferProgress>> =
        fileTransferDao.observeAllTransfers().map { list -> list.map { it.toProgress() } }

    override fun observeTransfersForPeer(peerDeviceId: String): Flow<List<TransferProgress>> =
        fileTransferDao.observeTransfersForPeer(peerDeviceId).map { list -> list.map { it.toProgress() } }

    override suspend fun getTransferRecord(transferId: String): FileTransferEntity? =
        fileTransferDao.getTransfer(transferId)

    override suspend fun getResumableTransfersForPeer(peerDeviceId: String): List<FileTransferEntity> =
        fileTransferDao.getResumableTransfersForPeer(peerDeviceId)

    override suspend fun upsertRecord(record: FileTransferEntity) {
        fileTransferDao.upsert(record)
    }

    override suspend fun updateProgress(
        transferId: String,
        bytesTransferred: Long,
        state: TransferState,
        errorReason: String?
    ) {
        fileTransferDao.updateProgress(
            transferId = transferId,
            bytesTransferred = bytesTransferred,
            state = state,
            errorReason = errorReason,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    override suspend fun markCompleted(transferId: String, localUri: String) {
        fileTransferDao.markCompleted(
            transferId = transferId,
            localUri = localUri,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private fun FileTransferEntity.toProgress(): TransferProgress = TransferProgress(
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

interface CallLogRepository {
    fun observeAllCallLogs(): Flow<List<CallLogEntry>>
    fun observeCallLogsForPeer(peerDeviceId: String): Flow<List<CallLogEntry>>
    suspend fun recordCall(entry: CallLogEntry)
}

class LocalCallLogRepository(
    private val callLogDao: CallLogDao
) : CallLogRepository {
    override fun observeAllCallLogs(): Flow<List<CallLogEntry>> =
        callLogDao.observeAllCallLogs().map { list -> list.map { it.toDomain() } }

    override fun observeCallLogsForPeer(peerDeviceId: String): Flow<List<CallLogEntry>> =
        callLogDao.observeCallLogsForPeer(peerDeviceId).map { list -> list.map { it.toDomain() } }

    override suspend fun recordCall(entry: CallLogEntry) {
        callLogDao.insert(
            CallLogEntity(
                callId = entry.callId,
                peerDeviceId = entry.peerDeviceId,
                peerDisplayName = entry.peerDisplayName,
                direction = entry.direction,
                callType = entry.callType,
                endReason = entry.endReason,
                startedAtMs = entry.startedAtMs,
                durationMs = entry.durationMs
            )
        )
    }

    private fun CallLogEntity.toDomain(): CallLogEntry = CallLogEntry(
        callId = callId,
        peerDeviceId = peerDeviceId,
        peerDisplayName = peerDisplayName,
        direction = direction,
        callType = callType,
        endReason = endReason,
        startedAtMs = startedAtMs,
        durationMs = durationMs
    )
}
