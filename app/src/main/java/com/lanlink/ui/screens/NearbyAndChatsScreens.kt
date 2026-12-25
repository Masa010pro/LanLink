package com.lanlink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.ChatMessage
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.skyOutlinedFieldColors
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.NearbyIntent
import com.lanlink.ui.viewmodel.NearbyUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NearbyTabContent(
    state: NearbyUiState,
    onIntent: (NearbyIntent) -> Unit,
    onStartCall: (peerDeviceId: String, callType: CallType) -> Unit
) {
    val isWifiReady = state.networkStatus.isLanReady
    val networkHeading = if (isWifiReady) {
        state.networkStatus.ssid?.takeIf { it.isNotBlank() } ?: "Local Wi-Fi"
    } else {
        "Not Connected"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Outlined Sky-blue Search / Filter Field
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { onIntent(NearbyIntent.UpdateSearchQuery(it)) },
                placeholder = { Text("Filter by name, device, or IP...", fontSize = 12.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = LanLinkColors.SkyPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.size(19.dp)
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = skyOutlinedFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Live Wi-Fi SSID Heading Row + Peer Count Badge (replaces static "ON THIS NETWORK")
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isWifiReady) LanLinkColors.EmeraldOnline else LanLinkColors.AmberWarning)
                    )
                    Text(
                        text = networkHeading.uppercase(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (isWifiReady) {
                        val n = state.onlinePeers.size
                        "$n ${if (n == 1) "Peer" else "Peers"}"
                    } else {
                        "Offline"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LanLinkColors.SkyPrimary
                )
            }
        }

        if (!isWifiReady) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(LanLinkColors.AmberWarning.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiOff,
                                contentDescription = null,
                                tint = LanLinkColors.AmberWarning,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text("No Local Wi-Fi Detected", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = "Connect to a Wi-Fi router or local hotspot to discover nearby users offline.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else if (state.onlinePeers.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(LanLinkColors.SkyPrimary.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = null,
                                tint = LanLinkColors.SkyPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text("Scanning for nearby peers...", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = "Make sure other users have LanLink open on $networkHeading.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(state.onlinePeers, key = { it.deviceId }) { peer ->
                NearbyPeerCard(
                    peer = peer,
                    onOpenChat = { onIntent(NearbyIntent.OpenPeerChat(peer.deviceId)) },
                    onStartVoiceCall = { onStartCall(peer.deviceId, CallType.VOICE) },
                    onStartVideoCall = { onStartCall(peer.deviceId, CallType.VIDEO) }
                )
            }
        }
    }
}

@Composable
private fun NearbyPeerCard(
    peer: LanPeer,
    onOpenChat: () -> Unit,
    onStartVoiceCall: () -> Unit,
    onStartVideoCall: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenChat)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                PeerAvatar(
                    initials = peer.initials,
                    colorPreset = peer.avatarColor,
                    size = 48.dp,
                    isOnline = peer.isOnline
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = peer.displayName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (peer.trustState == PeerTrustState.NEW) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(LanLinkColors.SkyPrimary.copy(alpha = 0.15f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "NEW",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = LanLinkColors.SkyPrimary
                                )
                            }
                        }
                    }
                    if (peer.deviceTag.isNotBlank()) {
                        Text(
                            text = peer.deviceTag,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "${peer.ipAddress ?: "Offline"} • LAN",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = LanLinkColors.EmeraldOnline
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PeerQuickActionSquare(
                    icon = Icons.Rounded.ChatBubble,
                    bg = MaterialTheme.colorScheme.surfaceVariant,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = "Message",
                    onClick = onOpenChat
                )
                PeerQuickActionSquare(
                    icon = Icons.Rounded.Call,
                    bg = MaterialTheme.colorScheme.surfaceVariant,
                    tint = LanLinkColors.EmeraldOnline,
                    contentDescription = "Voice Call",
                    onClick = onStartVoiceCall
                )
                PeerQuickActionSquare(
                    icon = Icons.Rounded.Videocam,
                    bg = LanLinkColors.SkyPrimary.copy(alpha = 0.15f),
                    tint = LanLinkColors.SkyPrimary,
                    contentDescription = "Video Call",
                    onClick = onStartVideoCall
                )
            }
        }
    }
}

@Composable
private fun PeerQuickActionSquare(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    bg: Color,
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = Modifier
            .size(36.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ChatsTabContent(
    state: NearbyUiState,
    onOpenChat: (peerDeviceId: String) -> Unit
) {
    val allPeers = (state.onlinePeers + state.offlineKnownPeers)
        .filter { state.latestMessagesByPeer.containsKey(it.deviceId) || it.unreadCount > 0 }
        .sortedByDescending { state.latestMessagesByPeer[it.deviceId]?.createdAtMs ?: it.lastSeenAtMs }

    if (allPeers.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChatBubbleOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
                Text("No local chats yet", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    text = "Tap any peer on the Nearby tab to start an encrypted offline chat.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(allPeers, key = { it.deviceId }) { peer ->
            val lastMsg = state.latestMessagesByPeer[peer.deviceId]
            ChatSummaryCard(
                peer = peer,
                lastMessage = lastMsg,
                timeText = lastMsg?.let { timeFmt.format(Date(it.createdAtMs)) }.orEmpty(),
                onClick = { onOpenChat(peer.deviceId) }
            )
        }
    }
}

@Composable
private fun ChatSummaryCard(
    peer: LanPeer,
    lastMessage: ChatMessage?,
    timeText: String,
    onClick: () -> Unit
) {
    val preview = when (lastMessage?.type) {
        MessageType.TEXT -> lastMessage.textContent.orEmpty()
        MessageType.VOICE_NOTE -> "Voice note (${(lastMessage.voiceNote?.durationMs ?: 0L) / 1000}s)"
        MessageType.CIRCULAR_VIDEO_NOTE -> "Video note (${(lastMessage.videoNote?.durationMs ?: 0L) / 1000}s)"
        MessageType.IMAGE, MessageType.VIDEO, MessageType.FILE -> "File: ${lastMessage.attachment?.fileName.orEmpty()}"
        null -> "Tap to message"
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PeerAvatar(
                initials = peer.initials,
                colorPreset = peer.avatarColor,
                size = 48.dp,
                isOnline = peer.isOnline
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = peer.displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (timeText.isNotEmpty()) {
                        Text(
                            text = timeText,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = preview,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (peer.unreadCount > 0) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(LanLinkColors.SkyPrimary),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${peer.unreadCount}",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
