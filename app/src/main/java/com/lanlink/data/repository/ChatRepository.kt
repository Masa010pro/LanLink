package com.lanlink.data.repository

import com.lanlink.data.local.db.MessageDao
import com.lanlink.data.local.db.MessageEntity
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.FileAttachmentMetadata
import com.lanlink.domain.model.MessageReaction
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.VideoNoteMetadata
import com.lanlink.domain.model.VoiceNoteMetadata
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface ChatRepository {
    fun observeMessages(peerDeviceId: String): Flow<List<ChatMessage>>
    fun observeLatestMessagePerPeer(): Flow<Map<String, ChatMessage>>
    suspend fun getMessage(messageId: String): ChatMessage?

    /**
     * Persists message only if [ChatMessage.messageId] does not already exist (strict UUID deduplication).
     * @return true if inserted, false if duplicate.
     */
    suspend fun insertMessageIfAbsent(message: ChatMessage): Boolean
    suspend fun updateMessageStatus(messageId: String, status: MessageStatus, updatedAtMs: Long = System.currentTimeMillis())
    suspend fun getQueuedMessagesForPeer(peerDeviceId: String): List<ChatMessage>
    suspend fun addOrUpdateReaction(messageId: String, reaction: MessageReaction)
    suspend fun updateAttachmentLocalUri(messageId: String, localUri: String)
    suspend fun markIncomingThreadRead(peerDeviceId: String): List<String>
}

class LocalChatRepository(
    private val messageDao: MessageDao,
    private val json: Json = Json { ignoreUnknownKeys = true }
) : ChatRepository {

    override fun observeMessages(peerDeviceId: String): Flow<List<ChatMessage>> =
        messageDao.observeThreadMessages(peerDeviceId).map { list -> list.map { it.toDomain() } }

    override fun observeLatestMessagePerPeer(): Flow<Map<String, ChatMessage>> =
        messageDao.observeLatestMessagePerPeer().map { list ->
            list.associate { it.peerDeviceId to it.toDomain() }
        }

    override suspend fun getMessage(messageId: String): ChatMessage? =
        messageDao.getById(messageId)?.toDomain()

    override suspend fun insertMessageIfAbsent(message: ChatMessage): Boolean {
        val insertedRowId = messageDao.insertIfAbsent(message.toEntity())
        return insertedRowId != -1L
    }

    override suspend fun updateMessageStatus(messageId: String, status: MessageStatus, updatedAtMs: Long) {
        val existing = messageDao.getById(messageId) ?: return
        // Prevent state regression (e.g., READ downgraded back to DELIVERED/SENT)
        if (existing.status == MessageStatus.READ && status != MessageStatus.READ) return
        if (existing.status == MessageStatus.DELIVERED && status == MessageStatus.SENT) return
        messageDao.updateStatus(messageId, status, updatedAtMs)
    }

    override suspend fun getQueuedMessagesForPeer(peerDeviceId: String): List<ChatMessage> =
        messageDao.getQueuedMessagesForPeer(peerDeviceId).map { it.toDomain() }

    override suspend fun addOrUpdateReaction(messageId: String, reaction: MessageReaction) {
        val existing = messageDao.getById(messageId)?.toDomain() ?: return
        val updated = existing.reactions
            .filterNot { it.reactorDeviceId == reaction.reactorDeviceId }
            .plus(reaction)
        messageDao.updateReactions(
            messageId = messageId,
            reactionsJson = json.encodeToString(updated),
            updatedAtMs = reaction.timestampMs
        )
    }

    override suspend fun updateAttachmentLocalUri(messageId: String, localUri: String) {
        val existing = messageDao.getById(messageId)?.toDomain() ?: return
        val attachment = existing.attachment ?: return
        val updated = attachment.copy(localFileUri = localUri)
        messageDao.updateAttachment(
            messageId = messageId,
            attachmentJson = json.encodeToString(updated),
            updatedAtMs = System.currentTimeMillis()
        )
    }

    override suspend fun markIncomingThreadRead(peerDeviceId: String): List<String> {
        val unreadIds = messageDao.getUnreadIncomingMessageIds(peerDeviceId)
        if (unreadIds.isNotEmpty()) {
            messageDao.markIncomingThreadRead(peerDeviceId, System.currentTimeMillis())
        }
        return unreadIds
    }

    private fun ChatMessage.toEntity(): MessageEntity = MessageEntity(
        messageId = messageId,
        peerDeviceId = peerDeviceId,
        senderDeviceId = senderDeviceId,
        isOutgoing = isOutgoing,
        type = type,
        textContent = textContent,
        status = status,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
        reactionsJson = json.encodeToString(reactions),
        voiceNoteJson = voiceNote?.let { json.encodeToString(it) },
        videoNoteJson = videoNote?.let { json.encodeToString(it) },
        attachmentJson = attachment?.let { json.encodeToString(it) },
        replyToMessageId = replyToMessageId
    )

    private fun MessageEntity.toDomain(): ChatMessage = ChatMessage(
        messageId = messageId,
        peerDeviceId = peerDeviceId,
        senderDeviceId = senderDeviceId,
        isOutgoing = isOutgoing,
        type = type,
        textContent = textContent,
        status = status,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
        reactions = runCatching { json.decodeFromString<List<MessageReaction>>(reactionsJson) }.getOrDefault(emptyList()),
        voiceNote = voiceNoteJson?.let { runCatching { json.decodeFromString<VoiceNoteMetadata>(it) }.getOrNull() },
        videoNote = videoNoteJson?.let { runCatching { json.decodeFromString<VideoNoteMetadata>(it) }.getOrNull() },
        attachment = attachmentJson?.let { runCatching { json.decodeFromString<FileAttachmentMetadata>(it) }.getOrNull() },
        replyToMessageId = replyToMessageId
    )
}
