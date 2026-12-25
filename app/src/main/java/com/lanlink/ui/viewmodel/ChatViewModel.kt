package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.repository.TransferRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferProgress
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.media.CircularVideoNoteEngine
import com.lanlink.network.media.CircularVideoPlaybackState
import com.lanlink.network.media.CircularVideoRecordingState
import com.lanlink.network.media.VoiceNoteEngine
import com.lanlink.network.media.VoicePlaybackState
import com.lanlink.network.media.VoiceRecordingState
import com.lanlink.network.transfer.FileTransferEngine
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ChatUiState(
    val peer: LanPeer? = null,
    val messages: List<ChatMessage> = emptyList(),
    val transfersById: Map<String, TransferProgress> = emptyMap(),
    val composerText: String = "",
    val isPeerTyping: Boolean = false,
    val localSsid: String = "Local Wi-Fi",
    val isWifiConnected: Boolean = false,
    val readReceiptsEnabled: Boolean = true,
    val voiceRecording: VoiceRecordingState = VoiceRecordingState(),
    val voicePlayback: VoicePlaybackState = VoicePlaybackState(),
    val videoRecording: CircularVideoRecordingState = CircularVideoRecordingState(),
    val videoPlayback: CircularVideoPlaybackState = CircularVideoPlaybackState()
)

sealed interface ChatIntent {
    data class UpdateComposer(val text: String) : ChatIntent
    data class SendText(val replyToMessageId: String? = null) : ChatIntent
    data class ReactToMessage(val messageId: String, val emoji: String) : ChatIntent
    data class SendFile(val uriOrPath: String) : ChatIntent
    data class AcceptTransfer(val transferId: String) : ChatIntent
    data class DeclineTransfer(val transferId: String) : ChatIntent
    data class CancelTransfer(val transferId: String) : ChatIntent
    data class RetryTransfer(val transferId: String) : ChatIntent
    data class SaveMediaToDevice(val sourcePathOrUri: String, val fileName: String, val mimeType: String) : ChatIntent
    data object TrustPeer : ChatIntent
    data object BlockPeer : ChatIntent
    data object StartVoiceNote : ChatIntent
    data object StopAndSendVoiceNote : ChatIntent
    data object CancelVoiceNote : ChatIntent
    data class ToggleVoicePlayback(val messageId: String, val localFilePath: String) : ChatIntent
    data class SeekVoicePlayback(val fraction: Float) : ChatIntent
    data object StartCircularVideoNote : ChatIntent
    data object StopCircularVideoNote : ChatIntent
    data object CancelCircularVideoNote : ChatIntent
    data object FlipCircularVideoCamera : ChatIntent
    data object MarkThreadRead : ChatIntent
}

sealed interface ChatEffect {
    data class ShowMessage(val message: String) : ChatEffect
    data object CloseThread : ChatEffect
}

