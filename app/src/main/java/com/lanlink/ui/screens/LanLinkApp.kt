package com.lanlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.di.LanLinkContainer
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.PersistentLanStatusStrip
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.CallIntent
import com.lanlink.ui.viewmodel.ChatIntent
import com.lanlink.ui.viewmodel.ChatViewModel
import com.lanlink.ui.viewmodel.NearbyEffect
import com.lanlink.ui.viewmodel.NearbyIntent

private enum class MainTab(val title: String) {
    NEARBY("Nearby"),
    CHATS("Chats"),
    CALLS("Calls")
}

@Composable
fun LanLinkApp(
    container: LanLinkContainer,
    onStartForegroundService: () -> Unit,
    onCopyToClipboard: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onPickFileForChat: (onPickedUri: (String) -> Unit) -> Unit,
    onEnsurePermissions: (List<String>) -> Boolean,
    onEnterPip: () -> Unit
) {
    val profile by container.identityTrustRepository.observeLocalProfile()
        .collectAsStateWithLifecycle(initialValue = null)

    val onboardingVm = remember { container.createOnboardingViewModel() }
    val nearbyVm = remember { container.createNearbyViewModel() }
    val callVm = remember { container.createCallViewModel() }
    val settingsVm = remember { container.createSettingsViewModel() }

    val nearbyState by nearbyVm.state.collectAsStateWithLifecycle()
    val callState by callVm.state.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableStateOf(MainTab.NEARBY) }
    var activeChatPeerId by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(profile?.isOnboarded) {
        if (profile?.isOnboarded == true) {
            onStartForegroundService()
        }
    }

    LaunchedEffect(nearbyVm) {
        nearbyVm.effects.collect { effect ->
            when (effect) {
                is NearbyEffect.NavigateToChat -> activeChatPeerId = effect.peerDeviceId
                is NearbyEffect.ShowStatusToast -> onShowToast(effect.message)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
    ) {
        val currentProfile = profile
        when {
            currentProfile == null -> {
                // Brief cold-start key loading
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Initializing local keys...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            !currentProfile.isOnboarded -> {
                OnboardingScreen(
                    viewModel = onboardingVm,
                    onCopyToClipboard = onCopyToClipboard,
                    onSetupComplete = onStartForegroundService
                )
            }

            showSettings -> {
                SettingsScreen(
                    viewModel = settingsVm,
                    onBack = { showSettings = false },
                    onCopyToClipboard = onCopyToClipboard,
                    onShowMessage = onShowToast
                )
            }

            activeChatPeerId != null -> {
                val peerId = activeChatPeerId!!
                val chatVm: ChatViewModel = remember(peerId) { container.createChatViewModel(peerId) }
                DisposableEffect(peerId) {
                    onDispose { container.controlChannelEngine.setActiveChatPeer(null) }
                }
                ChatThreadScreen(
                    viewModel = chatVm,
                    circularVideoNoteEngine = container.circularVideoNoteEngine,
                    onBack = { activeChatPeerId = null },
                    onPickFile = {
                        onPickFileForChat { uriString ->
                            chatVm.dispatch(ChatIntent.SendFile(uriString))
                        }
                    },
                    onRequestAudioPermission = {
                        onEnsurePermissions(com.lanlink.service.PermissionManager.requiredForVoiceNote())
                    },
                    onRequestVideoPermission = {
                        onEnsurePermissions(com.lanlink.service.PermissionManager.requiredForCircularVideoNote())
                    },
                    onStartCall = { type ->
                        val perms = if (type == CallType.VIDEO) {
                            com.lanlink.service.PermissionManager.requiredForVideoCall()
                        } else {
                            com.lanlink.service.PermissionManager.requiredForVoiceCall()
                        }
                        if (onEnsurePermissions(perms)) {
                            callVm.dispatch(CallIntent.StartCall(peerId, type))
                        }
                    }
                )
            }

            else -> {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.clickable { showSettings = true }
                                ) {
                                    PeerAvatar(
                                        initials = currentProfile.initials,
                                        colorPreset = currentProfile.avatarColor,
                                        size = 38.dp
                                    )
                                    Column {
                                        Text(
                                            text = selectedTab.title,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 19.sp
                                        )
                                        Text(
                                            text = "${currentProfile.displayName} • ${currentProfile.deviceId}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { nearbyVm.dispatch(NearbyIntent.ToggleDiscoverable) }) {
                                        Icon(
                                            imageVector = if (currentProfile.isDiscoverable) {
                                                Icons.Default.Visibility
                                            } else {
                                                Icons.Default.VisibilityOff
                                            },
                                            contentDescription = "Toggle LAN Visibility",
                                            tint = if (currentProfile.isDiscoverable) {
                                                LanLinkColors.EmeraldOnline
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    IconButton(onClick = { showSettings = true }) {
                                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                                    }
                                }
                            }
                            PersistentLanStatusStrip(status = nearbyState.networkStatus)
                        }
                    },
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            NavigationBarItem(
                                selected = selectedTab == MainTab.NEARBY,
                                onClick = { selectedTab = MainTab.NEARBY },
                                icon = { Icon(Icons.Default.Radar, contentDescription = null) },
                                label = { Text("Nearby") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.CHATS,
                                onClick = { selectedTab = MainTab.CHATS },
                                icon = { Icon(Icons.Default.Chat, contentDescription = null) },
                                label = { Text("Chats") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.CALLS,
                                onClick = { selectedTab = MainTab.CALLS },
                                icon = { Icon(Icons.Default.Call, contentDescription = null) },
                                label = { Text("Calls") }
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
                        when (selectedTab) {
                            MainTab.NEARBY -> NearbyTabContent(
                                state = nearbyState,
                                onIntent = nearbyVm::dispatch,
                                onStartCall = { peerId, type ->
                                    val perms = if (type == CallType.VIDEO) {
                                        com.lanlink.service.PermissionManager.requiredForVideoCall()
                                    } else {
                                        com.lanlink.service.PermissionManager.requiredForVoiceCall()
                                    }
                                    if (onEnsurePermissions(perms)) {
                                        callVm.dispatch(CallIntent.StartCall(peerId, type))
                                    }
                                }
                            )

                            MainTab.CHATS -> ChatsTabContent(
                                state = nearbyState,
                                onOpenChat = { peerId -> activeChatPeerId = peerId }
                            )

                            MainTab.CALLS -> CallsTabContent(
                                callHistory = callState.callHistory,
                                onCallPeer = { peerId, type ->
                                    val perms = if (type == CallType.VIDEO) {
                                        com.lanlink.service.PermissionManager.requiredForVideoCall()
                                    } else {
                                        com.lanlink.service.PermissionManager.requiredForVoiceCall()
                                    }
                                    if (onEnsurePermissions(perms)) {
                                        callVm.dispatch(CallIntent.StartCall(peerId, type))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Full-screen Direct LAN Call Overlay whenever a call is ringing, connecting, or active
        val activeCall = callState.activeCall
        if (activeCall != null && activeCall.state != CallState.IDLE) {
            ActiveCallOverlay(
                session = activeCall,
                callEngine = container.callEngine,
                onIntent = callVm::dispatch,
                onEnterPip = onEnterPip
            )
        }
    }
}
