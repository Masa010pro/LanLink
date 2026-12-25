package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.LocalProfile
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val displayName: String = "",
    val deviceTag: String = "",
    val selectedColor: AvatarColorPreset = AvatarColorPreset.SKY_INDIGO,
    val initialsPreview: String = "LL",
    val deviceId: String = "",
    val publicKeyFingerprintHex: String = "",
    val isReady: Boolean = false,
    val validationError: String? = null
) {
    val canJoin: Boolean
        get() = displayName.trim().isNotEmpty()
}

sealed interface OnboardingIntent {
    data class UpdateDisplayName(val value: String) : OnboardingIntent
    data class UpdateDeviceTag(val value: String) : OnboardingIntent
    data class SelectAvatarColor(val color: AvatarColorPreset) : OnboardingIntent
    data object CopyDeviceId : OnboardingIntent
    data object CompleteSetup : OnboardingIntent
}

sealed interface OnboardingEffect {
    data class CopyToClipboard(val text: String) : OnboardingEffect
    data object NavigateToMain : OnboardingEffect
}

/**
 * Connects directly to Screen 1: One-Time Local Profile Setup.
 */
class OnboardingViewModel(
    private val identityTrustRepository: IdentityTrustRepository
) : MviViewModel<OnboardingUiState, OnboardingIntent, OnboardingEffect>(OnboardingUiState()) {

    init {
        viewModelScope.launch {
            val keys = identityTrustRepository.getIdentityKeys()
            identityTrustRepository.observeLocalProfile().collect { profile ->
                setState {
                    copy(
                        displayName = if (displayName.isEmpty()) profile.displayName else displayName,
                        deviceTag = if (deviceTag.isEmpty()) profile.deviceTag else deviceTag,
                        selectedColor = profile.avatarColor,
                        initialsPreview = LocalProfile.computeInitials(
                            if (displayName.isEmpty()) profile.displayName else displayName
                        ),
                        deviceId = keys.deviceId,
                        publicKeyFingerprintHex = keys.publicKeyFingerprintHex,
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
            is OnboardingIntent.UpdateDeviceTag -> {
                setState { copy(deviceTag = intent.value.take(LocalProfile.MAX_DEVICE_TAG_LENGTH)) }
            }
            is OnboardingIntent.SelectAvatarColor -> {
                setState { copy(selectedColor = intent.color) }
            }
            OnboardingIntent.CopyDeviceId -> {
                if (currentState.deviceId.isNotBlank()) {
                    emitEffect(OnboardingEffect.CopyToClipboard(currentState.deviceId))
                }
            }
            OnboardingIntent.CompleteSetup -> {
                if (!currentState.canJoin) {
                    setState { copy(validationError = "Please enter a display name") }
                    return
                }
                viewModelScope.launch {
                    identityTrustRepository.saveLocalProfile(
                        displayName = currentState.displayName,
                        deviceTag = currentState.deviceTag,
                        avatarColor = currentState.selectedColor,
                        markOnboarded = true
                    )
                    emitEffect(OnboardingEffect.NavigateToMain)
                }
            }
        }
    }
}
