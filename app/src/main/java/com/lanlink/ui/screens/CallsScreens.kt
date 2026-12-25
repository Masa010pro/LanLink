package com.lanlink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lanlink.domain.model.ActiveCallSession
import com.lanlink.domain.model.AudioRoute
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallDirection
import com.lanlink.domain.model.CallEndReason
import com.lanlink.domain.model.CallLogEntry
import com.lanlink.domain.model.CallState
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.LanPeer
import com.lanlink.domain.model.LocalProfile
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.ui.components.PeerAvatar
import com.lanlink.ui.components.rememberLocalImageBitmap
import com.lanlink.ui.theme.LanLinkColors
import com.lanlink.ui.viewmodel.CallIntent
import com.lanlink.ui.viewmodel.CallUiState
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CallsTabContent(
    callHistory: List<CallLogEntry>,
    peers: List<LanPeer>,
    onCallPeer: (peerDeviceId: String, callType: CallType) -> Unit
) {
    if (callHistory.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Call,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
                Text("No LAN call history yet", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    text = "Direct WebRTC voice & video calls stay 100% inside your local Wi-Fi network.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val peersById = remember(peers) { peers.associateBy { it.deviceId } }
    val dateFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(callHistory, key = { it.callId }) { log ->
            val peer = peersById[log.peerDeviceId]
            val isOnline = peer?.hasReachableEndpoint == true
            val isMissed = log.endReason == CallEndReason.MISSED || log.endReason == CallEndReason.DECLINED
            val (dirIcon, dirTint) = when {
                isMissed -> Icons.AutoMirrored.Rounded.CallMissed to LanLinkColors.RoseDanger
                log.direction == CallDirection.INCOMING -> Icons.AutoMirrored.Rounded.CallReceived to LanLinkColors.EmeraldOnline
                else -> Icons.AutoMirrored.Rounded.CallMade to LanLinkColors.SkyPrimary
            }

            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PeerAvatar(
                        initials = LocalProfile.computeInitials(log.peerDisplayName),
                        colorPreset = peer?.avatarColor ?: AvatarColorPreset.SKY_INDIGO,
                        size = 44.dp,
                        isOnline = isOnline
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(log.peerDisplayName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(dirIcon, contentDescription = null, tint = dirTint, modifier = Modifier.size(14.dp))
                            val dur = if (log.durationMs > 0L) {
                                String.format(Locale.US, "%02d:%02d", (log.durationMs / 1000) / 60, (log.durationMs / 1000) % 60)
                            } else {
                                log.endReason.name.lowercase().replaceFirstChar { it.uppercase() }
                            }
                            Text(
                                text = "${dateFormatter.format(Date(log.startedAtMs))} • $dur",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isOnline) LanLinkColors.SkyPrimary.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .size(40.dp)
                            .clickable(enabled = isOnline) { onCallPeer(log.peerDeviceId, log.callType) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (log.callType == CallType.VIDEO) Icons.Rounded.Videocam else Icons.Rounded.Call,
                                contentDescription = "Redial",
                                tint = if (isOnline) LanLinkColors.SkyPrimary else Color.Gray,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveCallOverlay(
    session: ActiveCallSession,
    callUiState: CallUiState,
    callEngine: LanWebRtcCallEngine,
    onIntent: (CallIntent) -> Unit,
    onEnterPip: () -> Unit
) {
    var elapsedSec by remember(session.callId, session.connectedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(session.connectedAtMs, session.state) {
        while (session.state == CallState.CONNECTED && session.connectedAtMs != null) {
            elapsedSec = ((System.currentTimeMillis() - session.connectedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    var remoteRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var localRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }

    DisposableEffect(session.callId, session.callType) {
        onDispose {
            callEngine.attachVideoSinks(null, null)
            runCatching { remoteRenderer?.release() }
            runCatching { localRenderer?.release() }
            remoteRenderer = null
            localRenderer = null
        }
    }

    val isVideo = session.callType == CallType.VIDEO
    val customBgPath = if (isVideo) callUiState.videoCallBgPath else callUiState.audioCallBgPath
    val customBgBitmap = rememberLocalImageBitmap(customBgPath, maxDimPx = 1440)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B11))
    ) {
        // Custom Uploaded Call Background Photo (Audio or Video) + Dark Readability Scrim
        if (customBgBitmap != null) {
            Image(
                bitmap = customBgBitmap,
                contentDescription = "Call Background",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF070B11).copy(alpha = if (isVideo) 0.52f else 0.62f),
                                Color(0xFF070B11).copy(alpha = if (isVideo) 0.28f else 0.42f),
                                Color(0xFF070B11).copy(alpha = if (isVideo) 0.72f else 0.78f)
                            )
                        )
                    )
            )
        }

        // Live WebRTC Video Streams
        if (isVideo && session.state == CallState.CONNECTED) {
            AndroidView(
                factory = { ctx ->
                    SurfaceViewRenderer(ctx).apply {
                        init(callEngine.eglBaseContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setEnableHardwareScaler(true)
                        remoteRenderer = this
                        callEngine.attachVideoSinks(localRenderer, this)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Tappable Self-Preview PiP Card
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 68.dp, end = 16.dp)
                    .size(width = 96.dp, height = 144.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(2.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(18.dp))
                    .background(Color(0xFF152538))
                    .clickable { onIntent(CallIntent.ToggleCamera) }
            ) {
                if (session.isCameraEnabled) {
                    AndroidView(
                        factory = { ctx ->
                            SurfaceViewRenderer(ctx).apply {
                                init(callEngine.eglBaseContext, null)
                                setZOrderMediaOverlay(true)
                                setMirror(session.isFrontCamera)
                                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                                localRenderer = this
                                callEngine.attachVideoSinks(this, remoteRenderer)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(callUiState.selfInitials, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Cam Off", color = Color(0xFFCBD5E1), fontSize = 10.sp)
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Info + Quality Badge + PiP
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.size(40.dp))
                    Surface(
                        color = LanLinkColors.EmeraldOnline.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, LanLinkColors.EmeraldOnline.copy(alpha = 0.35f)),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        val badgeLabel = if (isVideo) {
                            "Direct LAN • ${callUiState.videoQuality.badge}"
                        } else {
                            "Direct LAN • ${callUiState.audioQuality.badge}"
                        }
                        Text(
                            text = badgeLabel,
                            color = Color(0xFF6EE7B7),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                    if (session.state == CallState.CONNECTED) {
                        IconButton(onClick = onEnterPip) {
                            Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "PiP", tint = Color.White)
                        }
                    } else {
                        Spacer(modifier = Modifier.size(40.dp))
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = session.peerDisplayName,
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                val statusText = when (session.state) {
                    CallState.OUTGOING_RINGING -> "Ringing over LAN..."
                    CallState.INCOMING_RINGING -> if (isVideo) "Incoming LAN Video Call..." else "Incoming LAN Voice Call..."
                    CallState.CONNECTING -> "Connecting..."
                    CallState.CONNECTED -> String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)
                    CallState.ENDED -> "Ended (${session.endedReason?.name ?: ""})"
                    CallState.IDLE -> ""
                }
                Text(
                    text = statusText,
                    color = Color(0xFFCBD5E1),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp
                )
            }

            // Center Avatar (Voice Call or Pre-Connected Video)
            if (!isVideo || session.state != CallState.CONNECTED) {
                Box(
                    modifier = Modifier
                        .size(124.dp)
                        .clip(CircleShape)
                        .background(LanLinkColors.SkyPrimary.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    PeerAvatar(
                        initials = LocalProfile.computeInitials(session.peerDisplayName),
                        colorPreset = session.peerAvatarColor,
                        size = 104.dp
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(1.dp))
            }

            // Bottom Controls & Video Upgrade Request
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (session.peerVideoUpgradeRequested) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF131A24).copy(alpha = 0.92f)),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "${session.peerDisplayName} wants to switch to Video",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { onIntent(CallIntent.AcceptVideoUpgrade) },
                                    colors = ButtonDefaults.buttonColors(containerColor = LanLinkColors.EmeraldOnline)
                                ) {
                                    Text("Switch to Video")
                                }
                                OutlinedButton(onClick = { onIntent(CallIntent.RejectVideoUpgrade) }) {
                                    Text("Keep Audio", color = Color.White)
                                }
                            }
                        }
                    }
                }

                if (session.state == CallState.INCOMING_RINGING) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = CircleShape,
                                color = LanLinkColors.RoseDanger,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clickable { onIntent(CallIntent.DeclineCall) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(28.dp))
                                }
                            }
                            Text("Decline", color = Color(0xFFCBD5E1), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = CircleShape,
                                color = LanLinkColors.EmeraldOnline,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clickable { onIntent(CallIntent.AcceptCall) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Call, contentDescription = "Accept", tint = Color.White, modifier = Modifier.size(28.dp))
                                }
                            }
                            Text("Accept", color = Color(0xFFCBD5E1), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    // Floating Material 3 Control Dock matching prototype
                    Surface(
                        shape = RoundedCornerShape(32.dp),
                        color = Color(0xFF0F172A).copy(alpha = 0.84f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DockButton(
                                icon = if (session.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                bg = if (session.isMuted) LanLinkColors.RoseDanger else Color.White.copy(alpha = 0.12f),
                                contentDescription = "Mute",
                                onClick = { onIntent(CallIntent.ToggleMute) }
                            )

                            val nextRoute = cycleAudioRoute(session.audioRoute, session.availableAudioRoutes)
                            val routeIcon = when (session.audioRoute) {
                                AudioRoute.SPEAKER -> Icons.AutoMirrored.Rounded.VolumeUp
                                AudioRoute.BLUETOOTH -> Icons.Rounded.BluetoothAudio
                                AudioRoute.WIRED_HEADSET -> Icons.Rounded.Headset
                                AudioRoute.EARPIECE -> Icons.Rounded.PhoneInTalk
                            }
                            DockButton(
                                icon = routeIcon,
                                bg = if (session.audioRoute != AudioRoute.EARPIECE) LanLinkColors.SkyPrimary else Color.White.copy(alpha = 0.12f),
                                contentDescription = "Speaker",
                                onClick = { onIntent(CallIntent.SelectAudioRoute(nextRoute)) }
                            )

                            DockButton(
                                icon = if (isVideo && session.isCameraEnabled) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                                bg = if (isVideo) LanLinkColors.SkyPrimary else Color.White.copy(alpha = 0.12f),
                                contentDescription = "Video",
                                onClick = {
                                    if (isVideo) onIntent(CallIntent.ToggleCamera)
                                    else onIntent(CallIntent.RequestVideoUpgrade)
                                }
                            )

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = LanLinkColors.RoseDanger,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 48.dp)
                                    .clickable { onIntent(CallIntent.Hangup) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.CallEnd, contentDescription = "End Call", tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockButton(
    icon: ImageVector,
    bg: Color,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bg,
        modifier = Modifier
            .size(48.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

private fun cycleAudioRoute(current: AudioRoute, available: Set<AudioRoute>): AudioRoute {
    val ordered = listOf(
        AudioRoute.EARPIECE,
        AudioRoute.SPEAKER,
        AudioRoute.BLUETOOTH,
        AudioRoute.WIRED_HEADSET
    ).filter { it in available }
    if (ordered.isEmpty()) return AudioRoute.SPEAKER
    val idx = ordered.indexOf(current)
    return ordered[(idx + 1) % ordered.size]
}
