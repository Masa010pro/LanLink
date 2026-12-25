package com.lanlink.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.lanlink.ui.components.TrustBadge
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.NearbyIntent
import com.lanlink.ui.viewmodel.NearbyUiState

@Composable
fun NearbyTabContent(
    state: NearbyUiState,
    onIntent: (NearbyIntent) -> Unit,
    onStartCall: (peerDeviceId: String, callType: CallType) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { onIntent(NearbyIntent.UpdateSearchQuery(it)) },
                placeholder = { Text("Search peers, tag, or Device ID...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (state.onlinePeers.isEmpty() && state.offlineKnownPeers.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Radar,
                            contentDescription = null,
                            tint = LanLinkColors.SkyPrimary,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (state.networkStatus.isLanReady) {
                                "Scanning local subnet..."
                            } else {
                                "Connect both devices to the same Wi-Fi"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Open LanLink on another device on the same Wi-Fi router or hotspot to appear automatically via mDNS & UDP.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (state.onlinePeers.isNotEmpty()) {
            item {
                SectionLabel("ONLINE ON THIS SUBNET (${state.onlinePeers.size})")
            }
            items(state.onlinePeers, key = { it.deviceId }) { peer ->
                PeerCard(
                    peer = peer,
                    onOpenChat = { onIntent(NearbyIntent.OpenPeerChat(peer.deviceId)) },
                    onStartVoiceCall = { onStartCall(peer.deviceId, CallType.VOICE) },
                    onStartVideoCall = { onStartCall(peer.deviceId, CallType.VIDEO) },
                    onToggleTrust = {
                        val next = if (peer.trustState == PeerTrustState.TRUSTED) {
                            PeerTrustState.NEW
                        } else {
                            PeerTrustState.TRUSTED
                        }
                        onIntent(NearbyIntent.SetPeerTrust(peer.deviceId, next))
                    },
                    onBlock = { onIntent(NearbyIntent.SetPeerTrust(peer.deviceId, PeerTrustState.BLOCKED)) }
                )
            }
        }

        if (state.offlineKnownPeers.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                SectionLabel("RECENT / OFFLINE PEERS (${state.offlineKnownPeers.size})")
            }
            items(state.offlineKnownPeers, key = { it.deviceId }) { peer ->
                PeerCard(
                    peer = peer,
                    onOpenChat = { onIntent(NearbyIntent.OpenPeerChat(peer.deviceId)) },
                    onStartVoiceCall = { onStartCall(peer.deviceId, CallType.VOICE) },
                    onStartVideoCall = { onStartCall(peer.deviceId, CallType.VIDEO) },
                    onToggleTrust = {
                        val next = if (peer.trustState == PeerTrustState.TRUSTED) {
                            PeerTrustState.NEW
                        } else {
                            PeerTrustState.TRUSTED
                        }
                        onIntent(NearbyIntent.SetPeerTrust(peer.deviceId, next))
                    },
                    onBlock = { onIntent(NearbyIntent.SetPeerTrust(peer.deviceId, PeerTrustState.BLOCKED)) }
                )
            }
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
                    Icons.Default.ChatBubbleOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
                Text("No local chats yet", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "Tap any peer on the Nearby tab to start an encrypted offline chat.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(allPeers, key = { it.deviceId }) { peer ->
            val lastMsg = state.latestMessagesByPeer[peer.deviceId]
            ChatSummaryCard(peer = peer, lastMessage = lastMsg, onClick = { onOpenChat(peer.deviceId) })
        }
    }
}

@Composable
private fun PeerCard(
    peer: LanPeer,
    onOpenChat: () -> Unit,
    onStartVoiceCall: () -> Unit,
    onStartVideoCall: () -> Unit,
    onToggleTrust: () -> Unit,
    onBlock: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenChat)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeerAvatar(
                    initials = peer.initials,
                    colorPreset = peer.avatarColor,
                    size = 46.dp,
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
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TrustBadge(peer.trustState)
                    }
                    Text(
                        text = buildString {
                            if (peer.deviceTag.isNotBlank()) append("${peer.deviceTag} • ")
                            append(peer.ipAddress ?: "Offline")
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = peer.deviceId,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = LanLinkColors.SkyPrimary
                    )
                }
                if (peer.unreadCount > 0) {
                    Badge(containerColor = LanLinkColors.SkyPrimary) {
                        Text("${peer.unreadCount}", color = Color.White, fontSize = 10.sp)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleTrust, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.VerifiedUser,
                        contentDescription = "Trust Peer",
                        tint = if (peer.trustState == PeerTrustState.TRUSTED) {
                            LanLinkColors.EmeraldOnline
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onBlock, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.Block,
                        contentDescription = "Block Peer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onStartVoiceCall,
                    enabled = peer.hasReachableEndpoint,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.Default.Call,
                        contentDescription = "Voice Call",
                        tint = if (peer.hasReachableEndpoint) LanLinkColors.EmeraldOnline else Color.Gray,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onStartVideoCall,
                    enabled = peer.hasReachableEndpoint,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.Default.Videocam,
                        contentDescription = "Video Call",
                        tint = if (peer.hasReachableEndpoint) LanLinkColors.SkyPrimary else Color.Gray,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatSummaryCard(
    peer: LanPeer,
    lastMessage: ChatMessage?,
    onClick: () -> Unit
) {
    val preview = when (lastMessage?.type) {
        MessageType.TEXT -> lastMessage.textContent.orEmpty()
        MessageType.VOICE_NOTE -> "Voice note (${(lastMessage.voiceNote?.durationMs ?: 0L) / 1000}s)"
        MessageType.CIRCULAR_VIDEO_NOTE -> "Circular video note"
        MessageType.IMAGE -> "Photo • ${lastMessage.attachment?.fileName.orEmpty()}"
        MessageType.VIDEO -> "Video • ${lastMessage.attachment?.fileName.orEmpty()}"
        MessageType.FILE -> "File • ${lastMessage.attachment?.fileName.orEmpty()}"
        null -> "Tap to message"
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                size = 46.dp,
                isOnline = peer.isOnline
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(peer.displayName, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                Text(
                    text = preview,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (peer.unreadCount > 0) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Badge(containerColor = LanLinkColors.SkyPrimary) {
                        Text("${peer.unreadCount}", color = Color.White, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
}
