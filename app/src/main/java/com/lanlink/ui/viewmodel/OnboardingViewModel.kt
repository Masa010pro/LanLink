package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.ThemeMode
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val displayName: String = "",
    val avatarPhotoPath: String? = null,
    val initialsPreview: String = "LL",
    val displayDeviceId: String = "LN-OFFLINE-0000",
    val localIpv4: String? = null,
    val isWifiConnected: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isReady: Boolean = false,
    val validationError: String? = null
) {
    val canJoin: Boolean
        get() = displayName.trim().isNotEmpty()
}

sealed interface OnboardingIntent {
    data class UpdateDisplayName(val value: String) : OnboardingIntent
    data class UploadAvatarPhoto(val sourceUri: String) : OnboardingIntent
    data object RemoveAvatarPhoto : OnboardingIntent
    data object CycleThemeMode : OnboardingIntent
    data object CopyDeviceId : OnboardingIntent
    data object CompleteSetup : OnboardingIntent
}

sealed interface OnboardingEffect {
    data class CopyToClipboard(val text: String) : OnboardingEffect
    data class ShowToast(val message: String) : OnboardingEffect
    data object NavigateToMain : OnboardingEffect
}

/**
 * Connects directly to Screen 1: Minimalist One-Time Local Setup.
 */
class OnboardingViewModel(
    private val identityTrustRepository: IdentityTrustRepository,
    private val fileStorage: LanFileStorage,
    private val sessionCoordinator: LanLinkSessionCoordinator
) : MviViewModel<OnboardingUiState, OnboardingIntent, OnboardingEffect>(OnboardingUiState()) {

    init {
        viewModelScope.launch {
            identityTrustRepository.getIdentityKeys()
            combine(
                identityTrustRepository.observeLocalProfile(),
                sessionCoordinator.networkStatus
            ) { profile, net -> profile to net }
                .collect { (profile, net) ->
                    val nameToShow = if (currentState.isReady && currentState.displayName.isNotEmpty()) {
                        currentState.displayName
                    } else {
                        profile.displayName
                    }
                    setState {
                        copy(
                            displayName = nameToShow,
                            avatarPhotoPath = profile.avatarPhotoPath,
                            initialsPreview = LocalProfile.computeInitials(nameToShow),
                            displayDeviceId = net.ipv4DisplayDeviceId,
                            localIpv4 = net.localIpv4,
                            isWifiConnected = net.isLanReady,
                            themeMode = profile.themeMode,
                            isReady = true
                        )
                    }
                }
        }
    }

    override fun dispatch(intent: OnboardingIntent) {
        when (intent) {
            is OnboardingIntent.UpdateDisplayName -> {
                val trimmed = intent.value.take(LocalProfile.MAX_DISPLAY_NAME_LENGTH)
                setState {
                    copy(
                        displayName = trimmed,
                        initialsPreview = LocalProfile.computeInitials(trimmed),
                        validationError = null
                    )
                }
            }
            is OnboardingIntent.UploadAvatarPhoto -> viewModelScope.launch {
                runCatching {
                    val savedPath = fileStorage.saveUserPickedImage(intent.sourceUri, "profile_avatar")
                    currentState.avatarPhotoPath?.let { old -> fileStorage.deleteFileQuietly(old) }
                    identityTrustRepository.setAvatarPhotoPath(savedPath)
                    emitEffect(OnboardingEffect.ShowToast("Profile picture updated"))
                }.onFailure {
                    emitEffect(OnboardingEffect.ShowToast("Unable to load selected photo"))
                }
            }
            OnboardingIntent.RemoveAvatarPhoto -> viewModelScope.launch {
                currentState.avatarPhotoPath?.let { old -> fileStorage.deleteFileQuietly(old) }
                identityTrustRepository.setAvatarPhotoPath(null)
                emitEffect(OnboardingEffect.ShowToast("Profile photo removed"))
            }
            OnboardingIntent.CycleThemeMode -> viewModelScope.launch {
                val order = ThemeMode.entries
                val next = order[(order.indexOf(currentState.themeMode) + 1) % order.size]
                identityTrustRepository.setThemeMode(next)
                emitEffect(OnboardingEffect.ShowToast("Theme: ${next.name.lowercase().replaceFirstChar { it.uppercase() }}"))
            }
            OnboardingIntent.CopyDeviceId -> {
                emitEffect(OnboardingEffect.CopyToClipboard(currentState.displayDeviceId))
            }
            OnboardingIntent.CompleteSetup -> {
                if (!currentState.canJoin) {
                    setState { copy(validationError = "Please enter your Full Name") }
                    return
                }
                viewModelScope.launch {
                    identityTrustRepository.saveLocalProfile(
                        displayName = currentState.displayName,
                        deviceTag = android.os.Build.MODEL.orEmpty(),
                        avatarColor = AvatarColorPreset.SKY_INDIGO,
                        markOnboarded = true
                    )
                    emitEffect(OnboardingEffect.NavigateToMain)
                }
            }
        }
    }
}