class ChatViewModel(
    private val peerDeviceId: String,
    private val identityTrustRepository: IdentityTrustRepository,
    private val chatRepository: ChatRepository,
    private val transferRepository: TransferRepository,
    private val fileStorage: LanFileStorage,
    private val controlChannel: ControlChannelEngine,
    private val fileTransferEngine: FileTransferEngine,
    private val voiceNoteEngine: VoiceNoteEngine,
    private val circularVideoNoteEngine: CircularVideoNoteEngine,
    private val sessionCoordinator: LanLinkSessionCoordinator
) : MviViewModel<ChatUiState, ChatIntent, ChatEffect>(ChatUiState()) {

    private var typingDebounceJob: Job? = null

    init {
        controlChannel.setActiveChatPeer(peerDeviceId)
        viewModelScope.launch {
            controlChannel.markThreadReadAndNotify(peerDeviceId)
        }

        viewModelScope.launch {
            combine(
                identityTrustRepository.observePeer(peerDeviceId),
                chatRepository.observeMessages(peerDeviceId),
                transferRepository.observeTransfersForPeer(peerDeviceId),
                fileTransferEngine.activeTransfers,
                controlChannel.typingIndicators
            ) { peer, messages, persistedTransfers, liveTransfers, typingMap ->
                val mergedTransfers = persistedTransfers.associateBy { it.transferId }.toMutableMap()
                liveTransfers.values
                    .filter { it.peerDeviceId == peerDeviceId }
                    .forEach { mergedTransfers[it.transferId] = it }
                val typing = typingMap[peerDeviceId]
                val peerTyping = typing != null &&
                    typing.isTyping &&
                    (System.currentTimeMillis() - typing.updatedAtMs) < 6_000L

                currentState.copy(
                    peer = peer,
                    messages = messages,
                    transfersById = mergedTransfers,
                    isPeerTyping = peerTyping
                )
            }.collect { updated -> setState { updated } }
        }

        viewModelScope.launch {
            combine(
                identityTrustRepository.observeLocalProfile(),
                sessionCoordinator.networkStatus
            ) { profile, net -> profile to net }
                .collect { (profile, net) ->
                    setState {
                        copy(
                            localSsid = net.ssid ?: "Local Wi-Fi",
                            isWifiConnected = net.isLanReady,
                            readReceiptsEnabled = profile.readReceiptsEnabled
                        )
                    }
                }
        }

        viewModelScope.launch {
            combine(
                voiceNoteEngine.recordingState,
                voiceNoteEngine.playbackState,
                circularVideoNoteEngine.recordingState,
                circularVideoNoteEngine.playbackState
            ) { vRec, vPlay, vidRec, vidPlay ->
                Quad(vRec, vPlay, vidRec, vidPlay)
            }.collect { (vRec, vPlay, vidRec, vidPlay) ->
                setState {
                    copy(
                        voiceRecording = vRec,
                        voicePlayback = vPlay,
                        videoRecording = vidRec,
                        videoPlayback = vidPlay
                    )
                }
            }
        }
    }

    override fun dispatch(intent: ChatIntent) {
        when (intent) {
            is ChatIntent.UpdateComposer -> {
                setState { copy(composerText = intent.text) }
                scheduleTypingSignal(intent.text.isNotEmpty())
            }
            is ChatIntent.SendText -> {
                val content = currentState.composerText.trim()
                if (content.isEmpty()) return
                setState { copy(composerText = "") }
                scheduleTypingSignal(false)
                viewModelScope.launch {
                    runCatching {
                        controlChannel.sendTextMessage(peerDeviceId, content, intent.replyToMessageId)
                    }.onFailure { err ->
                        emitEffect(ChatEffect.ShowMessage(err.message ?: "Failed to queue message"))
                    }
                }
            }
            is ChatIntent.ReactToMessage -> viewModelScope.launch {
                controlChannel.sendReaction(peerDeviceId, intent.messageId, intent.emoji)
            }
            is ChatIntent.SendFile -> viewModelScope.launch {
                runCatching {
                    fileTransferEngine.sendFile(peerDeviceId, intent.uriOrPath)
                }.onFailure { err ->
                    emitEffect(ChatEffect.ShowMessage(err.message ?: "Unable to read selected file"))
                }
            }
            is ChatIntent.AcceptTransfer -> viewModelScope.launch {
                fileTransferEngine.acceptIncomingTransfer(intent.transferId)
            }
            is ChatIntent.DeclineTransfer -> viewModelScope.launch {
                fileTransferEngine.declineIncomingTransfer(intent.transferId)
            }
            is ChatIntent.CancelTransfer -> viewModelScope.launch {
                fileTransferEngine.cancelTransfer(intent.transferId)
            }
            is ChatIntent.RetryTransfer -> viewModelScope.launch {
                fileTransferEngine.retryTransfer(intent.transferId)
            }
            is ChatIntent.SaveMediaToDevice -> viewModelScope.launch {
                val exported = fileStorage.exportExistingFileToDevice(
                    sourcePathOrUri = intent.sourcePathOrUri,
                    fileName = intent.fileName,
                    mimeType = intent.mimeType
                )
                emitEffect(
                    ChatEffect.ShowMessage(
                        if (exported != null) "Saved to Phone Gallery / Downloads"
                        else "Unable to export file"
                    )
                )
            }
            ChatIntent.TrustPeer -> viewModelScope.launch {
                identityTrustRepository.setPeerTrustState(peerDeviceId, PeerTrustState.TRUSTED)
                emitEffect(ChatEffect.ShowMessage("${currentState.peer?.displayName ?: "Peer"} marked as Trusted"))
            }
            ChatIntent.BlockPeer -> viewModelScope.launch {
                identityTrustRepository.setPeerTrustState(peerDeviceId, PeerTrustState.BLOCKED)
                controlChannel.disconnectPeer(peerDeviceId)
                emitEffect(ChatEffect.ShowMessage("${currentState.peer?.displayName ?: "Peer"} blocked"))
                emitEffect(ChatEffect.CloseThread)
            }
            ChatIntent.StartVoiceNote -> voiceNoteEngine.startRecording()
            ChatIntent.StopAndSendVoiceNote -> viewModelScope.launch {
                voiceNoteEngine.stopAndSendVoiceNote(peerDeviceId)
            }
            ChatIntent.CancelVoiceNote -> voiceNoteEngine.cancelRecording()
            is ChatIntent.ToggleVoicePlayback -> voiceNoteEngine.togglePlayback(intent.messageId, intent.localFilePath)
            is ChatIntent.SeekVoicePlayback -> voiceNoteEngine.seekTo(intent.fraction)
            ChatIntent.StartCircularVideoNote -> circularVideoNoteEngine.startRecording(peerDeviceId)
            ChatIntent.StopCircularVideoNote -> circularVideoNoteEngine.stopRecording()
            ChatIntent.CancelCircularVideoNote -> circularVideoNoteEngine.cancelRecording()
            ChatIntent.FlipCircularVideoCamera -> circularVideoNoteEngine.flipCamera()
            ChatIntent.MarkThreadRead -> viewModelScope.launch {
                controlChannel.markThreadReadAndNotify(peerDeviceId)
            }
        }
    }

    private fun scheduleTypingSignal(isTyping: Boolean) {
        typingDebounceJob?.cancel()
        typingDebounceJob = viewModelScope.launch {
            controlChannel.sendTypingIndicator(peerDeviceId, isTyping)
            if (isTyping) {
                delay(3_500L)
                controlChannel.sendTypingIndicator(peerDeviceId, false)
            }
        }
    }

    override fun onCleared() {
        controlChannel.setActiveChatPeer(null)
        voiceNoteEngine.stopPlayback()
        circularVideoNoteEngine.stopPlayback()
        super.onCleared()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
