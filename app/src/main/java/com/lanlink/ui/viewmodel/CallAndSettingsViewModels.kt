package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.CallLogRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.ActiveCallSession
import com.lanlink.domain.model.AudioRoute
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallAudioQuality
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.CallVideoQuality
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.LocalUsageSummary
import com.lanlink.domain.model.NetworkStatus
import com.lanlink.domain.model.NotificationCategory
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.ThemeMode
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// =============================================================================
// CALLING VIEWMODEL (Voice/Video Call Controls + Custom Backgrounds + Call Logs)
// =============================================================================

data class CallUiState(
    val activeCall: ActiveCallSession? = null,
    val callHistory: List<CallLogEntry> = emptyList(),
    val audioCallBgPath: String? = null,
    val videoCallBgPath: String? = null,
    val videoQuality: CallVideoQuality = CallVideoQuality.HIGHEST,
    val audioQuality: CallAudioQuality = CallAudioQuality.HIGHEST,
    val selfInitials: String = "LL"
)

sealed interface CallIntent {
    data class StartCall(val peerDeviceId: String, val callType: CallType) : CallIntent
    data object AcceptCall : CallIntent
    data object DeclineCall : CallIntent
    data object Hangup : CallIntent
    data object ToggleMute : CallIntent
    data object ToggleCamera : CallIntent
    data object FlipCamera : CallIntent
    data class SelectAudioRoute(val route: AudioRoute) : CallIntent
    data object RequestVideoUpgrade : CallIntent
    data object AcceptVideoUpgrade : CallIntent
    data object RejectVideoUpgrade : CallIntent
    data class SetPipMode(val enabled: Boolean) : CallIntent
}

sealed interface CallEffect {
    data class ShowCallError(val message: String) : CallEffect
}

class CallViewModel(
    private val callEngine: LanWebRtcCallEngine,
    private val callLogRepository: CallLogRepository,
    private val identityTrustRepository: IdentityTrustRepository
) : MviViewModel<CallUiState, CallIntent, CallEffect>(CallUiState()) {

    init {
        viewModelScope.launch {
            combine(
                callEngine.callSession,
                callLogRepository.observeAllCallLogs(),
                identityTrustRepository.observeLocalProfile()
            ) { session, logs, profile ->
                CallUiState(
                    activeCall = session,
                    callHistory = logs,
                    audioCallBgPath = profile.audioCallBgPath,
                    videoCallBgPath = profile.videoCallBgPath,
                    videoQuality = profile.videoQuality,
                    audioQuality = profile.audioQuality,
                    selfInitials = profile.initials
                )
            }.collect { updated -> setState { updated } }
        }
    }

    override fun dispatch(intent: CallIntent) {
        when (intent) {
            is CallIntent.StartCall -> viewModelScope.launch {
                val started = callEngine.startOutgoingCall(intent.peerDeviceId, intent.callType)
                if (!started) {
                    emitEffect(CallEffect.ShowCallError("Unable to reach peer on local Wi-Fi"))
                }
            }
            CallIntent.AcceptCall -> viewModelScope.launch { callEngine.acceptIncomingCall() }
            CallIntent.DeclineCall -> viewModelScope.launch { callEngine.declineIncomingCall() }
            CallIntent.Hangup -> viewModelScope.launch { callEngine.hangup() }
            CallIntent.ToggleMute -> callEngine.toggleMute()
            CallIntent.ToggleCamera -> callEngine.toggleCamera()
            CallIntent.FlipCamera -> callEngine.flipCamera()
            is CallIntent.SelectAudioRoute -> callEngine.selectAudioRoute(intent.route)
            CallIntent.RequestVideoUpgrade -> viewModelScope.launch { callEngine.requestVideoUpgrade() }
            CallIntent.AcceptVideoUpgrade -> viewModelScope.launch { callEngine.acceptVideoUpgrade() }
            CallIntent.RejectVideoUpgrade -> viewModelScope.launch { callEngine.rejectVideoUpgrade() }
            is CallIntent.SetPipMode -> callEngine.setPipMode(intent.enabled)
        }
    }
}

// =============================================================================
// ACCOUNT & APP SETTINGS VIEWMODEL
// =============================================================================

data class SettingsUiState(
    val profile: LocalProfile? = null,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val usageSummary: LocalUsageSummary = LocalUsageSummary(),
    val blockedPeers: List<LanPeer> = emptyList()
)

