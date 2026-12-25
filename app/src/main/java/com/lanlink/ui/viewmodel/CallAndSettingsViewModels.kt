package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.CallLogRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.ActiveCallSession
import com.lanlink.domain.model.AudioRoute
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.NetworkStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// =============================================================================
// CALLING VIEWMODEL (Voice/Video Call Controls + Call Log History)
// =============================================================================

data class CallUiState(
    val activeCall: ActiveCallSession? = null,
    val callHistory: List<CallLogEntry> = emptyList()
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
    private val callLogRepository: CallLogRepository
) : MviViewModel<CallUiState, CallIntent, CallEffect>(CallUiState()) {

    init {
        viewModelScope.launch {
            combine(
                callEngine.callSession,
                callLogRepository.observeAllCallLogs()
            ) { session, logs ->
                CallUiState(activeCall = session, callHistory = logs)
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
// NETWORK & PROFILE SETTINGS VIEWMODEL
// =============================================================================

data class SettingsUiState(
    val profile: LocalProfile? = null,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val trustedPeers: List<LanPeer> = emptyList(),
    val blockedPeers: List<LanPeer> = emptyList()
)

sealed interface SettingsIntent {
    data class UpdateProfile(
        val displayName: String,
        val deviceTag: String,
        val avatarColor: AvatarColorPreset
    ) : SettingsIntent

    data class SetDiscoverable(val enabled: Boolean) : SettingsIntent
    data class SetAutoAcceptTrustedFiles(val enabled: Boolean) : SettingsIntent
    data class SetAutoAcceptTrustedCalls(val enabled: Boolean) : SettingsIntent
    data class UpdatePeerTrust(val deviceId: String, val trustState: PeerTrustState) : SettingsIntent
    data object CopyDeviceId : SettingsIntent
    data object CopyFingerprint : SettingsIntent
}

sealed interface SettingsEffect {
    data class CopyToClipboard(val label: String, val value: String) : SettingsEffect
    data class ShowMessage(val message: String) : SettingsEffect
}

class SettingsViewModel(
    private val identityTrustRepository: IdentityTrustRepository,
    private val sessionCoordinator: LanLinkSessionCoordinator
) : MviViewModel<SettingsUiState, SettingsIntent, SettingsEffect>(SettingsUiState()) {

    init {
        viewModelScope.launch {
            combine(
                identityTrustRepository.observeLocalProfile(),
                sessionCoordinator.networkStatus,
                identityTrustRepository.observePeersByTrust(PeerTrustState.TRUSTED),
                identityTrustRepository.observePeersByTrust(PeerTrustState.BLOCKED)
            ) { profile, status, trusted, blocked ->
                SettingsUiState(
                    profile = profile,
                    networkStatus = status,
                    trustedPeers = trusted,
                    blockedPeers = blocked
                )
            }.collect { updated -> setState { updated } }
        }
    }

    override fun dispatch(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.UpdateProfile -> viewModelScope.launch {
                identityTrustRepository.saveLocalProfile(
                    displayName = intent.displayName,
                    deviceTag = intent.deviceTag,
                    avatarColor = intent.avatarColor,
                    markOnboarded = true
                )
                emitEffect(SettingsEffect.ShowMessage("Local profile updated"))
            }
            is SettingsIntent.SetDiscoverable -> viewModelScope.launch {
                identityTrustRepository.setDiscoverable(intent.enabled)
            }
            is SettingsIntent.SetAutoAcceptTrustedFiles -> viewModelScope.launch {
                identityTrustRepository.setAutoAcceptTrustedFiles(intent.enabled)
            }
            is SettingsIntent.SetAutoAcceptTrustedCalls -> viewModelScope.launch {
                identityTrustRepository.setAutoAcceptTrustedCalls(intent.enabled)
            }
            is SettingsIntent.UpdatePeerTrust -> viewModelScope.launch {
                identityTrustRepository.setPeerTrustState(intent.deviceId, intent.trustState)
            }
            SettingsIntent.CopyDeviceId -> {
                currentState.profile?.deviceId?.let {
                    emitEffect(SettingsEffect.CopyToClipboard("Device ID", it))
                }
            }
            SettingsIntent.CopyFingerprint -> {
                currentState.profile?.publicKeyFingerprintHex?.let {
                    emitEffect(SettingsEffect.CopyToClipboard("Public Key Fingerprint", it))
                }
            }
        }
    }
}
