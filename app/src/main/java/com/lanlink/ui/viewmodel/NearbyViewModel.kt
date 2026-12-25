package com.lanlink.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.domain.model.NetworkStatus
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.ui.mvi.MviViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class NearbyUiState(
    val localProfile: LocalProfile? = null,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val searchQuery: String = "",
    val onlinePeers: List<LanPeer> = emptyList(),
    val offlineKnownPeers: List<LanPeer> = emptyList(),
    val latestMessagesByPeer: Map<String, ChatMessage> = emptyMap()
)

sealed interface NearbyIntent {
    data class UpdateSearchQuery(val query: String) : NearbyIntent
    data object ToggleDiscoverable : NearbyIntent
    data class SetPeerTrust(val deviceId: String, val trustState: PeerTrustState) : NearbyIntent
    data class OpenPeerChat(val deviceId: String) : NearbyIntent
}

sealed interface NearbyEffect {
    data class NavigateToChat(val peerDeviceId: String) : NearbyEffect
    data class ShowStatusToast(val message: String) : NearbyEffect
}

/**
 * Connects directly to Tab 1 (Nearby Discovery), Persistent Top LAN Status Strip,
 * Stealth Mode visibility toggle, and Peer Trust/Block actions.
 */
class NearbyViewModel(
    private val identityTrustRepository: IdentityTrustRepository,
    private val chatRepository: ChatRepository,
    private val sessionCoordinator: LanLinkSessionCoordinator
) : MviViewModel<NearbyUiState, NearbyIntent, NearbyEffect>(NearbyUiState()) {

    private val searchQueryFlow = kotlinx.coroutines.flow.MutableStateFlow("")

    init {
        viewModelScope.launch {
            combine(
                identityTrustRepository.observeLocalProfile(),
                sessionCoordinator.networkStatus,
                identityTrustRepository.observePeers(),
                chatRepository.observeLatestMessagePerPeer(),
                searchQueryFlow
            ) { profile, status, peers, latestMap, query ->
                val q = query.trim().lowercase()
                val visiblePeers = peers
                    .filter { it.trustState != PeerTrustState.BLOCKED }
                    .filter { peer ->
                        q.isEmpty() ||
                            peer.displayName.lowercase().contains(q) ||
                            peer.deviceTag.lowercase().contains(q) ||
                            peer.deviceId.lowercase().contains(q)
                    }
                NearbyUiState(
                    localProfile = profile,
                    networkStatus = status,
                    searchQuery = query,
                    onlinePeers = visiblePeers.filter { it.isOnline },
                    offlineKnownPeers = visiblePeers.filter { !it.isOnline },
                    latestMessagesByPeer = latestMap
                )
            }.collect { updated ->
                setState { updated }
            }
        }
    }

    override fun dispatch(intent: NearbyIntent) {
        when (intent) {
            is NearbyIntent.UpdateSearchQuery -> {
                searchQueryFlow.value = intent.query
            }
            NearbyIntent.ToggleDiscoverable -> {
                val current = currentState.localProfile?.isDiscoverable ?: true
                val next = !current
                viewModelScope.launch {
                    identityTrustRepository.setDiscoverable(next)
                    emitEffect(
                        NearbyEffect.ShowStatusToast(
                            if (next) "Visible on local network" else "Stealth Mode enabled (not broadcasting)"
                        )
                    )
                }
            }
            is NearbyIntent.SetPeerTrust -> {
                viewModelScope.launch {
                    identityTrustRepository.setPeerTrustState(intent.deviceId, intent.trustState)
                }
            }
            is NearbyIntent.OpenPeerChat -> {
                emitEffect(NearbyEffect.NavigateToChat(intent.deviceId))
            }
        }
    }
}
