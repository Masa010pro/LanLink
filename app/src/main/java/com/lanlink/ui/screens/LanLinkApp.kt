package com.lanlink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lanlink.di.LanLinkContainer
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.ThemeMode
import com.lanlink.service.PermissionManager
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.theme.LanLinkTheme
import com.lanlink.ui.viewmodel.CallIntent
import com.lanlink.ui.viewmodel.ChatIntent
import com.lanlink.ui.viewmodel.ChatViewModel
import com.lanlink.ui.viewmodel.NearbyEffect
import com.lanlink.ui.viewmodel.OnboardingIntent
import com.lanlink.ui.viewmodel.SettingsIntent

private enum class MainTab(val title: String, val subtitleDefault: String) {
    NEARBY("Nearby", "Live peers on your Wi-Fi"),
    CHATS("Chats", "Local LAN conversations"),
    CALLS("Calls", "Direct LAN voice & video history")
}

@Composable
fun LanLinkApp(
    container: LanLinkContainer,
    hasStoragePermission: Boolean,
    onStartForegroundService: () -> Unit,
    onCopyToClipboard: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onPickImage: (onPickedUri: (String) -> Unit) -> Unit,
    onPickVideo: (onPickedUri: (String) -> Unit) -> Unit,
    onPickDocument: (onPickedUri: (String) -> Unit) -> Unit,
    onEnsurePermissions: (List<String>) -> Boolean,
    onRequestStoragePermission: (onGranted: () -> Unit) -> Unit,
    onEnterPip: () -> Unit
) {
    val profile by container.identityTrustRepository.observeLocalProfile()
        .collectAsStateWithLifecycle(initialValue = null)

    val themeMode = profile?.themeMode ?: ThemeMode.SYSTEM

    LanLinkTheme(themeMode = themeMode) {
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
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Initializing local keys...",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    }
                }

                !currentProfile.isOnboarded -> {
                    OnboardingScreen(
                        viewModel = onboardingVm,
                        onPickAvatarPhoto = {
                            onPickImage { uri ->
                                onboardingVm.dispatch(OnboardingIntent.UploadAvatarPhoto(uri))
                            }
                        },
                        onCopyToClipboard = onCopyToClipboard,
                        onShowToast = onShowToast,
                        onSetupComplete = onStartForegroundService
                    )
                }

                showSettings -> {
                    SettingsScreen(
                        viewModel = settingsVm,
                        hasStoragePermission = hasStoragePermission,
                        onBack = { showSettings = false },
                        onPickAvatarPhoto = {
                            onPickImage { uri ->
                                settingsVm.dispatch(SettingsIntent.UploadAvatarPhoto(uri))
                            }
                        },
                        onPickCallBackground = { isVideo ->
                            onPickImage { uri ->
                                settingsVm.dispatch(SettingsIntent.UploadCallBackground(isVideo, uri))
                            }
                        },
                        onRequestStoragePermission = onRequestStoragePermission,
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
                        onPickPhoto = { onPickImage { uri -> chatVm.dispatch(ChatIntent.SendFile(uri)) } },
                        onPickVideo = { onPickVideo { uri -> chatVm.dispatch(ChatIntent.SendFile(uri)) } },
                        onPickDocument = { onPickDocument { uri -> chatVm.dispatch(ChatIntent.SendFile(uri)) } },
                        onRequestAudioPermission = { onEnsurePermissions(PermissionManager.requiredForVoiceNote()) },
                        onRequestVideoPermission = { onEnsurePermissions(PermissionManager.requiredForCircularVideoNote()) },
                        onStartCall = { type ->
                            val perms = if (type == CallType.VIDEO) {
                                PermissionManager.requiredForVideoCall()
                            } else {
                                PermissionManager.requiredForVoiceCall()
                            }
                            if (onEnsurePermissions(perms)) {
                                callVm.dispatch(CallIntent.StartCall(peerId, type))
                            }
                        },
                        onShowToast = onShowToast
                    )
                }

                else -> {
                    val totalUnread = (nearbyState.onlinePeers + nearbyState.offlineKnownPeers)
                        .sumOf { it.unreadCount }

                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        topBar = {
                            // Clean Header: User Avatar + Title/Subtitle + Settings Button ONLY
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    PeerAvatar(
                                        initials = currentProfile.initials,
                                        colorPreset = currentProfile.avatarColor,
                                        size = 40.dp,
                                        photoPath = currentProfile.avatarPhotoPath
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = selectedTab.title,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 18.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val sub = when (selectedTab) {
                                            MainTab.NEARBY -> if (nearbyState.networkStatus.isLanReady) {
                                                "Discovering on ${nearbyState.networkStatus.ssid ?: "Local Wi-Fi"}"
                                            } else {
                                                "Wi-Fi offline"
                                            }
                                            else -> selectedTab.subtitleDefault
                                        }
                                        Text(
                                            text = sub,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.clickable {
                                        settingsVm.dispatch(SettingsIntent.RefreshUsage)
                                        showSettings = true
                                    }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Settings,
                                            contentDescription = "Settings",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                            }
                        },
                        bottomBar = {
                            CompactBottomNavBar(
                                selectedTab = selectedTab,
                                unreadChatsCount = totalUnread,
                                onSelectTab = { selectedTab = it }
                            )
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .padding(innerPadding)
                                .fillMaxSize()
                        ) {
                            when (selectedTab) {
                                MainTab.NEARBY -> NearbyTabContent(
                                    state = nearbyState,
                                    onIntent = nearbyVm::dispatch,
                                    onStartCall = { peerId, type ->
                                        val perms = if (type == CallType.VIDEO) {
                                            PermissionManager.requiredForVideoCall()
                                        } else {
                                            PermissionManager.requiredForVoiceCall()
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
                                    peers = nearbyState.onlinePeers + nearbyState.offlineKnownPeers,
                                    onCallPeer = { peerId, type ->
                                        val perms = if (type == CallType.VIDEO) {
                                            PermissionManager.requiredForVideoCall()
                                        } else {
                                            PermissionManager.requiredForVoiceCall()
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
                    callUiState = callState,
                    callEngine = container.callEngine,
                    onIntent = callVm::dispatch,
                    onEnterPip = onEnterPip
                )
            }
        }
    }
}

/**
 * Compact Bottom Navigation Bar (~30% smaller footprint, anchored low) matching `lanlink_ui_prototype.html`.
 */
@Composable
private fun CompactBottomNavBar(
    selectedTab: MainTab,
    unreadChatsCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 5.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            CompactNavItem(
                label = "Nearby",
                icon = Icons.Rounded.WifiTethering,
                selected = selectedTab == MainTab.NEARBY,
                badgeCount = 0,
                onClick = { onSelectTab(MainTab.NEARBY) }
            )
            CompactNavItem(
                label = "Chats",
                icon = Icons.Rounded.ChatBubble,
                selected = selectedTab == MainTab.CHATS,
                badgeCount = unreadChatsCount,
                onClick = { onSelectTab(MainTab.CHATS) }
            )
            CompactNavItem(
                label = "Calls",
                icon = Icons.Rounded.Call,
                selected = selectedTab == MainTab.CALLS,
                badgeCount = 0,
                onClick = { onSelectTab(MainTab.CALLS) }
            )
        }
    }
}

@Composable
private fun CompactNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit
) {
    val contentColor = if (selected) LanLinkColors.SkyPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 40.dp, height = 22.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) LanLinkColors.SkyPrimary.copy(alpha = 0.15f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-3).dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(LanLinkColors.SkyPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (badgeCount > 9) "9+" else "$badgeCount",
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor
        )
    }
}