sealed interface SettingsIntent {
    data class SaveFullName(val fullName: String) : SettingsIntent
    data class UploadAvatarPhoto(val sourceUri: String) : SettingsIntent
    data object RemoveAvatarPhoto : SettingsIntent
    data class SetDiscoverable(val enabled: Boolean) : SettingsIntent
    data class SetAutoAcceptTrustedFiles(val enabled: Boolean) : SettingsIntent
    data class SetReadReceipts(val enabled: Boolean) : SettingsIntent
    data class SetNotificationsMaster(val enabled: Boolean) : SettingsIntent
    data class SetNotificationCategory(val category: NotificationCategory, val enabled: Boolean) : SettingsIntent
    data class UploadCallBackground(val isVideo: Boolean, val sourceUri: String) : SettingsIntent
    data class RemoveCallBackground(val isVideo: Boolean) : SettingsIntent
    data class SetKeepInBackground(val enabled: Boolean) : SettingsIntent
    data class SetAutoScan(val enabled: Boolean) : SettingsIntent
    data class SetVideoQuality(val quality: CallVideoQuality) : SettingsIntent
    data class SetAudioQuality(val quality: CallAudioQuality) : SettingsIntent
    data class SetSaveToGallery(val enabled: Boolean) : SettingsIntent
    data class SetSaveToFiles(val enabled: Boolean) : SettingsIntent
    data class SetThemeMode(val mode: ThemeMode) : SettingsIntent
    data object CycleThemeMode : SettingsIntent
    data object RefreshUsage : SettingsIntent
    data object ClearLocalMediaCache : SettingsIntent
    data class UnblockPeer(val deviceId: String) : SettingsIntent
}

sealed interface SettingsEffect {
    data class ShowMessage(val message: String) : SettingsEffect
}

class SettingsViewModel(
    private val identityTrustRepository: IdentityTrustRepository,
    private val callLogRepository: CallLogRepository,
    private val fileStorage: LanFileStorage,
    private val sessionCoordinator: LanLinkSessionCoordinator
) : MviViewModel<SettingsUiState, SettingsIntent, SettingsEffect>(SettingsUiState()) {

    private val usageFlow = MutableStateFlow(LocalUsageSummary())

    init {
        viewModelScope.launch {
            combine(
                identityTrustRepository.observeLocalProfile(),
                sessionCoordinator.networkStatus,
                usageFlow,
                identityTrustRepository.observePeersByTrust(PeerTrustState.BLOCKED)
            ) { profile, status, usage, blocked ->
                SettingsUiState(
                    profile = profile,
                    networkStatus = status,
                    usageSummary = usage,
                    blockedPeers = blocked
                )
            }.collect { updated -> setState { updated } }
        }

        viewModelScope.launch {
            callLogRepository.observeAllCallLogs().collect { logs ->
                val videoCount = logs.count { it.callType == CallType.VIDEO }
                val audioCount = logs.count { it.callType == CallType.VOICE }
                usageFlow.value = fileStorage.computeDiskUsage(videoCount, audioCount)
            }
        }
    }

    override fun dispatch(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.SaveFullName -> {
                val trimmed = intent.fullName.trim()
                if (trimmed.isEmpty()) {
                    emitEffect(SettingsEffect.ShowMessage("Full name cannot be empty"))
                    return
                }
                viewModelScope.launch {
                    val current = currentState.profile
                    identityTrustRepository.saveLocalProfile(
                        displayName = trimmed,
                        deviceTag = current?.deviceTag.orEmpty(),
                        avatarColor = current?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                        markOnboarded = true
                    )
                    emitEffect(SettingsEffect.ShowMessage("Full name updated"))
                }
            }
            is SettingsIntent.UploadAvatarPhoto -> viewModelScope.launch {
                runCatching {
                    val saved = fileStorage.saveUserPickedImage(intent.sourceUri, "profile_avatar")
                    currentState.profile?.avatarPhotoPath?.let { fileStorage.deleteFileQuietly(it) }
                    identityTrustRepository.setAvatarPhotoPath(saved)
                    emitEffect(SettingsEffect.ShowMessage("Profile picture updated"))
                }.onFailure {
                    emitEffect(SettingsEffect.ShowMessage("Unable to update profile picture"))
                }
            }
            SettingsIntent.RemoveAvatarPhoto -> viewModelScope.launch {
                currentState.profile?.avatarPhotoPath?.let { fileStorage.deleteFileQuietly(it) }
                identityTrustRepository.setAvatarPhotoPath(null)
                emitEffect(SettingsEffect.ShowMessage("Profile photo removed"))
            }
            is SettingsIntent.SetDiscoverable -> viewModelScope.launch {
                identityTrustRepository.setDiscoverable(intent.enabled)
                emitEffect(SettingsEffect.ShowMessage(if (intent.enabled) "Visible on LAN" else "Stealth Mode enabled"))
            }
            is SettingsIntent.SetAutoAcceptTrustedFiles -> viewModelScope.launch {
                identityTrustRepository.setAutoAcceptTrustedFiles(intent.enabled)
            }
            is SettingsIntent.SetReadReceipts -> viewModelScope.launch {
                identityTrustRepository.setReadReceipts(intent.enabled)
            }
            is SettingsIntent.SetNotificationsMaster -> viewModelScope.launch {
                identityTrustRepository.setNotificationsMaster(intent.enabled)
            }
            is SettingsIntent.SetNotificationCategory -> viewModelScope.launch {
                identityTrustRepository.setNotificationCategory(intent.category, intent.enabled)
                emitEffect(SettingsEffect.ShowMessage("${intent.category.title} notifications ${if (intent.enabled) "ON" else "OFF"}"))
            }
            is SettingsIntent.UploadCallBackground -> viewModelScope.launch {
                runCatching {
                    val key = if (intent.isVideo) "video_call_bg" else "audio_call_bg"
                    val saved = fileStorage.saveUserPickedImage(intent.sourceUri, key)
                    val prev = if (intent.isVideo) currentState.profile?.videoCallBgPath else currentState.profile?.audioCallBgPath
                    prev?.let { fileStorage.deleteFileQuietly(it) }
                    identityTrustRepository.setCallBackgroundPath(intent.isVideo, saved)
                    emitEffect(
                        SettingsEffect.ShowMessage(
                            if (intent.isVideo) "Video call background photo updated"
                            else "Audio call background photo updated"
                        )
                    )
                }.onFailure {
                    emitEffect(SettingsEffect.ShowMessage("Could not load selected photo"))
                }
            }
            is SettingsIntent.RemoveCallBackground -> viewModelScope.launch {
                val prev = if (intent.isVideo) currentState.profile?.videoCallBgPath else currentState.profile?.audioCallBgPath
                prev?.let { fileStorage.deleteFileQuietly(it) }
                identityTrustRepository.setCallBackgroundPath(intent.isVideo, null)
                emitEffect(
                    SettingsEffect.ShowMessage(
                        if (intent.isVideo) "Video call background reset to default"
                        else "Audio call background reset to default"
                    )
                )
            }
            is SettingsIntent.SetKeepInBackground -> viewModelScope.launch {
                identityTrustRepository.setKeepInBackground(intent.enabled)
            }
            is SettingsIntent.SetAutoScan -> viewModelScope.launch {
                identityTrustRepository.setAutoScan(intent.enabled)
            }
            is SettingsIntent.SetVideoQuality -> viewModelScope.launch {
                identityTrustRepository.setVideoQuality(intent.quality)
                emitEffect(SettingsEffect.ShowMessage("Video quality: ${intent.quality.label}"))
            }
            is SettingsIntent.SetAudioQuality -> viewModelScope.launch {
                identityTrustRepository.setAudioQuality(intent.quality)
                emitEffect(SettingsEffect.ShowMessage("Audio quality: ${intent.quality.label}"))
            }
            is SettingsIntent.SetSaveToGallery -> viewModelScope.launch {
                identityTrustRepository.setSaveToGallery(intent.enabled)
                emitEffect(SettingsEffect.ShowMessage("Save to Gallery ${if (intent.enabled) "enabled" else "disabled"}"))
            }
            is SettingsIntent.SetSaveToFiles -> viewModelScope.launch {
                identityTrustRepository.setSaveToFiles(intent.enabled)
                emitEffect(SettingsEffect.ShowMessage("Save to Phone Files ${if (intent.enabled) "enabled" else "disabled"}"))
            }
            is SettingsIntent.SetThemeMode -> viewModelScope.launch {
                identityTrustRepository.setThemeMode(intent.mode)
                emitEffect(SettingsEffect.ShowMessage("Theme: ${intent.mode.name.lowercase().replaceFirstChar { it.uppercase() }}"))
            }
            SettingsIntent.CycleThemeMode -> {
                val current = currentState.profile?.themeMode ?: ThemeMode.SYSTEM
                val order = ThemeMode.entries
                val next = order[(order.indexOf(current) + 1) % order.size]
                dispatch(SettingsIntent.SetThemeMode(next))
            }
            SettingsIntent.RefreshUsage -> viewModelScope.launch {
                val u = usageFlow.value
                usageFlow.value = fileStorage.computeDiskUsage(u.videoCallsCount, u.audioCallsCount)
            }
            SettingsIntent.ClearLocalMediaCache -> viewModelScope.launch {
                fileStorage.clearLocalMediaCache()
                val u = usageFlow.value
                usageFlow.value = fileStorage.computeDiskUsage(u.videoCallsCount, u.audioCallsCount)
                emitEffect(SettingsEffect.ShowMessage("Local media cache cleared"))
            }
            is SettingsIntent.UnblockPeer -> viewModelScope.launch {
                identityTrustRepository.setPeerTrustState(intent.deviceId, PeerTrustState.NEW)
                emitEffect(SettingsEffect.ShowMessage("Peer unblocked"))
            }
        }
    }
}
